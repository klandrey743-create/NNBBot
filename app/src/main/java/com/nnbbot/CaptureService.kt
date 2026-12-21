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
import android.os.Looper
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.ceil

class CaptureService : Service() {
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null
    private var projectionCallback: MediaProjection.Callback? = null
    @Volatile private var lastFrameAt = 0L
    private var lastHeartbeatAt = 0L
    private var captureWidth = 0
    private var captureHeight = 0
    @Volatile private var surfaceRecoveryResult = "NOT_ATTEMPTED"
    private val surfaceRecoveryAttempted = AtomicBoolean(false)
    @Volatile private var paused = false
    private val processing = AtomicBoolean(false)
    private val engine = BotEngine()
    private val healthMonitor = CaptureHealthMonitor(STALL_TIMEOUT_MS)
    private val watchdogHandler = Handler(Looper.getMainLooper())
    @Volatile private var releasing = false
    @Volatile private var finalizing = false

    private val imageAvailableCallbacks = AtomicLong(0)
    private val imagesAcquired = AtomicLong(0)
    private val imageAcquireFailures = AtomicLong(0)
    private val emptyImages = AtomicLong(0)
    private val pausedImagesSkipped = AtomicLong(0)
    private val processingDrops = AtomicLong(0)
    private val intervalDrops = AtomicLong(0)
    private val framesSaved = AtomicLong(0)
    private val framesAnalyzed = AtomicLong(0)
    private val bitmapConversionFailures = AtomicLong(0)
    private val frameSaveFailures = AtomicLong(0)
    private val processingErrors = AtomicLong(0)
    private val stallsDetected = AtomicLong(0)

    private val watchdog = object : Runnable {
        override fun run() {
            runWatchdog()
            if (projection != null && !finalizing) watchdogHandler.postDelayed(this, WATCHDOG_INTERVAL_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            STOP -> stopCapture(true, "user_stop")
            PAUSE -> pauseCapture()
            RESUME -> resumeCapture()
            START -> startCapture(intent, startId)
        }
        return START_NOT_STICKY
    }

    private fun startCapture(intent: Intent, startId: Int) {
        if (projection != null) {
            DiagnosticStore.event("capture_start_ignored", mapOf("reason" to "already_active"))
            return
        }
        val runtimePrefs = getSharedPreferences("runtime", MODE_PRIVATE)
        val persistedState = runtimePrefs.getString(PREF_SESSION_STATE, SESSION_STATE_IDLE)
        if (persistedState == SESSION_STATE_FINALIZING) {
            DiagnosticStore.event("capture_start_ignored", mapOf("reason" to "previous_session_finalizing"))
            // This service may have been created through startForegroundService(). It
            // cannot remain started without entering foreground mode.
            stopSelf(startId)
            return
        }
        if (persistedState == SESSION_STATE_FAILED) {
            val previousPath = runtimePrefs.getString(PREF_SESSION_DIRECTORY, null)
            val previousSession = previousPath?.let { java.io.File(it) }
            val exportIncomplete = previousSession?.isDirectory == true &&
                (!java.io.File(previousSession, "report.json").isFile ||
                    !java.io.File(previousSession, "manifest.json").isFile ||
                    !java.io.File(previousSession, "events.jsonl").isFile)
            if (exportIncomplete) {
                if (captureWorkerGate.hasLiveWorker()) {
                    DiagnosticStore.event("capture_start_ignored", mapOf("reason" to "previous_worker_still_draining"))
                    stopSelf(startId)
                    return
                }
                recoverInterruptedSession(applicationContext)
                DiagnosticStore.event("capture_start_ignored", mapOf("reason" to "previous_session_recovery_started"))
                stopSelf(startId)
                return
            }
        }
        if (!reserveCaptureStart()) {
            DiagnosticStore.event("capture_start_ignored", mapOf(
                "reason" to "previous_capture_worker_still_running_or_starting"
            ))
            stopSelf(startId)
            return
        }
        val resultCode = intent.getIntExtra(RESULT_CODE, 0)
        val data = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(RESULT_DATA, Intent::class.java)
        else @Suppress("DEPRECATION") (intent.getParcelableExtra(RESULT_DATA) as? Intent)
        if (data == null) {
            releaseCaptureStartReservation()
            DiagnosticStore.event("capture_start_failed", mapOf("reason" to "missing_projection_consent"))
            setInactiveHealth("START_FAILED")
            stopSelf(startId)
            return
        }
        try {
            // A new capture session must never inherit ORB descriptors or a transform anchor.
            resetMinimapAnalysisState()
            DiagnosticStore.clearCurrentSession()
            finalizing = false
            releasing = false
            paused = false
            lastFrameAt = 0L
            lastHeartbeatAt = 0L
            captureWidth = 0
            captureHeight = 0
            surfaceRecoveryResult = "NOT_ATTEMPTED"
            surfaceRecoveryAttempted.set(false)
            resetCaptureStats()
            // Keep the previous completed archive pointer until a new session directory
            // has actually been created. A failure before beginSession() must not orphan it.
            getSharedPreferences("runtime", Context.MODE_PRIVATE).edit()
                .putBoolean("capture_active", false)
                .putBoolean("capture_paused", false)
                .putString("capture_health", "STARTING")
                .apply()

            createNotificationChannel()
            val notification = NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_camera)
                .setContentTitle("NNBBot активен")
                .setContentText("Локальное наблюдение и диагностика")
                .setOngoing(true).build()
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIFICATION_ID, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            } else startForeground(NOTIFICATION_ID, notification)

            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val activeProjection = manager.getMediaProjection(resultCode, data)
                ?: throw IllegalStateException("MediaProjection unavailable")
            projection = activeProjection

            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
            val width = metrics.widthPixels
            val height = metrics.heightPixels
            if (width <= 0 || height <= 0) throw IllegalStateException("Invalid capture size: ${width}x${height}")
            captureWidth = width
            captureHeight = height

            val worker = HandlerThread("NNBBot-Capture")
            captureThread = worker
            captureWorkerGate.attachAndStart(worker)
            captureHandler = Handler(worker.looper)
            reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, IMAGE_READER_MAX_IMAGES)
            reader!!.setOnImageAvailableListener({ onImageAvailable(it) }, captureHandler)

