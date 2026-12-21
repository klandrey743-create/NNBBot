package com.nbbot

import org.json.JSONObject

data class UpdateManifestInfo(
    val versionCode: Long,
    val versionName: String,
    val apkAsset: String,
    val sha256: String
)

/**
 * Strictly validates release metadata before any APK download is started.
 * Keep this parser Android-free so its acceptance/rejection rules are unit tested.
 */
internal object UpdateManifestParser {
    fun parse(manifest: JSONObject, releaseTag: String, installedPackageName: String): UpdateManifestInfo {
        require(manifest.optInt("schemaVersion", -1) == 1) {
            "Неподдерживаемый формат манифеста обновления."
        }

        val packageName = manifest.optString("packageName")
        if (packageName != installedPackageName) {
            throw SecurityException("Обновление предназначено для другого приложения.")
        }

        val versionCode = manifest.optLong("versionCode", -1L)
        val versionName = manifest.optString("versionName")
        val apkAsset = manifest.optString("apkAsset")
        val sha256 = manifest.optString("sha256").lowercase()
        val manifestTag = manifest.optString("tagName")

        require(versionCode > 0L) { "В манифесте указана некорректная версия." }
        require(versionName.isNotBlank()) { "В манифесте отсутствует имя версии." }
        require(apkAsset == "NNBBot.apk") { "В манифесте указано неверное имя APK." }
        require(isSha256Hex(sha256)) { "В манифесте указана некорректная SHA-256." }
        if (releaseTag.isBlank() || manifestTag != releaseTag) {
            throw SecurityException("Манифест не соответствует опубликованному релизу.")
        }

        return UpdateManifestInfo(versionCode, versionName, apkAsset, sha256)
    }
}
