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
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class UploadProgress(val completed: Int, val total: Int, val stage: String)

data class UploadResult(
    val success: Boolean,
    val message: String,
    val uploadedFiles: Int,
    val totalFiles: Int,
    val httpCode: Int? = null,
    val failedPath: String? = null
)

private class GitHubApiException(val code: Int, message: String) : Exception(message)

/**
 * Publishes a whole diagnostic session as one folder in a single Git commit.
 * Uploaded blob SHAs are cached locally, so retrying resumes without re-uploading
 * files whose content was already accepted by GitHub.
 */
object GitHubUploader {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(90, TimeUnit.SECONDS)
        .callTimeout(120, TimeUnit.SECONDS)
        .build()

    private const val MAX_SESSION_FILES = 600
    private const val MAX_BLOB_BYTES = 50L * 1024L * 1024L

    fun testConnection(context: Context): String {
        val repo = UploadConfigStore.repository(context)
        val token = UploadConfigStore.token(context) ?: return "Токен не настроен или не расшифрован."
        return try {
            val json = getJson("https://api.github.com/repos/$repo", token)
            if (json.optBoolean("private")) "Подключение подтверждено: репозиторий приватный."
            else "Выгрузка заблокирована: репозиторий должен быть приватным."
        } catch (t: Throwable) {
            errorMessage(t)
        }
    }

