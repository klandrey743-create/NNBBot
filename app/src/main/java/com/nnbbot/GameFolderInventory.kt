package com.nbbot

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Builds a metadata-only inventory of a user-selected SAF tree.
 * File contents are never opened or read.
 */
object GameFolderInventory {
    private const val MAX_ENTRIES = 30000
    private const val MAX_DEPTH = 64

    fun scan(context: Context, treeUri: Uri): JSONObject {
        require(DocumentsContract.isTreeUri(treeUri)) { "Выбранный URI не является папкой Android." }
        val resolver = context.contentResolver
        val rootId = DocumentsContract.getTreeDocumentId(treeUri)
        val entries = JSONArray()
        val visited = HashSet<String>()
        var files = 0
        var directories = 0
        var totalBytes = 0L
        var truncated = false

        fun walk(documentId: String, relativePath: String, depth: Int) {
            if (depth > MAX_DEPTH || entries.length() >= MAX_ENTRIES) {
                truncated = true
                return
            }
            if (!visited.add(documentId)) return
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, documentId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED
            )
            resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                val modifiedIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                while (cursor.moveToNext()) {
                    if (entries.length() >= MAX_ENTRIES) {
                        truncated = true
                        break
                    }
                    val id = cursor.getString(idIndex) ?: continue
                    val name = cursor.getString(nameIndex) ?: "(без имени)"
                    val mime = cursor.getString(mimeIndex) ?: "application/octet-stream"
                    val path = if (relativePath.isEmpty()) name else "$relativePath/$name"
                    val isDirectory = mime == DocumentsContract.Document.MIME_TYPE_DIR
                    val size = if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) cursor.getLong(sizeIndex).coerceAtLeast(0L) else null
                    val modified = if (modifiedIndex >= 0 && !cursor.isNull(modifiedIndex)) cursor.getLong(modifiedIndex) else 0L
                    val extension = name.substringAfterLast('.', "").lowercase(Locale.ROOT).takeIf { it.isNotBlank() && it != name.lowercase(Locale.ROOT) }
                    val item = JSONObject()
                        .put("path", path)
                        .put("name", name)
                        .put("type", if (isDirectory) "directory" else "file")
                        .put("mimeType", mime)
                        .put("extension", extension ?: JSONObject.NULL)
                        .put("sizeBytes", size ?: JSONObject.NULL)
                        .put("lastModifiedEpochMs", if (modified > 0) modified else JSONObject.NULL)
                    entries.put(item)
                    if (isDirectory) {
                        directories++
                        walk(id, path, depth + 1)
                    } else {
                        files++
                        if (size != null) totalBytes += size
                    }
                }
            } ?: throw IllegalStateException("Android не предоставил список содержимого папки: $relativePath")
        }

        walk(rootId, "", 0)
        val generatedAt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date())
        return JSONObject()
            .put("schemaVersion", 1)
            .put("kind", "game_folder_file_inventory")
            .put("generatedAtUtc", generatedAt)
            .put("rootDisplayName", rootId.substringAfterLast(':').substringAfterLast('/'))
            .put("fileCount", files)
            .put("directoryCount", directories)
            .put("totalKnownFileSizeBytes", totalBytes)
            .put("entryCount", entries.length())
            .put("truncated", truncated)
            .put("contentsUploaded", false)
            .put("entries", entries)
    }
}