            // Initialize diagnostics before createVirtualDisplay can emit its first frame.
            DiagnosticStore.beginSession(width, height, Build.MODEL ?: "unknown", Build.VERSION.SDK_INT)
            DiagnosticStore.currentDirectory()?.let { storeSessionState(SESSION_STATE_RECORDING, it) }
            healthMonitor.start(SystemClock.elapsedRealtime())
            getSharedPreferences("runtime", MODE_PRIVATE).edit()
                .putString("capture_health", "WAITING_FOR_FRAMES").apply()

            val callback = object : MediaProjection.Callback() {
                override fun onStop() {
                    val appInitiated = finalizing
                    DiagnosticStore.event("media_projection_stopped", mapOf(
                        "app_initiated" to appInitiated,
                        "possible_external_projection_or_system_stop" to !appInitiated
                    ))
                    if (!appInitiated) watchdogHandler.post {
                        if (!finalizing) stopCapture(true, "media_projection_stopped_by_system")
                    }
                }
            }
            projectionCallback = callback
            // Required by Android: register before createVirtualDisplay().
            activeProjection.registerCallback(callback, captureHandler)

            display = activeProjection.createVirtualDisplay(
                "NNBBot-screen-capture", width, height, metrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader!!.surface,
                object : VirtualDisplay.Callback() {
                    override fun onPaused() { DiagnosticStore.event("virtual_display_paused") }
                    override fun onResumed() { DiagnosticStore.event("virtual_display_resumed") }
                    override fun onStopped() {
                        DiagnosticStore.event("virtual_display_stopped", mapOf("app_finalizing" to finalizing))
                        if (!finalizing) watchdogHandler.post {
                            if (!finalizing) stopCapture(true, "virtual_display_stopped_by_system")
                        }
                    }
                }, captureHandler
            ) ?: throw IllegalStateException("VirtualDisplay creation returned null")

