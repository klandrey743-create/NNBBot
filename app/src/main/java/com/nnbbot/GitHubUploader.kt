package com.nbbot

import android.content.Context
import android.util.Base64
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Publishes a complete diagnostic session as an ordinary directory in a private GitHub repository.
 * Git Data API blobs + one tree + one commit avoid creating one commit per individual file.
 */
object GitHubUploader {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(90, TimeUnit.SECONDS)
        .build()

    private const val MAX_SESSION_FILES = 600
    private const val MAX_BLOB_BYTES = 50L * 1024L * 1024L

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
        } catch (t: Throwable) {
            "Ошибка подключения: ${t.javaClass.simpleName}"
        }
    }

    fun upload(context: Context, sessionDirectory: File): Boolean {
        return try {
        val repo = UploadConfigStore.repository(context)
        val token = UploadConfigStore.token(context) ?: return false
        val diagnosticsRoot = File(context.filesDir, "diagnostics").canonicalFile
        val session = sessionDirectory.canonicalFile
        if (!session.isDirectory ||
            !session.path.startsWith(diagnosticsRoot.path + File.separator) ||
            !session.name.matches(Regex("session-[A-Za-z0-9._-]+"))
        ) return false

        val base = "https://api.github.com/repos/$repo"
        val repository = getJson(base, token) ?: return false
        if (!repository.optBoolean("private")) return false
        val branch = repository.optString("default_branch").ifBlank { "main" }

        val refUrl = "$base/git/ref/heads/${encodePathSegment(branch)}"
        val ref = getJson(refUrl, token) ?: return false
        val parentSha = ref.optJSONObject("object")?.optString("sha").orEmpty()
        if (parentSha.isBlank()) return false

        val parentCommit = getJson("$base/git/commits/$parentSha", token) ?: return false
        val baseTreeSha = parentCommit.optJSONObject("tree")?.optString("sha").orEmpty()
        if (baseTreeSha.isBlank()) return false

        val files = session.walkTopDown()
            .filter { it.isFile }
            .sortedBy { it.relativeTo(session).path }
            .toList()
        if (files.isEmpty() || files.size > MAX_SESSION_FILES) return false
        if (files.none { it.name == "report.json" } ||
            files.none { it.name == "manifest.json" } ||
            files.none { it.name == "events.jsonl" }
        ) return false

        val treeEntries = JSONArray()
        for (file in files) {
            if (file.length() > MAX_BLOB_BYTES) return false
            val blobPayload = JSONObject()
                .put("content", Base64.encodeToString(file.readBytes(), Base64.NO_WRAP))
                .put("encoding", "base64")
            val blob = postJson("$base/git/blobs", token, blobPayload) ?: return false
            val blobSha = blob.optString("sha")
            if (blobSha.isBlank()) return false

            val relativePath = file.relativeTo(session).path.replace(File.separatorChar, '/')
            treeEntries.put(JSONObject()
                .put("path", "sessions/${session.name}/$relativePath")
                .put("mode", "100644")
                .put("type", "blob")
                .put("sha", blobSha))
        }

        val treePayload = JSONObject()
            .put("base_tree", baseTreeSha)
            .put("tree", treeEntries)
        val newTree = postJson("$base/git/trees", token, treePayload) ?: return false
        val newTreeSha = newTree.optString("sha")
        if (newTreeSha.isBlank()) return false

        val commitPayload = JSONObject()
            .put("message", "Upload NNBBot diagnostic session ${session.name}")
            .put("tree", newTreeSha)
            .put("parents", JSONArray().put(parentSha))
        val commit = postJson("$base/git/commits", token, commitPayload) ?: return false
        val newCommitSha = commit.optString("sha")
        if (newCommitSha.isBlank()) return false

        val updatePayload = JSONObject()
            .put("sha", newCommitSha)
            .put("force", false)
        val updateUrl = "$base/git/refs/heads/${encodePathSegment(branch)}"
        patchJson(updateUrl, token, updatePayload) != null
        } catch (_: Throwable) {
            false
        }
    }

    private fun getJson(url: String, token: String): JSONObject? {
        val request = apiRequest(url, token).get().build()
        return executeJson(request)
    }

    private fun postJson(url: String, token: String, payload: JSONObject): JSONObject? {
        val request = apiRequest(url, token)
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()
        return executeJson(request)
    }

    private fun patchJson(url: String, token: String, payload: JSONObject): JSONObject? {
        val request = apiRequest(url, token)
            .patch(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()
        return executeJson(request)
    }

    private fun executeJson(request: Request): JSONObject? =
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) null
            else response.body?.string()?.takeIf { it.isNotBlank() }?.let(::JSONObject) ?: JSONObject()
        }

    private fun encodePathSegment(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private fun apiRequest(url: String, token: String) = Request.Builder().url(url)
        .header("Authorization", "Bearer $token")
        .header("Accept", "application/vnd.github+json")
        .header("X-GitHub-Api-Version", "2022-11-28")
}
