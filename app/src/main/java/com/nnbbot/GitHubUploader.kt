package com.nbbot

import android.content.Context
import android.util.Base64
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

object GitHubUploader {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS).readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(90, TimeUnit.SECONDS).build()

    fun testConnection(context: Context): String {
        val repo = UploadConfigStore.repository(context)
        val token = UploadConfigStore.token(context) ?: return "Токен не настроен или не расшифрован."
        return try {
            val request = apiRequest("https://api.github.com/repos/$repo", token).get().build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return "GitHub HTTP ${response.code}: проверь owner/repo и Contents: write."
                val json = JSONObject(response.body?.string().orEmpty())
                if (json.optBoolean("private")) "Подключение подтверждено: репозиторий приватный."
                else "Выгрузка заблокирована: репозиторий должен быть приватным."
            }
        } catch (t: Throwable) { "Ошибка подключения: ${t.javaClass.simpleName}" }
    }

    fun upload(context: Context, archive: File): Boolean {
        val repo = UploadConfigStore.repository(context)
        val token = UploadConfigStore.token(context) ?: return false
        val base = "https://api.github.com/repos/$repo"
        val repoRequest = apiRequest(base, token).get().build()
        val privateRepo = client.newCall(repoRequest).execute().use { response ->
            if (!response.isSuccessful) return false
            JSONObject(response.body?.string().orEmpty()).optBoolean("private")
        }
        if (!privateRepo) return false

        val tag = "diag-" + archive.nameWithoutExtension.replace(Regex("[^A-Za-z0-9._-]"), "-")
        val existingRequest = apiRequest("$base/releases/tags/$tag", token).get().build()
        val existing = client.newCall(existingRequest).execute().use { response ->
            if (response.code == 404) null
            else if (response.isSuccessful) JSONObject(response.body?.string().orEmpty())
            else return false
        }
        val release = existing ?: run {
            val payload = JSONObject().put("tag_name", tag)
                .put("name", "NNBBot diagnostics $tag")
                .put("body", "Private diagnostic archive from NNBBot.")
                .put("draft", false).put("prerelease", true)
            val create = apiRequest("$base/releases", token)
                .post(payload.toString().toRequestBody("application/json".toMediaType())).build()
            client.newCall(create).execute().use { response ->
                if (!response.isSuccessful) return false
                JSONObject(response.body?.string().orEmpty())
            }
        }

        val assets = release.optJSONArray("assets")
        val existingArchive = (0 until (assets?.length() ?: 0)).mapNotNull { assets?.optJSONObject(it) }
            .firstOrNull { it.optString("name") == archive.name }
        var archiveUploaded = existingArchive != null &&
            existingArchive.optString("digest") == "sha256:" + sha256(archive)
        if (existingArchive != null && !archiveUploaded) {
            val assetUrl = existingArchive.optString("url")
            if (!assetUrl.startsWith("https://api.github.com/")) return false
            val deleteRequest = apiRequest(assetUrl, token).delete().build()
            val deleted = client.newCall(deleteRequest).execute().use { it.code == 204 }
            if (!deleted) return false
        }
        if (!archiveUploaded) {
            val uploadUrl = release.optString("upload_url").substringBefore("{")
            if (!uploadUrl.startsWith("https://uploads.github.com/")) return false
            val encodedName = URLEncoder.encode(archive.name, "UTF-8")
            val request = apiRequest("$uploadUrl?name=$encodedName", token)
                .header("Content-Type", "application/zip")
                .post(archive.asRequestBody("application/zip".toMediaType())).build()
            archiveUploaded = client.newCall(request).execute().use { it.isSuccessful }
        }
        if (!archiveUploaded) return false

        // Release assets are binary and cannot be read by the connected GitHub file reader.
        // Mirror the text logs and a visual frame overview into the private repository tree.
        val session = File(archive.parentFile, archive.nameWithoutExtension)
        val sessionId = archive.nameWithoutExtension
        val readableFiles = listOf(
            "report.json", "manifest.json", "events.jsonl",
            "analysis_overview.jpg", "minimap_overview.jpg",
            "bot_map_overview.jpg", "comparison_overview.jpg"
        )
        for (name in readableFiles) {
            val file = File(session, name)
            if (!file.isFile || file.length() <= 0L) {
                if (name == "report.json" || name == "events.jsonl") return false
                continue
            }
            if (!putRepositoryFile(base, "sessions/" + sessionId + "/" + name, file, token)) return false
        }
        return true
    }



    private fun sha256(file: File): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count <= 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun putRepositoryFile(base: String, path: String, file: File, token: String): Boolean {
        val encodedPath = path.split("/").joinToString("/") {
            URLEncoder.encode(it, "UTF-8").replace("+", "%20")
        }
        val url = base + "/contents/" + encodedPath
        val existingRequest = apiRequest(url, token).get().build()
        val existingSha = client.newCall(existingRequest).execute().use { response ->
            if (response.code == 404) null
            else if (response.isSuccessful) JSONObject(response.body?.string().orEmpty())
                .optString("sha").takeIf { it.isNotBlank() }
            else return false
        }
        val payload = JSONObject()
            .put("message", "Add readable NNBBot diagnostic file: " + file.name)
            .put("content", Base64.encodeToString(file.readBytes(), Base64.NO_WRAP))
        if (existingSha != null) payload.put("sha", existingSha)
        val request = apiRequest(url, token)
            .put(payload.toString().toRequestBody("application/json".toMediaType())).build()
        return client.newCall(request).execute().use { it.isSuccessful }
    }

    private fun apiRequest(url: String, token: String) = Request.Builder().url(url)
        .header("Authorization", "Bearer $token")
        .header("Accept", "application/vnd.github+json")
        .header("X-GitHub-Api-Version", "2022-11-28")
}
