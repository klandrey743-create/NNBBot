package com.nbbot

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import org.json.JSONObject

data class PreparedAppUpdate(
    val file: File,
    val versionCode: Long,
    val versionName: String,
    val releaseName: String
)

object AppUpdater {
    private const val OWNER = "klandrey743-create"
    private const val REPOSITORY = "NNBBot"
    private const val API_URL = "https://api.github.com/repos/$OWNER/$REPOSITORY/releases/latest"
    private const val APK_ASSET = "NNBBot.apk"
    private const val MANIFEST_ASSET = "NNBBot-update.json"
    private const val MAX_APK_BYTES = 120L * 1024L * 1024L
    private const val MAX_MANIFEST_BYTES = 64L * 1024L
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .callTimeout(120, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    @Throws(IOException::class, SecurityException::class)
    fun checkAndDownload(context: Activity): PreparedAppUpdate? {
        val release = JSONObject(requestText(API_URL, MAX_MANIFEST_BYTES))
        if (release.optBoolean("draft", true) || release.optBoolean("prerelease", true)) {
            throw IOException("Последний релиз GitHub ещё не опубликован.")
        }

        val assetUrls = mutableMapOf<String, String>()
        val assets = release.optJSONArray("assets")
            ?: throw IOException("В релизе GitHub нет списка файлов.")
        for (i in 0 until assets.length()) {
            val asset = assets.getJSONObject(i)
            val name = asset.optString("name")
            val url = asset.optString("browser_download_url")
            if (name.isNotBlank() && url.startsWith("https://github.com/")) {
                assetUrls[name] = url
            }
        }

        val manifestUrl = assetUrls[MANIFEST_ASSET]
            ?: throw IOException("В релизе отсутствует файл $MANIFEST_ASSET.")
        val manifest = JSONObject(requestText(manifestUrl, MAX_MANIFEST_BYTES))
        if (manifest.optInt("schemaVersion") != 1) {
            throw IOException("Неподдерживаемый формат манифеста обновления.")
        }
        if (manifest.optString("packageName") != context.packageName) {
            throw SecurityException("Обновление предназначено для другого приложения.")
        }

        val newVersionCode = manifest.optLong("versionCode", -1L)
        val newVersionName = manifest.optString("versionName", "неизвестно")
        val assetName = manifest.optString("apkAsset")
        val expectedSha256 = manifest.optString("sha256").lowercase()
        val tagName = release.optString("tag_name")
        val manifestTag = manifest.optString("tagName")
        if (newVersionCode <= 0L || assetName != APK_ASSET || !isSha256Hex(expectedSha256)) {
            throw IOException("Манифест обновления содержит некорректные данные.")
        }
        if (manifestTag.isNotBlank() && manifestTag != tagName) {
            throw SecurityException("Манифест не соответствует опубликованному релизу.")
        }

        val installedVersion = installedVersionCode(context.packageManager, context.packageName)
        if (newVersionCode <= installedVersion) return null

        val apkUrl = assetUrls[APK_ASSET]
            ?: throw IOException("В релизе отсутствует APK.")
        val updateDirectory = File(context.cacheDir, "updates").apply { mkdirs() }
        val finalApk = File(updateDirectory, "NNBBot-$newVersionCode.apk")
        val partialApk = File(updateDirectory, "NNBBot-$newVersionCode.apk.part")
        partialApk.delete()

        try {
            download(apkUrl, partialApk)
            val actualSha256 = sha256(partialApk)
            if (!actualSha256.equals(expectedSha256, ignoreCase = true)) {
                throw SecurityException("Контрольная сумма APK не совпала. Установка отменена.")
            }
            val archiveVersion = verifyApk(context, partialApk)
            if (archiveVersion != newVersionCode) {
                throw SecurityException("Версия APK не совпадает с манифестом релиза.")
            }
            if (finalApk.exists()) finalApk.delete()
            if (!partialApk.renameTo(finalApk)) {
                throw IOException("Не удалось сохранить скачанное обновление.")
            }
        } catch (error: Exception) {
            partialApk.delete()
            throw error
        }

        return PreparedAppUpdate(
            file = finalApk,
            versionCode = newVersionCode,
            versionName = newVersionName,
            releaseName = release.optString("name", tagName)
        )
    }

    fun installedVersionName(context: Activity): String {
        return try {
            getPackageInfo(context.packageManager, context.packageName, 0).versionName ?: "неизвестно"
        } catch (_: Exception) {
            "неизвестно"
        }
    }

    fun canInstallFromThisApp(context: Activity): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            context.packageManager.canRequestPackageInstalls()
    }

