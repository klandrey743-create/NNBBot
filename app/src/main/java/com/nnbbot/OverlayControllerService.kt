package com.nbbot

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat

class OverlayControllerService : Service() {
    private var wm: WindowManager? = null
    private var panel: View? = null
    private var params: WindowManager.LayoutParams? = null
    private var playButton: Button? = null
    private val runtimePrefs by lazy { getSharedPreferences("runtime", MODE_PRIVATE) }
    private val runtimeListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "capture_active" || key == "capture_paused") refreshPlayButton()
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
        runtimePrefs.registerOnSharedPreferenceChangeListener(runtimeListener)
        if (android.provider.Settings.canDrawOverlays(this)) attachPanel()
    }

    private fun attachPanel() {
        if (panel != null) return
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(3, 3, 3, 3)
            setBackgroundColor(Color.argb(210, 22, 25, 31))
        }
        val drag = TextView(this).apply {
            text = "⋮"
            textSize = 22f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(5, 0, 5, 0)
            setOnTouchListener(DragListener())
        }
        row.addView(drag)
        fun addButton(label: String, click: () -> Unit): Button {
            val button = Button(this).apply {
                text = label
                textSize = 12f
                isAllCaps = false
                minWidth = 42
                minHeight = 44
                setPadding(3, 0, 3, 0)
                setOnClickListener { click() }
            }
            row.addView(button)
            return button
        }
        playButton = addButton("▶") {
            val prefs = getSharedPreferences("runtime", MODE_PRIVATE)
            if (!prefs.getBoolean("capture_active", false)) {
                startActivity(Intent(this, MainActivity::class.java).apply {
                    action = MainActivity.ACTION_START_CAPTURE
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                })
            } else {
                val paused = !prefs.getBoolean("capture_paused", false)
                startService(Intent(this, CaptureService::class.java).setAction(if (paused) CaptureService.PAUSE else CaptureService.RESUME))
            }
            refreshPlayButton()
        }
        addButton("■") {
            startService(Intent(this, CaptureService::class.java).setAction(CaptureService.STOP))
        }
        addButton("×") {
            startService(Intent(this, CaptureService::class.java).setAction(CaptureService.STOP))
            stopSelf()
        }
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") (WindowManager.LayoutParams.TYPE_PHONE)
        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            type, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.END; x = 12; y = 220 }
        try { wm?.addView(row, params); panel = row } catch (t: Throwable) {
            DiagnosticStore.event("overlay_attach_failed", mapOf("error" to t.javaClass.simpleName))
        }
    }

    private fun refreshPlayButton() {
        val active = runtimePrefs.getBoolean("capture_active", false)
        val paused = runtimePrefs.getBoolean("capture_paused", false)
        playButton?.text = if (active && !paused) "Ⅱ" else "▶"
    }

    private inner class DragListener : View.OnTouchListener {
        private var x = 0
        private var y = 0
        private var rawX = 0f
        private var rawY = 0f
        override fun onTouch(v: View, event: MotionEvent): Boolean {
            val p = params ?: return false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> { x = p.x; y = p.y; rawX = event.rawX; rawY = event.rawY; return true }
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
