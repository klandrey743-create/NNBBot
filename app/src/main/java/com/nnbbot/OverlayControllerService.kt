package com.nbbot

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import java.io.File

class OverlayControllerService : Service() {
    private var wm: WindowManager? = null
    private var panel: View? = null
    private var params: WindowManager.LayoutParams? = null
    private var playButton: TextView? = null
    private var uploadButton: TextView? = null
    private var uploadIndicator: TextView? = null
    private var uploadStatus: TextView? = null
    private val runtimePrefs by lazy { getSharedPreferences("runtime", MODE_PRIVATE) }
    private val runtimeListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "capture_active" || key == "capture_paused") refreshPlayButton()
        if (key == CaptureService.PREF_SESSION_STATE ||
            key == CaptureService.PREF_SESSION_DIRECTORY ||
            key == "capture_active" ||
            key == "upload_progress_current" ||
            key == "upload_progress_total" ||
            key == "upload_progress_stage" ||
            key == "upload_status_message"
        ) refreshUploadButton()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val channel = "nnbbot_overlay"
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(channel, "NNBBot floating controller", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val notification = NotificationCompat.Builder(this, channel)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("NNBBot controller")
            .setContentText("Пульт управления активен").setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(402, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else startForeground(402, notification)
        // A process death kills the in-flight worker. Convert its persisted state
        // to a retryable failure; the uploader will resume from cached blob SHAs.
        if (runtimePrefs.getString(CaptureService.PREF_SESSION_STATE, CaptureService.SESSION_STATE_IDLE) ==
            CaptureService.SESSION_STATE_UPLOADING
        ) {
            runtimePrefs.edit()
                .putString(CaptureService.PREF_SESSION_STATE, CaptureService.SESSION_STATE_UPLOAD_FAILED)
                .putString("upload_status_message", "Отправка прервана · нажми ОТПРАВИТЬ")
                .apply()
        }
        runtimePrefs.registerOnSharedPreferenceChangeListener(runtimeListener)
        if (android.provider.Settings.canDrawOverlays(this)) attachPanel()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun attachPanel() {
        if (panel != null) return
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(4), dp(4), dp(4), dp(3))
            background = GradientDrawable().apply {
                cornerRadius = dp(7).toFloat()
                setColor(Color.argb(218, 22, 25, 31))
            }
        }

        val controlsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val drag = TextView(this).apply {
            text = "⋮"
            textSize = 18f
            includeFontPadding = false
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setOnTouchListener(DragListener())
            contentDescription = "Переместить панель"
        }
        controlsRow.addView(drag, LinearLayout.LayoutParams(dp(12), dp(32)).apply {
            marginEnd = dp(3)
        })

        fun addButton(label: String, description: String, click: () -> Unit): TextView {
            val button = TextView(this).apply {
                text = label
                textSize = 16f
                includeFontPadding = false
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                setPadding(0, 0, 0, 0)
                minWidth = 0
                minHeight = 0
                background = GradientDrawable().apply {
                    cornerRadius = dp(5).toFloat()
                    setColor(Color.argb(72, 255, 255, 255))
                }
                contentDescription = description
                setOnClickListener { click() }
            }
            controlsRow.addView(button, LinearLayout.LayoutParams(dp(36), dp(32)).apply {
                marginEnd = dp(3)
            })
            return button
        }

        playButton = addButton("▶", "Запустить или приостановить запись") {
            val prefs = getSharedPreferences("runtime", MODE_PRIVATE)
            val sessionState = prefs.getString(CaptureService.PREF_SESSION_STATE, CaptureService.SESSION_STATE_IDLE)
            if (sessionState == CaptureService.SESSION_STATE_FINALIZING) {
                Toast.makeText(this, "Предыдущая сессия ещё сохраняется. Подожди завершения.", Toast.LENGTH_SHORT).show()
            } else if (!prefs.getBoolean("capture_active", false)) {
                startActivity(Intent(this, MainActivity::class.java).apply {
                    action = MainActivity.ACTION_START_CAPTURE
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                })
            } else {
                val paused = !prefs.getBoolean("capture_paused", false)
                startService(Intent(this, CaptureService::class.java).setAction(
                    if (paused) CaptureService.PAUSE else CaptureService.RESUME
                ))
            }
            refreshPlayButton()
        }
        addButton("■", "Остановить запись и закрыть текущую сессию") {
            startService(Intent(this, CaptureService::class.java).setAction(CaptureService.STOP))
        }
        addButton("×", "Остановить запись и закрыть панель") {
            startService(Intent(this, CaptureService::class.java).setAction(CaptureService.STOP))
            stopSelf()
        }
        container.addView(controlsRow)

        val uploadRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val manualUploadButton = TextView(this).apply {
            text = "ОТПРАВИТЬ"
            textSize = 9f
            includeFontPadding = false
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(3), 0, dp(3), 0)
            background = GradientDrawable().apply {
                cornerRadius = dp(4).toFloat()
                setColor(Color.argb(88, 255, 255, 255))
            }
            contentDescription = "Вручную отправить завершённую диагностическую сессию в GitHub"
            setOnClickListener { uploadCurrentSession() }
        }
        uploadButton = manualUploadButton
        uploadRow.addView(manualUploadButton, LinearLayout.LayoutParams(dp(88), dp(16)).apply {
            marginEnd = dp(3)
        })

        val indicatorView = TextView(this).apply {
            text = "●"
            textSize = 13f
            includeFontPadding = false
            gravity = Gravity.CENTER
            contentDescription = "Индикатор состояния диагностической записи"
        }
        uploadIndicator = indicatorView
        uploadRow.addView(indicatorView, LinearLayout.LayoutParams(dp(14), dp(16)))
        container.addView(uploadRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(20)
        ).apply { topMargin = dp(2) })

        val statusView = TextView(this).apply {
            text = " "
            textSize = 8f
            includeFontPadding = false
            setTextColor(Color.LTGRAY)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            maxWidth = dp(124)
            contentDescription = "Краткий статус загрузки диагностической сессии"
        }
        uploadStatus = statusView
        container.addView(statusView, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(12)
        ))

        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") (WindowManager.LayoutParams.TYPE_PHONE)
        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            type, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.END; x = 12; y = 220 }
        try {
            wm?.addView(container, params)
            panel = container
            refreshPlayButton()
            refreshUploadButton()
        } catch (t: Throwable) {
            DiagnosticStore.event("overlay_attach_failed", mapOf("error" to t.javaClass.simpleName))
        }
    }

    private fun refreshPlayButton() {
        val active = runtimePrefs.getBoolean("capture_active", false)
        val paused = runtimePrefs.getBoolean("capture_paused", false)
        playButton?.text = if (active && !paused) "Ⅱ" else "▶"
    }

    private fun refreshUploadButton() {
        val state = runtimePrefs.getString(CaptureService.PREF_SESSION_STATE, CaptureService.SESSION_STATE_IDLE)
            ?: CaptureService.SESSION_STATE_IDLE
        uploadIndicator?.apply {
            val color = when (state) {
                CaptureService.SESSION_STATE_RECORDING -> Color.rgb(255, 193, 7)
                CaptureService.SESSION_STATE_UPLOADED -> Color.rgb(46, 204, 113)
                CaptureService.SESSION_STATE_FINALIZING,
                CaptureService.SESSION_STATE_READY,
                CaptureService.SESSION_STATE_UPLOADING,
                CaptureService.SESSION_STATE_UPLOAD_FAILED -> Color.rgb(244, 67, 54)
                else -> Color.GRAY
            }
            setTextColor(color)
            contentDescription = when (state) {
                CaptureService.SESSION_STATE_RECORDING -> "Жёлтый индикатор: лог записывается"
                CaptureService.SESSION_STATE_UPLOADED -> "Зелёный индикатор: вся папка лога опубликована и проверена"
                CaptureService.SESSION_STATE_FINALIZING -> "Красный индикатор: запись остановлена, файлы подготавливаются"
                CaptureService.SESSION_STATE_READY,
                CaptureService.SESSION_STATE_UPLOADING,
                CaptureService.SESSION_STATE_UPLOAD_FAILED -> "Красный индикатор: запись остановлена, лог ещё не отправлен полностью"
                else -> "Индикатор: нет активной диагностической сессии"
            }
        }
        val total = runtimePrefs.getInt("upload_progress_total", 0)
        val stage = runtimePrefs.getString("upload_progress_stage", "").orEmpty()
        val error = runtimePrefs.getString("upload_status_message", "").orEmpty()
        uploadStatus?.text = when (state) {
            CaptureService.SESSION_STATE_RECORDING -> "Запись лога"
            CaptureService.SESSION_STATE_FINALIZING -> "Сохранение файлов…"
            CaptureService.SESSION_STATE_UPLOADING -> if (total > 0) "$stage" else "Подключение к GitHub…"
            CaptureService.SESSION_STATE_UPLOADED -> "Готово · $total файлов"
            CaptureService.SESSION_STATE_UPLOAD_FAILED -> error.ifBlank { "Ошибка отправки · повтори" }
            CaptureService.SESSION_STATE_READY -> "Остановлено · готово к отправке"
            else -> " "
        }
        uploadButton?.apply {
            text = when (state) {
                CaptureService.SESSION_STATE_UPLOADING -> "ОТПРАВКА…"
                CaptureService.SESSION_STATE_UPLOADED -> "ОТПРАВЛЕНО"
                else -> "ОТПРАВИТЬ"
            }
            isEnabled = state == CaptureService.SESSION_STATE_READY ||
                state == CaptureService.SESSION_STATE_UPLOAD_FAILED
            alpha = if (isEnabled) 1f else 0.62f
        }
    }

    private fun uploadCurrentSession() {
        if (runtimePrefs.getBoolean("capture_active", false)) {
            Toast.makeText(this, "Сначала останови запись кнопкой ■.", Toast.LENGTH_SHORT).show()
            return
        }
        val state = runtimePrefs.getString(CaptureService.PREF_SESSION_STATE, CaptureService.SESSION_STATE_IDLE)
        if (state == CaptureService.SESSION_STATE_UPLOADED) {
            Toast.makeText(this, "Эта сессия уже отправлена.", Toast.LENGTH_SHORT).show()
            return
        }
        if (state != CaptureService.SESSION_STATE_READY && state != CaptureService.SESSION_STATE_UPLOAD_FAILED) {
            Toast.makeText(this, "Нет завершённой сессии для отправки.", Toast.LENGTH_SHORT).show()
            return
        }
        if (!UploadConfigStore.isConfigured(this)) {
            Toast.makeText(this, "Сначала настрой GitHub в приложении NNBBot.", Toast.LENGTH_LONG).show()
            return
        }
        val path = runtimePrefs.getString(CaptureService.PREF_SESSION_DIRECTORY, null)
        val sessionDirectory = path?.let(::File)
        if (sessionDirectory == null || !sessionDirectory.isDirectory) {
            Toast.makeText(this, "Папка последней сессии не найдена.", Toast.LENGTH_LONG).show()
            return
        }

        runtimePrefs.edit()
            .putString(CaptureService.PREF_SESSION_STATE, CaptureService.SESSION_STATE_UPLOADING)
            .putInt("upload_progress_current", 0)
            .putInt("upload_progress_total", 0)
            .putString("upload_progress_stage", "Подключение к GitHub…")
            .putString("upload_status_message", "")
            .apply()
        refreshUploadButton()
        Thread {
            val result = GitHubUploader.upload(this, sessionDirectory) { progress ->
                runtimePrefs.edit()
                    .putInt("upload_progress_current", progress.completed)
                    .putInt("upload_progress_total", progress.total)
                    .putString("upload_progress_stage", progress.stage)
                    .apply()
            }
            val currentPath = runtimePrefs.getString(CaptureService.PREF_SESSION_DIRECTORY, null)
            val currentState = runtimePrefs.getString(CaptureService.PREF_SESSION_STATE, CaptureService.SESSION_STATE_IDLE)
            if (currentPath == sessionDirectory.absolutePath && currentState == CaptureService.SESSION_STATE_UPLOADING) {
                runtimePrefs.edit()
                    .putString(
                        CaptureService.PREF_SESSION_STATE,
                        if (result.success) CaptureService.SESSION_STATE_UPLOADED else CaptureService.SESSION_STATE_UPLOAD_FAILED
                    )
                    .putString("upload_status_message", result.message)
                    .apply()
            }
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
                refreshUploadButton()
            }
        }.start()
    }

    private inner class DragListener : View.OnTouchListener {
        private var x = 0
        private var y = 0
        private var rawX = 0f
        private var rawY = 0f
        override fun onTouch(v: View, event: MotionEvent): Boolean {
            val p = params ?: return false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    x = p.x
                    y = p.y
                    rawX = event.rawX
                    rawY = event.rawY
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    p.x = (x - (event.rawX - rawX).toInt()).coerceAtLeast(0)
                    p.y = (y + (event.rawY - rawY).toInt()).coerceAtLeast(0)
                    panel?.let { wm?.updateViewLayout(it, p) }
                    return true
                }
                MotionEvent.ACTION_UP -> return true
            }
            return false
        }
    }

    override fun onDestroy() {
        runtimePrefs.unregisterOnSharedPreferenceChangeListener(runtimeListener)
        try { if (panel != null) wm?.removeView(panel) } catch (_: Throwable) {}
        panel = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