    /**
     * Publishes a metadata-only game-folder inventory as one JSON file.
     * File contents are never included.
     */
    fun uploadInventory(context: Context, inventory: JSONObject): UploadResult {
        return try {
            val repo = UploadConfigStore.repository(context)
            val token = UploadConfigStore.token(context)
                ?: return UploadResult(false, "Токен GitHub не настроен.", 0, 1)
            val base = "https://api.github.com/repos/$repo"
            val repository = getJson(base, token)
            if (!repository.optBoolean("private")) return UploadResult(false, "Репозиторий должен быть приватным.", 0, 1)
            val branch = repository.optString("default_branch").ifBlank { "main" }
            val refUrl = "$base/git/ref/heads/${encodePathSegment(branch)}"
            val parentSha = getJson(refUrl, token).optJSONObject("object")?.optString("sha").orEmpty()
            if (parentSha.isBlank()) throw IllegalStateException("GitHub не вернул текущую версию ветки.")
            val baseTreeSha = getJson("$base/git/commits/$parentSha", token)
                .optJSONObject("tree")?.optString("sha").orEmpty()
            if (baseTreeSha.isBlank()) throw IllegalStateException("GitHub не вернул дерево репозитория.")

            val bytes = inventory.toString(2).toByteArray(Charsets.UTF_8)
            if (bytes.size > 20 * 1024 * 1024) throw IllegalStateException("Справочник превышает 20 МБ.")
            val blob = postJson("$base/git/blobs", token, JSONObject()
                .put("content", Base64.encodeToString(bytes, Base64.NO_WRAP))
                .put("encoding", "base64"))
            val blobSha = blob.optString("sha")
            if (blobSha.isBlank()) throw IllegalStateException("GitHub не вернул SHA справочника.")

            val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US)
                .format(java.util.Date())
            val filePath = "game-folder-inventories/inventory-$stamp/file-inventory.json"
            val tree = postJson("$base/git/trees", token, JSONObject()
                .put("base_tree", baseTreeSha)
                .put("tree", JSONArray().put(JSONObject()
                    .put("path", filePath).put("mode", "100644").put("type", "blob").put("sha", blobSha))))
            val treeSha = tree.optString("sha")
            if (treeSha.isBlank()) throw IllegalStateException("GitHub не создал дерево справочника.")
            val commit = postJson("$base/git/commits", token, JSONObject()
                .put("message", "Upload game folder inventory $stamp")
                .put("tree", treeSha).put("parents", JSONArray().put(parentSha)))
            val commitSha = commit.optString("sha")
            if (commitSha.isBlank()) throw IllegalStateException("GitHub не создал коммит справочника.")
            val updated = patchJson("$base/git/refs/heads/${encodePathSegment(branch)}", token,
                JSONObject().put("sha", commitSha).put("force", false))
            if (updated == null) throw IllegalStateException("GitHub не подтвердил публикацию справочника.")
            val publishedSha = getJson(refUrl, token).optJSONObject("object")?.optString("sha").orEmpty()
            if (publishedSha != commitSha) throw IllegalStateException("Проверка публикации справочника не пройдена.")
            UploadResult(true, "Справочник опубликован: $filePath", 1, 1)
        } catch (t: Throwable) {
            UploadResult(false, errorMessage(t), 0, 1, (t as? GitHubApiException)?.code)
        }
    }

    fun upload(
        context: Context,
        sessionDirectory: File,
        onProgress: (UploadProgress) -> Unit = {}
    ): UploadResult {
        var completed = 0
        var total = 0
        var activePath: String? = null
        return try {
            val repo = UploadConfigStore.repository(context)
            val token = UploadConfigStore.token(context)
                ?: return UploadResult(false, "Токен GitHub не настроен.", 0, 0)
            val diagnosticsRoot = File(context.filesDir, "diagnostics").canonicalFile
            val session = sessionDirectory.canonicalFile
            if (!session.isDirectory ||
                !session.path.startsWith(diagnosticsRoot.path + File.separator) ||
                !session.name.matches(Regex("session-[A-Za-z0-9._-]+"))
            ) return UploadResult(false, "Папка диагностической сессии недействительна.", 0, 0)

            val files = session.walkTopDown()
                .filter { it.isFile }
                .sortedBy { it.relativeTo(session).path }
                .toList()
            total = files.size
            if (files.isEmpty() || total > MAX_SESSION_FILES) {
                return UploadResult(false, "Недопустимое количество файлов: $total.", 0, total)
            }
            if (files.none { it.name == "report.json" } ||
                files.none { it.name == "manifest.json" } ||
                files.none { it.name == "events.jsonl" }
            ) return UploadResult(false, "В сессии отсутствуют обязательные файлы отчёта.", 0, total)

            onProgress(UploadProgress(0, total, "Подготовка"))
            val base = "https://api.github.com/repos/$repo"
            val repository = getJson(base, token)
            if (!repository.optBoolean("private")) {
                return UploadResult(false, "Репозиторий должен быть приватным.", 0, total)
            }
            val branch = repository.optString("default_branch").ifBlank { "main" }
            val refUrl = "$base/git/ref/heads/${encodePathSegment(branch)}"
            val ref = getJson(refUrl, token)
            val parentSha = ref.optJSONObject("object")?.optString("sha").orEmpty()
            if (parentSha.isBlank()) throw IllegalStateException("GitHub не вернул текущую версию ветки.")
            val parentCommit = getJson("$base/git/commits/$parentSha", token)
            val baseTreeSha = parentCommit.optJSONObject("tree")?.optString("sha").orEmpty()
            if (baseTreeSha.isBlank()) throw IllegalStateException("GitHub не вернул дерево репозитория.")

            // Git blobs are content-addressed. Keep accepted SHAs locally and reuse them on retry.
            val cachePrefs = context.getSharedPreferences("upload_cache", Context.MODE_PRIVATE)
            val cacheKey = "blob_shas_${session.name}"
            val cache = try { JSONObject(cachePrefs.getString(cacheKey, "{}") ?: "{}") } catch (_: Throwable) { JSONObject() }
            val treeEntries = JSONArray()
            val expectedPaths = HashSet<String>()

            files.forEachIndexed { index, file ->
                activePath = file.relativeTo(session).path.replace(File.separatorChar, '/')
                if (file.length() > MAX_BLOB_BYTES) {
                    throw IllegalStateException("Файл превышает лимит GitHub: $activePath")
                }
                val bytes = file.readBytes()
                val contentHash = MessageDigest.getInstance("SHA-256")
                    .digest(bytes).joinToString("") { "%02x".format(it) }
                val cacheId = "$activePath|$contentHash"
                var blobSha = cache.optString(cacheId)
                if (blobSha.isBlank()) {
                    val payload = JSONObject()
                        .put("content", Base64.encodeToString(bytes, Base64.NO_WRAP))
                        .put("encoding", "base64")
                    val blob = postJson("$base/git/blobs", token, payload)
                    blobSha = blob.optString("sha")
                    if (blobSha.isBlank()) throw IllegalStateException("GitHub не вернул SHA для файла $activePath")
                    cache.put(cacheId, blobSha)
                    cachePrefs.edit().putString(cacheKey, cache.toString()).apply()
                }
                val repositoryPath = "sessions/${session.name}/$activePath"
                expectedPaths.add(repositoryPath)
                treeEntries.put(JSONObject()
                    .put("path", repositoryPath)
                    .put("mode", "100644")
                    .put("type", "blob")
                    .put("sha", blobSha))
                completed = index + 1
                onProgress(UploadProgress(completed, total, "Файлы $completed/$total"))
            }

            onProgress(UploadProgress(total, total, "Сборка папки"))
            val newTree = postJson("$base/git/trees", token,
                JSONObject().put("base_tree", baseTreeSha).put("tree", treeEntries))
            val newTreeSha = newTree.optString("sha")
            if (newTreeSha.isBlank()) throw IllegalStateException("GitHub не создал дерево папки сессии.")

            val commit = postJson("$base/git/commits", token,
                JSONObject()
                    .put("message", "Upload NNBBot diagnostic session ${session.name}")
                    .put("tree", newTreeSha)
                    .put("parents", JSONArray().put(parentSha)))
            val newCommitSha = commit.optString("sha")
            if (newCommitSha.isBlank()) throw IllegalStateException("GitHub не создал коммит сессии.")

            onProgress(UploadProgress(total, total, "Публикация папки"))
            val updated = patchJson("$base/git/refs/heads/${encodePathSegment(branch)}", token,
                JSONObject().put("sha", newCommitSha).put("force", false))
            if (updated == null) throw IllegalStateException("GitHub не подтвердил публикацию ветки.")

            // Read back the branch and its tree. Green is allowed only after the complete folder is visible.
            val publishedRef = getJson(refUrl, token)
            val publishedSha = publishedRef.optJSONObject("object")?.optString("sha").orEmpty()
            if (publishedSha != newCommitSha) {
                throw IllegalStateException("Коммит создан, но проверка ветки не подтвердила публикацию.")
            }
            val publishedTree = getJson("$base/git/trees/$newTreeSha?recursive=1", token)
            val entries = publishedTree.optJSONArray("tree") ?: JSONArray()
            val actualPaths = HashSet<String>()
            for (i in 0 until entries.length()) {
                val path = entries.optJSONObject(i)?.optString("path").orEmpty()
                if (path.startsWith("sessions/${session.name}/")) actualPaths.add(path)
            }
            if (actualPaths.size != total || !actualPaths.containsAll(expectedPaths)) {
                throw IllegalStateException("Проверка папки не пройдена: опубликовано ${actualPaths.size} из $total файлов.")
            }

            onProgress(UploadProgress(total, total, "Готово"))
            cachePrefs.edit().remove(cacheKey).apply()
            UploadResult(true, "Отправлено: $total файлов в папку sessions/${session.name}/.", total, total)
        } catch (t: Throwable) {
            val code = (t as? GitHubApiException)?.code
            val message = errorMessage(t)
            val contextualMessage = if (!activePath.isNullOrBlank() && completed < total) {
                "$message Файл: ${activePath.take(80)}"
            } else message
            UploadResult(false, contextualMessage, completed, total, code, activePath)
        }
    }

    private fun errorMessage(error: Throwable): String {
        val api = error as? GitHubApiException
        if (api != null) {
            val detail = api.message.orEmpty().take(180)
            return when (api.code) {
                401 -> "GitHub HTTP 401: токен недействителен или истёк."
                403 -> "GitHub HTTP 403: нет прав Contents: write или исчерпан лимит API."
                404 -> "GitHub HTTP 404: репозиторий или ветка не найдены."
                409, 422 -> "GitHub HTTP ${api.code}: конфликт версии ветки. Повтори отправку."
                else -> "GitHub HTTP ${api.code}: $detail"
            }
        }
        return when (error) {
            is java.net.SocketTimeoutException -> "Тайм-аут соединения. Можно безопасно повторить отправку."
            is java.net.UnknownHostException -> "Нет соединения с GitHub. Проверь интернет."
            else -> error.message?.take(180) ?: "Ошибка отправки: ${error.javaClass.simpleName}"
        }
    }

    private fun getJson(url: String, token: String): JSONObject =
        executeJson(apiRequest(url, token).get().build())

    private fun postJson(url: String, token: String, payload: JSONObject): JSONObject =
        executeJson(apiRequest(url, token)
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build())

    private fun patchJson(url: String, token: String, payload: JSONObject): JSONObject? =
        executeJson(apiRequest(url, token)
            .patch(payload.toString().toRequestBody("application/json".toMediaType()))
            .build())

    private fun executeJson(request: Request): JSONObject =
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val detail = try { JSONObject(body).optString("message") } catch (_: Throwable) { body }
                throw GitHubApiException(response.code, detail.ifBlank { response.message })
            }
            if (body.isBlank()) JSONObject() else JSONObject(body)
        }

    private fun encodePathSegment(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private fun apiRequest(url: String, token: String) = Request.Builder().url(url)
        .header("Authorization", "Bearer $token")
        .header("Accept", "application/vnd.github+json")
        .header("X-GitHub-Api-Version", "2022-11-28")
}
