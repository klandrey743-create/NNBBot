package com.nbbbot

import android.content.Context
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
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                if (asset.optString("name") == archive.name) return asset.optLong("size") == archive.length()
            }
        }
        val uploadUrl = release.optString("upload_url").substringBefore("{")
        if (!uploadUrl.startsWith("https://uploads.github.com/")) return false
        val encodedName = URLEncoder.encode(archive.name, "UTF-8")
        val request = apiRequest("$uploadUrl?name=$encodedName", token)
            .header("Content-Type", "application/zip")
            .post(archive.asRequestBody("application/zip".toMediaType())).build()
        return client.newCall(request).execute().use { it.isSuccessful }
    }

    private fun apiRequest(url: String, token: String) = Request.Builder().url(url)
        .header("Authorization", "Bearer $token")
        .header("Accept", "application/vnd.github+json")
        .header("X-GitHub-Api-Version", "2022-11-28")
}
