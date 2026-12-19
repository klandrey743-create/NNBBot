package com.nbbot

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

class CaptureService : Service() {
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null
    private var lastFrameAt = 0L
    @Volatile private var paused = false
    private val processing = AtomicBoolean(false)
    private val engine = BotEngine()
    @Volatile private var releasing = false
    @Volatile private var finalizing = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            STOP -> stopCapture(true)
            PAUSE -> { paused = true; getSharedPreferences("runtime", MODE_PRIVATE).edit().putBoolean("capture_paused", true).apply(); DiagnosticStore.event("capture_paused") }
            RESUME -> { paused = false; getSharedPreferences("runtime", MODE_PRIVATE).edit().putBoolean("capture_paused", false).apply(); DiagnosticStore.event("capture_resumed") }
            START -> startCapture(intent)
        }
        return START_NOT_STICKY
    }

    private fun startCapture(intent: Intent) {
        if (projection != null) return
        paused = false
        createNotificationChannel()
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("NNBBot активен")
            .setContentText("Локальное наблюдение и диагностика")
            .setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else startForeground(NOTIFICATION_ID, notification)

        val resultCode = intent.getIntExtra(RESULT_CODE, 0)
        val data = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(RESULT_DATA, Intent::class.java)
            else @Suppress("DEPRECATION") (intent.getParcelableExtra(RESULT_DATA) as? Intent)
        if (data == null) {
            DiagnosticStore.event("capture_start_failed", mapOf("reason" to "missing_projection_consent"))
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }

        try {
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val activeProjection = manager.getMediaProjection(resultCode, data) ?: throw IllegalStateException("MediaProjection unavailable")
            projection = activeProjection
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
            val width = metrics.widthPixels
            val height = metrics.heightPixels
            captureThread = HandlerThread("NNBBot-Capture").also { it.start() }
            captureHandler = Handler(captureThread!!.looper)
            reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            reader!!.setOnImageAvailableListener({ onImageAvailable(it) }, captureHandler)
            activeProjection.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    DiagnosticStore.event("media_projection_stopped_by_system")
                    if (!finalizing) {
                        stopCapture(true)
                    } else {
                        releaseResources()
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                }
            }, captureHandler)
            display = activeProjection.createVirtualDisplay(
                "NNBBot-screen-capture", width, height, metrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader!!.surface, null, captureHandler
            )
            getSharedPreferences("runtime", MODE_PRIVATE).edit().putBoolean("capture_active", true).putBoolean("capture_paused", false).apply()
            DiagnosticStore.beginSession(width, height, Build.MODEL ?: "unknown", Build.VERSION.SDK_INT)
            DiagnosticStore.event("capture_started", mapOf("width" to width, "height" to height, "density_dpi" to metrics.densityDpi))
        } catch (t: Throwable) {
            getSharedPreferences("runtime", MODE_PRIVATE).edit().putBoolean("capture_active", false).apply()
            DiagnosticStore.event("capture_start_failed", mapOf("error" to t.javaClass.simpleName, "message" to (t.message ?: "")))
            releaseResources()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun onImageAvailable(source: ImageReader) {
        val image = try { source.acquireLatestImage() } catch (_: Throwable) { null } ?: return
        if (!processing.compareAndSet(false, true)) { image.close(); return }
        try {
            if (paused) return
            val now = SystemClock.elapsedRealtime()
            if (now - lastFrameAt < FRAME_INTERVAL_MS) return
            lastFrameAt = now
            val bitmap = imageToBitmap(image) ?: return
            DiagnosticStore.recordFrame(bitmap, now)
            val result = MinimapAnalyzer.analyze(bitmap)
            DiagnosticStore.recordAnalysis(result)
            engine.onFrame(result)
            bitmap.recycle()
        } catch (t: Throwable) {
            DiagnosticStore.event("frame_processing_error", mapOf("error" to t.javaClass.simpleName))
        } finally {
            image.close()
            processing.set(false)
        }
    }

    private fun imageToBitmap(image: Image): Bitmap? {
        val plane = image.planes.firstOrNull() ?: return null
        val buffer: ByteBuffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowPadding = plane.rowStride - pixelStride * image.width
        val paddedWidth = image.width + rowPadding / pixelStride
        val padded = Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
        buffer.rewind()
        padded.copyPixelsFromBuffer(buffer)
        val cropped = Bitmap.createBitmap(padded, 0, 0, image.width, image.height)
        padded.recycle()
        return cropped
    }

    private fun stopCapture(finalize: Boolean) {
        if (finalizing) return
        finalizing = true
        getSharedPreferences("runtime", MODE_PRIVATE).edit().putBoolean("capture_active", false).putBoolean("capture_paused", false).apply()
        DiagnosticStore.event("capture_stop_requested")
        releaseResources()
        if (finalize) {
            val archive = DiagnosticExporter.export(this)
            if (archive != null && UploadConfigStore.isConfigured(this)) {
                val request = OneTimeWorkRequestBuilder<DiagnosticsUploadWorker>()
                    .setInputData(workDataOf(DiagnosticsUploadWorker.KEY_ARCHIVE to archive.absolutePath))
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build())
                    .build()
                WorkManager.getInstance(this).enqueueUniqueWork("nnbbot-upload-${archive.name}", ExistingWorkPolicy.KEEP, request)
            }
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun releaseResources() {
        if (releasing) return
        releasing = true
        try { display?.release() } catch (_: Throwable) {}
        display = null
        try { reader?.setOnImageAvailableListener(null, null) } catch (_: Throwable) {}
        try { reader?.close() } catch (_: Throwable) {}
        reader = null
        val oldProjection = projection
        projection = null
        try { oldProjection?.stop() } catch (_: Throwable) {}
        captureThread?.quitSafely()
        captureThread = null
        captureHandler = null
        releasing = false
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "NNBBot screen capture", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    override fun onDestroy() {
        getSharedPreferences("runtime", MODE_PRIVATE).edit().putBoolean("capture_active", false).apply()
        releaseResources()
        super.onDestroy()
    }

    companion object {
        const val START = "com.nnbbot.capture.START"
        const val STOP = "com.nnbbot.capture.STOP"
        const val PAUSE = "com.nnbbot.capture.PAUSE"
        const val RESUME = "com.nnbbot.capture.RESUME"
        const val RESULT_CODE = "projection_result_code"
        const val RESULT_DATA = "projection_result_data"
        private const val CHANNEL = "nnbbot_capture"
        private const val NOTIFICATION_ID = 401
        private const val FRAME_INTERVAL_MS = 1800L
    }
}
