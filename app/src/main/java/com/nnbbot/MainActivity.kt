package com.nbbot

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

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var updateStatus: TextView
    private lateinit var repo: EditText
    private lateinit var token: EditText
    private var awaitingInstallPermission = false
    private var updateCheckRunning = false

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
            moveTaskToBack(true)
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

    override fun onResume() {
        super.onResume()
        if (!::updateStatus.isInitialized) return
        refresh()
        if (awaitingInstallPermission && AppUpdater.canInstallFromThisApp(this)) {
            awaitingInstallPermission = false
            installPreparedUpdate()
        } else if (AppUpdater.findPreparedUpdate(this) != null) {
            updateStatus.text = "Обновление скачано и проверено. Нажми «Установить скачанное обновление»."
        }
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
        body.addView(TextView(this).apply {
            text = "Версия: ${AppUpdater.installedVersionName(this@MainActivity)}"
            textSize = 13f
            setPadding(0, 10, 0, 0)
        })
        updateStatus = TextView(this).apply {
            text = "Обновление проверяется вручную через GitHub Releases."
            textSize = 13f
            setPadding(0, 8, 0, 8)
        }
        body.addView(updateStatus)
        body.addView(button("Проверить обновления / Обновить") { checkForUpdates() })
        body.addView(button("Установить скачанное обновление") { installPreparedUpdate() })

        status = TextView(this).apply { textSize = 14f; setPadding(0, 20, 0, 18) }
        body.addView(status)
        body.addView(button("Проверить разрешения") { refresh() })
        body.addView(button("Запустить наблюдение") { startFlow() })
        body.addView(button("Остановить сессию") {
            startService(Intent(this, CaptureService::class.java).setAction(CaptureService.STOP))
        })
        body.addView(button("Создать диагностический ZIP") { createDiagnosticZip() })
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


    private fun createDiagnosticZip() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), DOWNLOAD_PERMISSION_REQUEST)
            status.text = "Разреши доступ к файлам, чтобы сохранить ZIP в Download."
            return
        }
        status.text = "Создаю диагностический ZIP и сохраняю в Download..."
        Thread {
            val archive = DiagnosticExporter.export(this)
            var uploadMessage: String? = null
            if (archive != null && UploadConfigStore.isConfigured(this)) {
                uploadMessage = if (GitHubUploader.upload(this, archive)) {
                    "Читаемые логи отправлены в приватный GitHub."
                } else {
                    "ZIP сохранён локально, но отправка в GitHub не удалась. Проверь подключение."
                }
            }
            runOnUiThread {
                status.text = when {
                    archive == null -> "Не удалось сохранить ZIP в Download. Проверь разрешения и журнал."
                    uploadMessage != null -> "Архив сохранён: Download/" + archive.name + "\\n" + uploadMessage.orEmpty()
                    else -> "Архив сохранён: Download/" + archive.name
                }
            }
        }.start()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == DOWNLOAD_PERMISSION_REQUEST) {
            if (grantResults.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED) createDiagnosticZip()
            else status.text = "Без разрешения Android не может сохранить ZIP в Download."
        }
    }

    private fun checkForUpdates() {
        if (updateCheckRunning) return
        updateCheckRunning = true
        updateStatus.text = "Проверяю GitHub Releases и готовлю обновление..."
        Thread {
            var prepared: PreparedAppUpdate? = null
            var error: String? = null
            try {
                prepared = AppUpdater.checkAndDownload(this)
            } catch (exception: Exception) {
                error = exception.message ?: exception.javaClass.simpleName
            }
            runOnUiThread {
                updateCheckRunning = false
                if (error != null) {
                    updateStatus.text = "Не удалось обновить приложение: $error"
                } else if (prepared == null) {
                    updateStatus.text = "Установлена последняя опубликованная версия."
                } else {
                    updateStatus.text = "Версия ${prepared.versionName} скачана. SHA-256 и подпись проверены."
                    installPreparedUpdate()
                }
            }
        }.start()
    }

    private fun installPreparedUpdate() {
        val apk = try {
            AppUpdater.findPreparedUpdate(this)
        } catch (exception: Exception) {
            updateStatus.text = "Не удалось проверить APK: ${exception.message ?: "ошибка"}"
            return
        }
        if (apk == null) {
            updateStatus.text = "Нет подготовленного обновления. Сначала нажми «Проверить обновления / Обновить»."
            return
        }
        if (!AppUpdater.canInstallFromThisApp(this)) {
            awaitingInstallPermission = true
            updateStatus.text = "Разреши NNBBot устанавливать обновления в настройках Android."
            AppUpdater.openInstallPermissionSettings(this)
            return
        }
        try {
            AppUpdater.launchInstaller(this, apk)
            updateStatus.text = "Открылось системное окно установки. Подтверди обновление Android."
        } catch (exception: Exception) {
            updateStatus.text = "Не удалось открыть установщик: ${exception.message ?: "ошибка"}"
        }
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
        return value.split(':').any { it.equals("$packageName/com.nbbot.NnbAccessibilityService", true) }
    }

    private fun refresh() {
        val health = getSharedPreferences("runtime", MODE_PRIVATE)
            .getString("capture_health", "IDLE") ?: "IDLE"
        val healthText = when (health) {
            "STARTING" -> "Захват: запускается"
            "WAITING_FOR_FRAMES" -> "Захват: ожидается первый кадр"
            "OK" -> "Захват: кадры поступают"
            "PAUSED" -> "Захват: приостановлен пользователем"
            "STALLED" -> "ВНИМАНИЕ: новые кадры не поступают более 8 секунд"
            "RECOVERING" -> "Захват завис: NNBBot пытается восстановить поток кадров"
            "PROJECTION_STOPPED" -> "Захват остановлен Android (возможна другая запись экрана или системное событие)"
            "COMPLETE" -> "Захват завершён: полнота по кадрам подтверждена"
            "INCOMPLETE" -> "Захват завершён: запись неполная, проверь диагностический ZIP"
            "START_FAILED" -> "Ошибка запуска захвата"
            "SERVICE_STOPPED" -> "Сервис захвата неожиданно остановился"
            else -> "Захват: не запущен"
        }
        status.text = listOf(
            "Overlay: ${if (Settings.canDrawOverlays(this)) "разрешён" else "не разрешён"}",
            "Accessibility: ${if (isAccessibilityEnabled()) "включена" else "не включена"}",
            "GitHub upload: ${if (UploadConfigStore.isConfigured(this)) "настроен" else "не настроен"}",
            healthText,
            "Режим: наблюдение без игровых касаний"
        ).joinToString("\n")
        if (::repo.isInitialized && UploadConfigStore.isConfigured(this)) repo.setText(UploadConfigStore.repository(this))
    }

    companion object {
        const val ACTION_START_CAPTURE = "com.nnbbot.action.START_CAPTURE"
        private const val PROJECTION_REQUEST = 42
        private const val DOWNLOAD_PERMISSION_REQUEST = 43
    }
}
