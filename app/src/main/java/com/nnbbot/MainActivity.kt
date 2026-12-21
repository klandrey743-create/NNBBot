package com.nbbot

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.provider.DocumentsContract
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
        if (requestCode == FOLDER_REQUEST) {
            if (resultCode == RESULT_OK && data?.data != null) {
                val tree = data.data!!
                val readFlags = data.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION
                try {
                    require(readFlags != 0) { "Android не выдал разрешение на чтение выбранной папки." }
                    contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    getSharedPreferences("game_inventory", MODE_PRIVATE).edit()
                        .putString("tree_uri", tree.toString()).apply()
                    status.text = "Папка выбрана. Нажми кнопку сканирования ещё раз."
                } catch (e: Exception) {
                    status.text = "Не удалось сохранить доступ к папке: ${e.message}"
                }
            } else {
                status.text = "Выбор папки отменён."
            }
            return
        }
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
        body.addView(TextView(this).apply {
            text = "Настройка ручной отправки в приватный GitHub"
            textSize = 18f
            setPadding(0, 24, 0, 8)
        })
        repo = EditText(this).apply { hint = "owner/private-diagnostics"; setSingleLine(true) }
        token = EditText(this).apply { hint = "Fine-grained GitHub token"; inputType = 129; setSingleLine(true) }
        body.addView(repo)
        body.addView(token)
        body.addView(TextView(this).apply {
            text = "Отправка не выполняется автоматически. После остановки записи нажми «ОТПРАВИТЬ» в плавающей панели."
            textSize = 12f
            setPadding(0, 0, 0, 8)
        })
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
        body.addView(button("Сканировать папку игры и отправить каталог") { scanAndUploadGameFolder() })
        body.addView(button("Проверить подключение") {
            Thread {
                val message = GitHubUploader.testConnection(this)
                runOnUiThread { status.text = message }
            }.start()
        })
        body.addView(TextView(this).apply {
            text = "Режим первой версии: только наблюдение. Приложение не запрашивает Accessibility Service и не отправляет игровые касания. Классификатор экранов, реконструкция карты и планировщик будут развиваться после анализа реальных диагностических сессий."
            textSize = 13f
            setPadding(0, 24, 0, 0)
        })
        val scroll = ScrollView(this)
        scroll.addView(body)
        setContentView(scroll, ViewGroup.LayoutParams(-1, -1))
    }

    private fun scanAndUploadGameFolder() {
        if (!UploadConfigStore.isConfigured(this)) {
            status.text = "Сначала настрой приватный GitHub: укажи owner/repo и токен."
            return
        }
        val saved = getSharedPreferences("game_inventory", MODE_PRIVATE).getString("tree_uri", null)
        if (saved.isNullOrBlank()) {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            }
            startActivityForResult(intent, FOLDER_REQUEST)
            status.text = "Выбери папку Download/Log/NoNameBelow-51."
            return
        }
        val tree = try { Uri.parse(saved) } catch (_: Exception) { null }
        if (tree == null) {
            status.text = "Сохранённый путь к папке недействителен. Выбери папку заново."
            return
        }
        status.text = "Сканирую папку и вложенные каталоги. Содержимое файлов не читается..."
        Thread {
            val result = try {
                val inventory = GameFolderInventory.scan(this, tree)
                runOnUiThread { status.text = "Найдено ${inventory.optInt("fileCount")} файлов и ${inventory.optInt("directoryCount")} папок. Отправляю справочник в GitHub..." }
                GitHubUploader.uploadInventory(this, inventory)
            } catch (e: Exception) {
                UploadResult(false, e.message ?: "Ошибка сканирования папки.", 0, 0)
            }
            runOnUiThread {
                status.text = if (result.success) {
                    "Каталог файлов отправлен в GitHub. ${result.message}"
                } else {
                    "Не удалось отправить каталог: ${result.message}"
                }
            }
        }.start()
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
        val sessionState = getSharedPreferences("runtime", MODE_PRIVATE)
            .getString(CaptureService.PREF_SESSION_STATE, CaptureService.SESSION_STATE_IDLE)
        if (sessionState == CaptureService.SESSION_STATE_FINALIZING) {
            status.text = "Подготавливается предыдущая диагностическая сессия. Подожди завершения."
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            status.text = "Разреши NNBBot показываться поверх других приложений."
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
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

    private fun refresh() {
        val health = getSharedPreferences("runtime", MODE_PRIVATE)
            .getString("capture_health", "IDLE") ?: "IDLE"
        val healthText = when (health) {
            "STARTING" -> "Захват: запускается"
            "RECOVERING_DIAGNOSTICS" -> "Предыдущая сессия восстанавливается после перезапуска"
            "WAITING_FOR_FRAMES" -> "Захват: ожидается первый кадр"
            "OK" -> "Захват: кадры поступают"
            "PAUSED" -> "Захват: приостановлен пользователем"
            "STALLED" -> "ВНИМАНИЕ: новые кадры не поступают более 8 секунд"
            "RECOVERING" -> "Захват завис: NNBBot пытается восстановить поток кадров"
            "PROJECTION_STOPPED" -> "Захват остановлен Android (возможна другая запись экрана или системное событие)"
            "COMPLETE" -> "Захват завершён: полнота по кадрам подтверждена"
            "INCOMPLETE" -> "Захват завершён: запись неполная, проверь папку диагностики"
            "START_FAILED" -> "Ошибка запуска захвата"
            "SERVICE_STOPPED" -> "Сервис захвата неожиданно остановился"
            else -> "Захват: не запущен"
        }
        status.text = listOf(
            "Overlay: ${if (Settings.canDrawOverlays(this)) "разрешён" else "не разрешён"}",
            "GitHub upload: ${if (UploadConfigStore.isConfigured(this)) "настроен" else "не настроен"}",
            healthText,
            "Режим: OBSERVE — без игровых касаний и жестов"
        ).joinToString("\n")
        if (::repo.isInitialized && UploadConfigStore.isConfigured(this)) repo.setText(UploadConfigStore.repository(this))
    }

    companion object {
        const val ACTION_START_CAPTURE = "com.nnbbot.action.START_CAPTURE"
        private const val PROJECTION_REQUEST = 42
        private const val FOLDER_REQUEST = 43
    }
}
