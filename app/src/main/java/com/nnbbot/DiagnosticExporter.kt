package com.nbbot

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object DiagnosticExporter {
    @Synchronized fun export(context: Context): File? {
        return try {
            val root = File(context.filesDir, "diagnostics")
            val session = DiagnosticStore.currentDirectory()
                ?: root.listFiles()?.filter { it.isDirectory }?.maxByOrNull { it.lastModified() }
                ?: return null
            createAnalysisOverview(session)
            val sourceFiles = session.walkTopDown().filter { it.isFile && it.name !in setOf("manifest.json", "report.json") }.toList()
            val manifest = JSONArray()
            sourceFiles.forEach { file ->
                manifest.put(JSONObject().put("path", file.relativeTo(session).path)
                    .put("bytes", file.length()).put("sha256", sha256(file)))
            }
            val eventsFile = File(session, "events.jsonl")
            var eventCount = 0
            var summary: JSONObject? = null
            var bestSummaryScore = Long.MIN_VALUE
            val eventTypes = JSONObject()
            if (eventsFile.exists()) {
                eventsFile.forEachLine { line ->
                    try {
                        val event = JSONObject(line)
                        eventCount++
                        val type = event.optString("event_type", "unknown")
                        eventTypes.put(type, eventTypes.optInt(type, 0) + 1)
                        if (type == "capture_session_summary") {
                            val candidate = event.optJSONObject("data")
                            if (candidate != null) {
                                val score = candidate.optLong("frames_saved", 0L) * 1_000_000L +
                                    candidate.optLong("active_duration_ms", 0L)
                                if (score > bestSummaryScore) {
                                    bestSummaryScore = score
                                    summary = candidate
                                }
                            }
                        }
                    } catch (_: Throwable) {
                        eventTypes.put("malformed_event_lines", eventTypes.optInt("malformed_event_lines", 0) + 1)
                    }
                }
            }
            val frameCount = session.resolve("frames/original").listFiles()
                ?.count { it.isFile && it.extension.equals("jpg", ignoreCase = true) } ?: 0
            val captureComplete = summary?.optBoolean("capture_complete", false) ?: false
            val warnings = JSONArray()
            if (frameCount == 0) warnings.put("No screen frames were saved.")
            if (summary == null) warnings.put("Capture summary is missing; the session may not have stopped cleanly.")
            if (summary != null && !captureComplete) warnings.put("Capture session is marked incomplete.")
            File(session, "manifest.json").writeText(JSONObject().put("files", manifest).toString(2))
            File(session, "report.json").writeText(JSONObject()
                .put("session_directory", session.name)
                .put("created_at_utc", DiagnosticStore.utcNow())
                .put("source_file_count", sourceFiles.size)
                .put("event_count", eventCount)
                .put("event_types", eventTypes)
                .put("frame_count_retained", frameCount)
                .put("frames_saved_total", summary?.optLong("frames_saved", frameCount.toLong()) ?: frameCount)
                .put("capture_complete", captureComplete)
                .put("capture_summary", summary ?: JSONObject())
                .put("warnings", warnings)
                .put("archive_ready", true)
                .toString(2))
            val zip = File(root, "${session.name}.zip")
            ZipOutputStream(BufferedOutputStream(FileOutputStream(zip))).use { out ->
                session.walkTopDown().filter { it.isFile }.forEach { file ->
                    out.putNextEntry(ZipEntry(file.relativeTo(session).path.replace(File.separatorChar, '/')))
                    FileInputStream(file).use { it.copyTo(out) }
                    out.closeEntry()
                }
            }
            if (zip.exists() && zip.length() > 0) {
                val downloadPath = copyToDownloads(context, zip)
                DiagnosticStore.event("diagnostic_archive_created", mapOf(
                    "archive" to zip.name, "bytes" to zip.length(), "sha256" to sha256(zip),
                    "download_path" to downloadPath
                ))
                zip
            } else null
        } catch (t: Throwable) {
            DiagnosticStore.event("diagnostic_export_failed", mapOf("error" to t.javaClass.simpleName))
            null
        }
    }


    private fun copyToDownloads(context: Context, source: File): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, source.name)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/zip")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("Android не создал файл в Download.")
            try {
                context.contentResolver.openOutputStream(uri, "w")?.use { output ->
                    FileInputStream(source).use { it.copyTo(output) }
                } ?: throw IOException("Не удалось записать ZIP в Download.")
                context.contentResolver.update(uri, ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }, null, null)
                return "Download/" + source.name
            } catch (error: Throwable) {
                context.contentResolver.delete(uri, null, null)
                throw error
            }
        }
        if (context.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            throw SecurityException("Для сохранения в Download на Android 8–9 нужно разрешение на файлы.")
        }
        @Suppress("DEPRECATION")
        val directory = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        if (!directory.exists() && !directory.mkdirs()) throw IOException("Не удалось создать папку Download.")
        val destination = File(directory, source.name)
        FileInputStream(source).use { input -> FileOutputStream(destination).use { input.copyTo(it) } }
        return "Download/" + source.name
    }

    private fun createAnalysisOverview(session: File) {
        val frames = File(session, "frames/original").listFiles()
            ?.filter { it.isFile && it.extension.equals("jpg", true) }
            ?.sortedBy { frameNumber(it.name) } ?: return
        if (frames.isEmpty()) return
        val selected = if (frames.size <= 12) frames else (0 until 12).map { index ->
            frames[(index.toLong() * (frames.size - 1) / 11).toInt()]
        }
        val first = BitmapFactory.decodeFile(selected.first().absolutePath) ?: return
        val tileWidth = 240
        val tileHeight = (tileWidth.toDouble() * first.height / first.width).toInt().coerceAtLeast(1)
        first.recycle()
        val labelHeight = 34
        val rows = (selected.size + 1) / 2
        val overview = Bitmap.createBitmap(tileWidth * 2, rows * (tileHeight + labelHeight), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(overview)
        canvas.drawColor(Color.BLACK)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 20f }
        selected.forEachIndexed { index, file ->
            val bitmap = BitmapFactory.decodeFile(file.absolutePath) ?: return@forEachIndexed
            val scaled = Bitmap.createScaledBitmap(bitmap, tileWidth, tileHeight, true)
            val x = (index % 2) * tileWidth
            val y = (index / 2) * (tileHeight + labelHeight)
            canvas.drawBitmap(scaled, x.toFloat(), y.toFloat(), null)
            canvas.drawText(file.name, x + 6f, y + tileHeight + 24f, paint)
            if (scaled !== bitmap) scaled.recycle()
            bitmap.recycle()
        }
        FileOutputStream(File(session, "analysis_overview.jpg")).use {
            overview.compress(Bitmap.CompressFormat.JPEG, 78, it)
        }
        overview.recycle()
    }

    private fun frameNumber(name: String): Long =
        Regex("frame_(\\d+)_").find(name)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: Long.MAX_VALUE

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(8192)
            while (true) { val n = input.read(buffer); if (n <= 0) break; digest.update(buffer, 0, n) }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
