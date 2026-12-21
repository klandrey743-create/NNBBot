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
        val rawSchemaVersion = manifest.opt("schemaVersion")
        require(rawSchemaVersion is Int && rawSchemaVersion == 1) {
            "Неподдерживаемый формат манифеста обновления."
        }

        val packageName = manifest.optString("packageName")
        if (packageName != installedPackageName) {
            throw SecurityException("Обновление предназначено для другого приложения.")
        }

        val rawVersionCode = manifest.opt("versionCode")
        require(rawVersionCode is Int || rawVersionCode is Long) {
            "В манифесте указана некорректная версия."
        }
        val versionCode = (rawVersionCode as Number).toLong()
        require(versionCode in 1L..Int.MAX_VALUE.toLong()) {
            "В манифесте указана некорректная версия."
        }

        val versionName = manifest.optString("versionName")
        val apkAsset = manifest.optString("apkAsset")
        val sha256 = manifest.optString("sha256").lowercase()
        val manifestTag = manifest.optString("tagName")

        require(versionName.isNotBlank()) { "В манифесте отсутствует имя версии." }
        require(apkAsset == "NNBBot.apk") { "В манифесте указано неверное имя APK." }
        require(isSha256Hex(sha256)) { "В манифесте указана некорректная SHA-256." }
        if (releaseTag.isBlank() || manifestTag != releaseTag) {
            throw SecurityException("Манифест не соответствует опубликованному релизу.")
        }

        return UpdateManifestInfo(versionCode, versionName, apkAsset, sha256)
    }
}
