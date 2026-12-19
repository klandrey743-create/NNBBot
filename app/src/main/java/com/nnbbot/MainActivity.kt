package com.nbbbot

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.nbbbot.upload.DiagnosticsUploadWorker

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var repo: EditText
    private lateinit var token: EditText

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != PROJECTION_REQUEST) return
        if (resultCode == RESULT_OK && data != null) {
            ContextCompat.startForegroundService(this, Intent(this, OverlayControllerService::class.java))
            val service = Intent(this, CaptureService::class.java).apply {
                action = CaptureService.START
                putExtra(CaptureService.RESULT_CODE, resultCode)
                putExtra(CaptureService.RESULT_DATA, data)
            }
            ContextCompat.startForegroundService(this, service)
            DiagnosticStore.event("projection_consent_granted")
            refresh()
        } else {
            DiagnosticStore.event("projection_consent_denied")
            status.text = "Захват экрана не разрешён."
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        handleAction(intent)
        refresh()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleAction(intent)
    }

    private fun handleAction(intent: Intent?) {
        if (intent?.action == ACTION_START_CAPTURE) startFlow()
    }

    private fun buildUi() {
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 28, 24, 24)
        }
        body.addView(TextView(this).apply { text = "NNBBot"; textSize = 28f })
        body.addView(TextView(this).apply {
            text = "Наблюдение, распознавание и диагностические данные"
            textSize = 14f
        })
        status = TextView(this).apply { textSize = 14f; setPadding(0, 20, 0, 18) }
        body.addView(status)
        body.addView(button("Проверить разрешения") { refresh() })
        body.addView(button("Запустить наблюдение") { startFlow() })
        body.addView(button("Остановить сессию") {
            startService(Intent(this, CaptureService::class.java).setAction(CaptureService.STOP))
        })
        body.addView(button("Создать диагностический ZIP") {
            Thread {
                val file = DiagnosticExporter.export(this)
                runOnUiThread { status.text = file?.let { "Архив создан: ${it.name}" } ?: "Архив не создан. Проверь журнал." }
            }.start()
        })
        body.addView(TextView(this).apply {
            text = "Автоматическая отправка в приватный GitHub-репозиторий"
            textSize = 18f
            setPadding(0, 24, 0, 8)
        })
        repo = EditText(this).apply { hint = "owner/private-diagnostics"; setSingleLine(true) }
        token = EditText(this).apply { hint = "Fine-grained GitHub token"; inputType = 129; setSingleLine(true) }
        body.addView(repo)
        body.addView(token)
        body.addView(button("Сохранить токен и репозиторий") {
            val name = repo.text.toString().trim()
            val secret = token.text.toString()
            if (!name.matches(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")) || secret.isBlank()) {
                status.text = "Заполни owner/repo и токен. Не отправляй токен в чат."
            } else {
                UploadConfigStore.save(this, name, secret)
                token.setText("")
                status.text = "Токен зашифрован и сохранён в Android Keystore."
                DiagnosticStore.event("upload_configuration_saved", mapOf("repository" to name))
                refresh()
            }
        })
        body.addView(button("Проверить подключение") {
            Thread {
                val message = GitHubUploader.testConnection(this)
                runOnUiThread { status.text = message }
            }.start()
        })
        body.addView(TextView(this).apply {
            text = "Режим первой версии: наблюдение без игровых касаний. Классификатор экранов, реконструкция карты и планировщик будут включены после анализа реальных диагностических сессий."
            textSize = 13f
            setPadding(0, 24, 0, 0)
        })
        val scroll = ScrollView(this)
        scroll.addView(body)
        setContentView(scroll, ViewGroup.LayoutParams(-1, -1))
    }

    private fun button(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setOnClickListener { action() }
    }

    private fun startFlow() {
        if (!Settings.canDrawOverlays(this)) {
            status.text = "Разреши NNBBot показываться поверх других приложений."
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        if (!isAccessibilityEnabled()) {
            status.text = "Включи NNBBot в настройках специальных возможностей."
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return
        }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 41)
            status.text = "Разреши уведомления, затем снова нажми «Запустить наблюдение»."
            return
        }
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        startActivityForResult(manager.createScreenCaptureIntent(), PROJECTION_REQUEST)
    }

    private fun isAccessibilityEnabled(): Boolean {
        val value = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return value.split(':').any { it.equals("$packageName/com.nbbbot.NnbAccessibilityService", true) }
    }

    private fun refresh() {
        status.text = listOf(
            "Overlay: ${if (Settings.canDrawOverlays(this)) "разрешён" else "не разрешён"}",
            "Accessibility: ${if (isAccessibilityEnabled()) "включена" else "не включена"}",
            "GitHub upload: ${if (UploadConfigStore.isConfigured(this)) "настроен" else "не настроен"}",
            "Режим: наблюдение без игровых касаний"
        ).joinToString("\n")
        if (::repo.isInitialized && UploadConfigStore.isConfigured(this)) repo.setText(UploadConfigStore.repository(this))
    }

    companion object {
        const val ACTION_START_CAPTURE = "com.nnbbot.action.START_CAPTURE"
        private const val PROJECTION_REQUEST = 42
    }
}