            getSharedPreferences("runtime", MODE_PRIVATE).edit()
                .putBoolean("capture_active", true)
                .putBoolean("capture_paused", false)
                .putString("capture_health", "WAITING_FOR_FRAMES")
                .apply()
            DiagnosticStore.event("capture_started", mapOf(
                "width" to width, "height" to height, "density_dpi" to metrics.densityDpi
            ))
            watchdogHandler.removeCallbacks(watchdog)
            watchdogHandler.postDelayed(watchdog, WATCHDOG_INTERVAL_MS)
        } catch (t: Throwable) {
            releaseCaptureStartReservation()
            DiagnosticStore.event("capture_start_failed", mapOf(
                "error" to t.javaClass.simpleName, "message" to (t.message ?: "")
            ))
            setInactiveHealth("START_FAILED")
            val captureThreadDrained = releaseResources()
            // Export only after the worker has actually stopped. A failed drain must
            // leave the directory untouched rather than race a still-running callback.
            val activeSessionDirectory = DiagnosticStore.currentDirectory()
            if (activeSessionDirectory != null) {
                val sessionDirectory = if (captureThreadDrained) DiagnosticExporter.export(this) else null
                if (sessionDirectory != null) storeSessionState(SESSION_STATE_READY, sessionDirectory)
                else storeSessionState(SESSION_STATE_FAILED, activeSessionDirectory)
            } else {
                // Projection/reader startup failed before beginSession(). Preserve the
                // prior READY/UPLOADED archive state and its persisted directory pointer.
                DiagnosticStore.event("capture_start_failed_before_session_created")
            }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
        }
    }

    private fun pauseCapture() {
        if (projection == null || finalizing || paused) return
        paused = true
        // Queue the reset behind any in-flight frame on the capture thread.
        resetMinimapStateOnCaptureThread()
        healthMonitor.pause(SystemClock.elapsedRealtime())
        getSharedPreferences("runtime", MODE_PRIVATE).edit()
            .putBoolean("capture_paused", true).putString("capture_health", "PAUSED").apply()
        DiagnosticStore.event("capture_paused")
    }

    private fun resumeCapture() {
        if (projection == null || finalizing || !paused) return
        val now = SystemClock.elapsedRealtime()
        // Keep capture paused until the reset runs after any already-queued callbacks.
        resetMinimapStateOnCaptureThread { paused = false }
        lastFrameAt = 0L
        healthMonitor.resume(now)
        getSharedPreferences("runtime", MODE_PRIVATE).edit()
            .putBoolean("capture_paused", false).putString("capture_health", "WAITING_FOR_FRAMES").apply()
        DiagnosticStore.event("capture_resumed")
    }

    private fun onImageAvailable(source: ImageReader) {
        imageAvailableCallbacks.incrementAndGet()
        val image = try { source.acquireLatestImage() } catch (t: Throwable) {
            imageAcquireFailures.incrementAndGet()
            return
        } ?: run {
            emptyImages.incrementAndGet()
            return
        }
        imagesAcquired.incrementAndGet()
        if (!processing.compareAndSet(false, true)) {
            processingDrops.incrementAndGet()
            try { image.close() } catch (_: Throwable) {}
            return
        }

        var bitmap: Bitmap? = null
        try {
            if (paused) {
                pausedImagesSkipped.incrementAndGet()
                return
            }
            if (finalizing || releasing) return
            val now = SystemClock.elapsedRealtime()
            if (now - lastFrameAt < FRAME_INTERVAL_MS) {
                intervalDrops.incrementAndGet()
                return
            }
            lastFrameAt = now
            bitmap = imageToBitmap(image)
            if (bitmap == null) {
                bitmapConversionFailures.incrementAndGet()
                return
            }

            val savedFile = DiagnosticStore.recordFrame(bitmap, now)
            if (savedFile == null || !savedFile.exists() || savedFile.length() <= 0L) {
                frameSaveFailures.incrementAndGet()
                DiagnosticStore.event("frame_save_failed", mapOf("reason" to "file_missing_or_empty"))
                return
            }
            framesSaved.incrementAndGet()
            if (healthMonitor.onFrameSaved(now)) {
                surfaceRecoveryResult = "RECOVERED"
                DiagnosticStore.event("capture_recovered", captureStats(now))
            }
            getSharedPreferences("runtime", MODE_PRIVATE).edit().putString("capture_health", "OK").apply()

            val result = MinimapAnalyzer.analyze(bitmap, savedFile.name)
            DiagnosticStore.recordAnalysis(result)
            val observationsBefore = engine.snapshot.mapObservations
            engine.onFrame(result)
            val mapSnapshot = engine.mapSnapshot() + mapOf(
                "snapshot_matches_source_frame" to (engine.snapshot.mapObservations > observationsBefore),
                "source_frame" to savedFile.name
            )
            val visualArtifacts = DiagnosticVisualizer.saveFrameArtifacts(
                savedFile, bitmap, result, mapSnapshot
            )
            DiagnosticStore.event("perception_artifacts_saved", visualArtifacts)
            framesAnalyzed.incrementAndGet()
        } catch (t: Throwable) {
            processingErrors.incrementAndGet()
            // Any exception after a frame callback begins invalidates pairwise continuity.
            try { resetMinimapAnalysisState() } catch (_: Throwable) {}
            DiagnosticStore.event("frame_processing_error", mapOf(
                "error" to t.javaClass.simpleName, "message" to (t.message ?: "")
            ))
        } finally {
            try { bitmap?.recycle() } catch (_: Throwable) {}
            try { image.close() } catch (_: Throwable) {}
            processing.set(false)
        }
    }

    private fun imageToBitmap(image: Image): Bitmap? {
        val plane = image.planes.firstOrNull() ?: return null
        val packedPixels = Rgba8888BufferPacker.pack(
            plane.buffer,
            image.width,
            image.height,
            plane.rowStride,
            plane.pixelStride
        ) ?: return null
        return Bitmap.createBitmap(image.width, image.height, Bitmap.Config.ARGB_8888).also { bitmap ->
            try {
                bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(packedPixels))
            } catch (t: Throwable) {
                bitmap.recycle()
                throw t
            }
        }
    }

    private fun runWatchdog() {
        if (projection == null || finalizing) return
        val now = SystemClock.elapsedRealtime()
        if (healthMonitor.markStalledIfNeeded(now)) {
            stallsDetected.incrementAndGet()
            getSharedPreferences("runtime", MODE_PRIVATE).edit().putString("capture_health", "STALLED").apply()
            DiagnosticStore.event("capture_stalled", captureStats(now) + mapOf("stall_timeout_ms" to STALL_TIMEOUT_MS))
            if (!surfaceRecoveryAttempted.get()) {
                recoverCaptureSurface(now)
            } else {
                DiagnosticStore.event("capture_stalled_after_surface_recovery", captureStats(now))
            }
        } else {
            val health = healthMonitor.snapshot(now)
            if (health.stalled && surfaceRecoveryResult == "SUCCEEDED" && health.lastFrameAgeMs >= STALL_TIMEOUT_MS * 2L) {
                surfaceRecoveryResult = "FAILED_TO_RESTORE_STREAM"
                getSharedPreferences("runtime", MODE_PRIVATE).edit().putString("capture_health", "STALLED").apply()
                DiagnosticStore.event("capture_recovery_did_not_restore_frames", captureStats(now))
            }
        }
        if (lastHeartbeatAt == 0L || now - lastHeartbeatAt >= HEARTBEAT_INTERVAL_MS) {
            lastHeartbeatAt = now
            DiagnosticStore.event("capture_heartbeat", captureStats(now))
        }
    }

    private fun recoverCaptureSurface(now: Long) {
        if (!surfaceRecoveryAttempted.compareAndSet(false, true)) return
        val activeDisplay = display
        val oldReader = reader
        val handler = captureHandler
        if (activeDisplay == null || oldReader == null || handler == null || captureWidth <= 0 || captureHeight <= 0) {
            surfaceRecoveryResult = "FAILED_MISSING_CAPTURE_RESOURCES"
            DiagnosticStore.event("capture_surface_recovery_failed", mapOf("reason" to "missing_capture_resources"))
            return
        }

        getSharedPreferences("runtime", MODE_PRIVATE).edit().putString("capture_health", "RECOVERING").apply()
        DiagnosticStore.event("capture_surface_recovery_started", captureStats(now))
        val replacement = try {
            ImageReader.newInstance(captureWidth, captureHeight, PixelFormat.RGBA_8888, IMAGE_READER_MAX_IMAGES)
        } catch (t: Throwable) {
            surfaceRecoveryResult = "FAILED_CREATE_READER"
            DiagnosticStore.event("capture_surface_recovery_failed", mapOf(
                "reason" to "reader_creation", "error" to t.javaClass.simpleName
            ))
            getSharedPreferences("runtime", MODE_PRIVATE).edit().putString("capture_health", "STALLED").apply()
            return
        }

        try {
            replacement.setOnImageAvailableListener({ onImageAvailable(it) }, handler)
            activeDisplay.setSurface(replacement.surface)
            reader = replacement
            surfaceRecoveryResult = "SUCCEEDED"
            DiagnosticStore.event("capture_surface_recovery_succeeded", mapOf(
                "width" to captureWidth, "height" to captureHeight
            ))
            // Release the detached reader on the same handler after any in-flight callback completes.
            val cleanup = Runnable {
                try { oldReader.setOnImageAvailableListener(null, null) } catch (_: Throwable) {}
                try { oldReader.close() } catch (_: Throwable) {}
            }
            if (!handler.post(cleanup)) cleanup.run()
        } catch (t: Throwable) {
            try { replacement.setOnImageAvailableListener(null, null) } catch (_: Throwable) {}
            try { replacement.close() } catch (_: Throwable) {}
            surfaceRecoveryResult = "FAILED_SET_SURFACE"
            DiagnosticStore.event("capture_surface_recovery_failed", mapOf(
                "reason" to "set_surface", "error" to t.javaClass.simpleName, "message" to (t.message ?: "")
            ))
            getSharedPreferences("runtime", MODE_PRIVATE).edit().putString("capture_health", "STALLED").apply()
        }
    }

    private fun captureStats(now: Long): Map<String, Any?> {
        val health = healthMonitor.snapshot(now)
        return mapOf(
            "image_available_callbacks" to imageAvailableCallbacks.get(),
            "images_acquired" to imagesAcquired.get(),
            "image_acquire_failures" to imageAcquireFailures.get(),
            "empty_images" to emptyImages.get(),
            "paused_images_skipped" to pausedImagesSkipped.get(),
            "processing_drops" to processingDrops.get(),
            "interval_drops" to intervalDrops.get(),
            "frames_saved" to framesSaved.get(),
            "frames_analyzed" to framesAnalyzed.get(),
            "bitmap_conversion_failures" to bitmapConversionFailures.get(),
            "frame_save_failures" to frameSaveFailures.get(),
            "processing_errors" to processingErrors.get(),
            "stalls_detected" to stallsDetected.get(),
            "active_duration_ms" to health.activeDurationMs,
            "paused_duration_ms" to health.pausedDurationMs,
            "last_saved_frame_age_ms" to health.lastFrameAgeMs,
            "health_stalled" to health.stalled,
            "surface_recovery_result" to surfaceRecoveryResult
        )
    }

    private fun resetCaptureStats() {
        imageAvailableCallbacks.set(0); imagesAcquired.set(0); imageAcquireFailures.set(0)
        emptyImages.set(0); pausedImagesSkipped.set(0); processingDrops.set(0); intervalDrops.set(0)
        framesSaved.set(0); framesAnalyzed.set(0); bitmapConversionFailures.set(0)
        frameSaveFailures.set(0); processingErrors.set(0); stallsDetected.set(0)
    }

    private fun stopCapture(finalize: Boolean, reason: String) {
        if (finalizing) {
            DiagnosticStore.event("capture_stop_ignored", mapOf("reason" to "already_finalizing"))
            return
        }
        // Ignore duplicate STOP intents delivered to a recreated inactive service.
        // They must not create empty summaries that supersede a completed capture.
        if (projection == null && display == null && reader == null) {
            DiagnosticStore.event("capture_stop_ignored", mapOf("reason" to "capture_not_active"))
            stopSelf()
            return
        }
        finalizing = true
        watchdogHandler.removeCallbacks(watchdog)
        val now = SystemClock.elapsedRealtime()
        val summary = healthMonitor.stop(now)

        // Stop accepting callbacks and wait for the capture thread to finish its current
        // frame before counting files or generating the export/manifest.
        val captureThreadDrained = releaseResources()
        val expectedFrames = if (summary.activeDurationMs > 0L)
            ceil(summary.activeDurationMs.toDouble() / FRAME_INTERVAL_MS.toDouble()).toLong() else 0L
        val minimumExpectedFrames = if (summary.activeDurationMs > 0L)
            ceil(summary.activeDurationMs.toDouble() / (FRAME_INTERVAL_MS * 1.5)).toLong().coerceAtLeast(1L) else 0L
        val saved = framesSaved.get()
        val analyzed = framesAnalyzed.get()
        val coverage = if (expectedFrames > 0L) (saved.toDouble() / expectedFrames.toDouble()).coerceAtMost(1.0) else 0.0
        val systemStopped = reason == "media_projection_stopped_by_system" || reason == "virtual_display_stopped_by_system"
        val complete = saved > 0L && saved >= minimumExpectedFrames &&
            analyzed >= minimumExpectedFrames && !summary.stalled &&
            stallsDetected.get() == 0L && !systemStopped && captureThreadDrained

        getSharedPreferences("runtime", MODE_PRIVATE).edit()
            .putBoolean("capture_active", false).putBoolean("capture_paused", false)
            .putString(PREF_SESSION_STATE, SESSION_STATE_FINALIZING)
            .putString("capture_health", when {
                systemStopped -> "PROJECTION_STOPPED"
                complete -> "COMPLETE"
                else -> "INCOMPLETE"
            }).apply()

        DiagnosticStore.event("capture_session_summary", mapOf(
            "stop_reason" to reason,
            "total_duration_ms" to summary.totalDurationMs,
            "active_duration_ms" to summary.activeDurationMs,
            "paused_duration_ms" to summary.pausedDurationMs,
            "image_available_callbacks" to imageAvailableCallbacks.get(),
            "images_acquired" to imagesAcquired.get(),
            "image_acquire_failures" to imageAcquireFailures.get(),
            "empty_images" to emptyImages.get(),
            "paused_images_skipped" to pausedImagesSkipped.get(),
            "processing_drops" to processingDrops.get(),
            "interval_drops" to intervalDrops.get(),
            "frames_saved" to saved,
            "frames_analyzed" to analyzed,
            "bitmap_conversion_failures" to bitmapConversionFailures.get(),
            "frame_save_failures" to frameSaveFailures.get(),
            "processing_errors" to processingErrors.get(),
            "stalls_detected" to stallsDetected.get(),
            "frames_expected" to expectedFrames,
            "minimum_expected_frames" to minimumExpectedFrames,
            "frame_coverage_ratio" to coverage,
            "last_saved_frame_age_ms" to summary.lastFrameAgeMs,
            "stall_detected_at_stop" to summary.stalled,
            "capture_thread_drained" to captureThreadDrained,
            "capture_complete" to complete
        ))
        DiagnosticStore.event("capture_stop_requested", mapOf(
            "reason" to reason,
            "capture_thread_drained" to captureThreadDrained
        ))

        if (finalize) {
            // Do not export a potentially changing directory if a callback did not drain.
            val sessionDirectory = if (captureThreadDrained) DiagnosticExporter.export(this) else null
            if (sessionDirectory != null) storeSessionState(SESSION_STATE_READY, sessionDirectory)
            else storeSessionState(SESSION_STATE_FAILED)
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun storeSessionState(state: String, sessionDirectory: java.io.File? = null) {
        val editor = getSharedPreferences("runtime", MODE_PRIVATE).edit()
            .putString(PREF_SESSION_STATE, state)
        if (sessionDirectory != null) editor.putString(PREF_SESSION_DIRECTORY, sessionDirectory.absolutePath)
        editor.apply()
    }

    private fun setInactiveHealth(value: String) {
        getSharedPreferences("runtime", MODE_PRIVATE).edit()
            .putBoolean("capture_active", false).putBoolean("capture_paused", false)
            .putString("capture_health", value).apply()
    }

    private fun resetMinimapAnalysisState() {
        try {
            MinimapPairwiseRegistrar.reset()
        } finally {
            MinimapGeometryOverlapDiagnostic.reset()
        }
    }

    private fun resetMinimapStateOnCaptureThread(afterReset: (() -> Unit)? = null) {
        val reset = Runnable {
            resetMinimapAnalysisState()
            afterReset?.invoke()
        }
        val handler = captureHandler
        if (handler == null || !handler.post(reset)) reset.run()
    }

    private fun releaseResources(): Boolean {
        if (releasing) return false
        releasing = true
        var drained = true
        try {
            // Queue reset behind the active callback, then drain the handler before export.
            try { resetMinimapStateOnCaptureThread() } catch (_: Throwable) { drained = false }
            try { watchdogHandler.removeCallbacks(watchdog) } catch (_: Throwable) {}
            try { display?.release() } catch (_: Throwable) {}
            display = null
            val oldReader = reader
            try { oldReader?.setOnImageAvailableListener(null, null) } catch (_: Throwable) {}
            val oldProjection = projection
            projection = null
            val callback = projectionCallback
            projectionCallback = null
            if (oldProjection != null && callback != null) {
                try { oldProjection.unregisterCallback(callback) } catch (_: Throwable) {}
            }
            try { oldProjection?.stop() } catch (_: Throwable) {}
            val oldCaptureThread = captureThread
            try { oldCaptureThread?.quitSafely() } catch (_: Throwable) { drained = false }
            if (oldCaptureThread != null && Thread.currentThread() !== oldCaptureThread) {
                try {
                    // Keep the main-thread stop path below Android's input-dispatch timeout.
                    oldCaptureThread.join(2_000L)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    drained = false
                } catch (_: Throwable) {
                    drained = false
                }
                if (oldCaptureThread.isAlive) drained = false
            }
            try { oldReader?.close() } catch (_: Throwable) {}
            reader = null
            if (drained) {
                captureThread = null
                captureHandler = null
                try { resetMinimapAnalysisState() } catch (_: Throwable) { drained = false }
            }
            if (processing.get()) drained = false
            return drained
        } finally {
            releasing = false
        }
    }

    private fun reserveCaptureStart(): Boolean = captureWorkerGate.reserveStart()

    private fun releaseCaptureStartReservation() = captureWorkerGate.releaseStartReservation()

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "NNBBot screen capture", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    override fun onDestroy() {
        watchdogHandler.removeCallbacks(watchdog)
        val unexpectedStop = projection != null && !finalizing
        if (unexpectedStop) {
            try { DiagnosticStore.event("capture_service_destroyed_unexpectedly") } catch (_: Throwable) {}
            try { setInactiveHealth("SERVICE_STOPPED") } catch (_: Throwable) {}
        }
        val captureThreadDrained = try { releaseResources() } catch (_: Throwable) { false }
        if (unexpectedStop) {
            try { storeSessionState(SESSION_STATE_FAILED, DiagnosticStore.currentDirectory()) } catch (_: Throwable) {}
            // If the callback drained, prepare a partial archive now. Otherwise the
            // next process start will retry recovery from the persisted FAILED state.
            if (captureThreadDrained) {
                try { recoverInterruptedSession(applicationContext) } catch (_: Throwable) {}
            }
        }
        super.onDestroy()
    }

    companion object {
        private val captureWorkerGate = CaptureWorkerSessionGate()

        const val START = "com.nnbbot.capture.START"
        const val STOP = "com.nnbbot.capture.STOP"
        const val PAUSE = "com.nnbbot.capture.PAUSE"
        const val RESUME = "com.nnbbot.capture.RESUME"
        const val RESULT_CODE = "projection_result_code"
        const val RESULT_DATA = "projection_result_data"
        const val PREF_SESSION_STATE = "diagnostic_session_state"
        const val PREF_SESSION_DIRECTORY = "diagnostic_session_directory"
        const val SESSION_STATE_IDLE = "IDLE"
        const val SESSION_STATE_RECORDING = "RECORDING"
        const val SESSION_STATE_FINALIZING = "FINALIZING"
        const val SESSION_STATE_READY = "READY"
        const val SESSION_STATE_UPLOADING = "UPLOADING"
        const val SESSION_STATE_UPLOADED = "UPLOADED"
        const val SESSION_STATE_UPLOAD_FAILED = "UPLOAD_FAILED"
        const val SESSION_STATE_FAILED = "FAILED"

        /**
         * A process restart destroys MediaProjection and its HandlerThread. Recover the
         * last persisted in-progress directory before the UI allows another session.
         */
        fun recoverInterruptedSession(context: Context) {
            val appContext = context.applicationContext
            val prefs = appContext.getSharedPreferences("runtime", Context.MODE_PRIVATE)
            val state = prefs.getString(PREF_SESSION_STATE, SESSION_STATE_IDLE)
            val persistedPath = prefs.getString(PREF_SESSION_DIRECTORY, null)
            val sessionDirectory = persistedPath?.let { java.io.File(it) }
            val exportIncomplete = sessionDirectory?.isDirectory == true &&
                (!java.io.File(sessionDirectory, "report.json").isFile ||
                    !java.io.File(sessionDirectory, "manifest.json").isFile ||
                    !java.io.File(sessionDirectory, "events.jsonl").isFile)
            val wasInProgress = prefs.getBoolean("capture_active", false) ||
                state == SESSION_STATE_RECORDING || state == SESSION_STATE_FINALIZING ||
                (state == SESSION_STATE_FAILED && exportIncomplete)
            if (!wasInProgress) return
            prefs.edit()
                .putBoolean("capture_active", false)
                .putBoolean("capture_paused", false)
                .putString("capture_health", "RECOVERING_DIAGNOSTICS")
                .putString(PREF_SESSION_STATE, SESSION_STATE_FINALIZING)
                .apply()

            if (sessionDirectory == null || !sessionDirectory.isDirectory) {
                prefs.edit()
                    .putString(PREF_SESSION_STATE, SESSION_STATE_FAILED)
                    .putString("capture_health", "INCOMPLETE")
                    .putString("upload_status_message", "Предыдущая запись прервана; папка сессии не найдена.")
                    .apply()
                return
            }

            Thread({
                val exported = DiagnosticExporter.export(appContext, sessionDirectory)
                val editor = prefs.edit()
                    .putString(PREF_SESSION_STATE, if (exported != null) SESSION_STATE_READY else SESSION_STATE_FAILED)
                    .putString("capture_health", "INCOMPLETE")
                    .putString(
                        "upload_status_message",
                        if (exported != null) {
                            "Предыдущая запись прервана перезапуском процесса; частичный архив готов к отправке."
                        } else {
                            "Предыдущая запись прервана; подготовить архив автоматически не удалось."
                        }
                    )
                if (exported != null) editor.putString(PREF_SESSION_DIRECTORY, exported.absolutePath)
                editor.apply()
            }, "NNBBot-Diagnostic-Recovery").start()
        }

        private const val CHANNEL = "nnbbot_capture"
        private const val NOTIFICATION_ID = 401
        private const val FRAME_INTERVAL_MS = 1_800L
        private const val STALL_TIMEOUT_MS = 8_000L
        private const val WATCHDOG_INTERVAL_MS = 2_000L
        private const val HEARTBEAT_INTERVAL_MS = 15_000L
        private const val IMAGE_READER_MAX_IMAGES = 2
    }
}