    fun openInstallPermissionSettings(activity: Activity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            activity.startActivity(
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:$\{activity.packageName}")
                )
            )
        }
    }

    fun findPreparedUpdate(context: Activity): File? {
        val directory = File(context.cacheDir, "updates")
        val installedVersion = installedVersionCode(context.packageManager, context.packageName)
        return directory.listFiles()
            ?.filter { it.isFile && it.name.matches(Regex("NNBBot-[0-9]+\\.apk")) }
            ?.sortedByDescending { it.lastModified() }
            ?.firstOrNull { file ->
                try {
                    verifyApk(context, file) > installedVersion
                } catch (_: Exception) {
                    false
                }
            }
    }

    fun launchInstaller(activity: Activity, apk: File) {
        if (!canInstallFromThisApp(activity)) {
            throw SecurityException("Android ещё не разрешил NNBBot устанавливать обновления.")
        }
        val uri = FileProvider.getUriForFile(
            activity,
            "$\{activity.packageName}.fileprovider",
            apk
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        activity.startActivity(intent)
    }

    private fun requestText(url: String, maxBytes: Long): String {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "NNBBot-Android-Updater")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("GitHub вернул HTTP " + response.code + ".")
            val body = response.body ?: throw IOException("GitHub вернул пустой ответ.")
            if (body.contentLength() > maxBytes) throw IOException("Ответ GitHub слишком большой.")
            val bytes = body.byteStream().use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(4096)
                var total = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > maxBytes) throw IOException("Ответ GitHub слишком большой.")
                    output.write(buffer, 0, read)
                }
                output.toByteArray()
            }
            return bytes.toString(Charsets.UTF_8)
        }
    }

    private fun download(url: String, destination: File) {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "NNBBot-Android-Updater")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Не удалось скачать APK: HTTP " + response.code + ".")
            val body = response.body ?: throw IOException("GitHub вернул пустой APK.")
            val contentLength = body.contentLength()
            if (contentLength > MAX_APK_BYTES) throw IOException("APK превышает допустимый размер.")
            FileOutputStream(destination).use { output ->
                body.byteStream().use { input ->
                    val buffer = ByteArray(16 * 1024)
                    var total = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        total += read
                        if (total > MAX_APK_BYTES) throw IOException("APK превышает допустимый размер.")
                        output.write(buffer, 0, read)
                    }
                }
                output.fd.sync()
            }
        }
        if (!destination.isFile || destination.length() == 0L) {
            throw IOException("Скачанный APK пуст.")
        }
    }

    private fun verifyApk(context: Activity, apk: File): Long {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }
        val archive = getArchiveInfo(pm, apk.absolutePath, flags)
            ?: throw SecurityException("Скачанный файл не является APK.")
        if (archive.packageName != context.packageName) {
            throw SecurityException("APK имеет другой идентификатор приложения.")
        }

        val installed = getPackageInfo(pm, context.packageName, flags)
        val installedSigners = signatureDigests(installed)
        val archiveSigners = signatureDigests(archive)
        if (installedSigners.isEmpty() || installedSigners != archiveSigners) {
            throw SecurityException("Подпись APK отличается от установленной версии.")
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            archive.longVersionCode
        } else {
            archive.versionCode.toLong()
        }
    }

    @Suppress("DEPRECATION")
    private fun getPackageInfo(pm: PackageManager, name: String, flags: Int): PackageInfo {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(name, PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            pm.getPackageInfo(name, flags)
        }
    }

    @Suppress("DEPRECATION")
    private fun getArchiveInfo(pm: PackageManager, path: String, flags: Int): PackageInfo? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(path, PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            pm.getPackageArchiveInfo(path, flags)
        }
    }

    @Suppress("DEPRECATION")
    private fun signatureDigests(info: PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.apkContentsSigners
        } else {
            info.signatures
        }
        return signatures?.map { sha256(it.toByteArray()) }?.toSet() ?: emptySet()
    }

    private fun installedVersionCode(pm: PackageManager, name: String): Long {
        val info = getPackageInfo(pm, name, 0)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            info.versionCode.toLong()
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun sha256(value: ByteArray): String {
        return MessageDigest.getInstance("SHA-256").digest(value)
            .joinToString("") { "%02x".format(it) }
    }
}

internal fun isSha256Hex(value: String): Boolean =
    value.matches(Regex("^[0-9a-fA-F]{64}$"))
