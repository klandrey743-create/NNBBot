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
            createAdditionalOverviews(session)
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
            val minimapCropCount = session.resolve("frames/minimap").listFiles()
                ?.count { it.isFile && it.extension.equals("jpg", ignoreCase = true) } ?: 0
            val botMapRenderCount = session.resolve("frames/bot_map").listFiles()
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
                .put("minimap_crop_count", minimapCropCount)
                .put("bot_map_render_count", botMapRenderCount)
                .put("frame_artifact_alignment", "same frame filename stem across frames/original, frames/minimap and frames/bot_map")
                .put("map_registration_status", "NOT_IMPLEMENTED_AUTO_ZOOM_AND_FRAME_ALIGNMENT")
                .put("map_registration_note", "bot_map images are per-frame detection overlays, not yet a globally stitched dungeon map")
                .put("minimap_roi_reference", JSONObject()
                    .put("screen_width_px", 1220).put("screen_height_px", 2712)
                    .put("left_px", 0).put("top_px", 1930).put("width_px", 315).put("height_px", 330))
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

    private fun createAdditionalOverviews(session: File) {
        createDerivedOverview(session, "minimap", "minimap_overview.jpg")
        createDerivedOverview(session, "bot_map", "bot_map_overview.jpg")
        createComparisonOverview(session)
    }

    private fun selectedFrames(session: File): List<File> =
        session.resolve("frames/original").listFiles()
            ?.filter { it.isFile && it.extension.equals("jpg", true) }
            ?.sortedBy { frameNumber(it.name) }
            ?.let { frames ->
                if (frames.size <= 12) frames else (0 until 12).map { index ->
                    frames[(index.toLong() * (frames.size - 1) / 11).toInt()]
                }
            } ?: emptyList()

    private fun createDerivedOverview(session: File, folder: String, outputName: String) {
        val samples = selectedFrames(session).mapNotNull { original ->
            File(session, "frames/$folder/${original.name}").takeIf { it.isFile }
        }
        if (samples.isEmpty()) return
        val first = BitmapFactory.decodeFile(samples.first().absolutePath) ?: return
        val tileWidth = 315
        val tileHeight = (tileWidth.toDouble() * first.height / first.width).toInt().coerceAtLeast(1)
        first.recycle()
        val labelHeight = 30
        val rows = (samples.size + 1) / 2
        val overview = Bitmap.createBitmap(tileWidth * 2, rows * (tileHeight + labelHeight), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(overview)
        canvas.drawColor(Color.BLACK)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 17f }
        samples.forEachIndexed { index, file ->
            val bitmap = BitmapFactory.decodeFile(file.absolutePath) ?: return@forEachIndexed
            val scaled = Bitmap.createScaledBitmap(bitmap, tileWidth, tileHeight, true)
            val x = (index % 2) * tileWidth
            val y = (index / 2) * (tileHeight + labelHeight)
            canvas.drawBitmap(scaled, x.toFloat(), y.toFloat(), null)
            canvas.drawText(file.name, x + 5f, y + tileHeight + 21f, paint)
            if (scaled !== bitmap) scaled.recycle()
            bitmap.recycle()
        }
        FileOutputStream(File(session, outputName)).use {
            overview.compress(Bitmap.CompressFormat.JPEG, 86, it)
        }
        overview.recycle()
    }

    private fun createComparisonOverview(session: File) {
        val samples = selectedFrames(session).mapNotNull { original ->
            val crop = File(session, "frames/minimap/${original.name}")
            val overlay = File(session, "frames/bot_map/${original.name}")
            if (crop.isFile && overlay.isFile) Triple(original, crop, overlay) else null
        }
        if (samples.isEmpty()) return
        val firstScreen = BitmapFactory.decodeFile(samples.first().first.absolutePath) ?: return
        val firstCrop = BitmapFactory.decodeFile(samples.first().second.absolutePath) ?: run {
            firstScreen.recycle()
            return
        }
        val screenWidth = 220
        val screenHeight = (screenWidth.toDouble() * firstScreen.height / firstScreen.width).toInt().coerceAtLeast(1)
        val mapWidth = 315
        val mapHeight = (mapWidth.toDouble() * firstCrop.height / firstCrop.width).toInt().coerceAtLeast(1)
        firstScreen.recycle()
        firstCrop.recycle()

        val headerHeight = 28
        val contentHeight = maxOf(screenHeight, mapHeight)
        val rowHeight = headerHeight + contentHeight
        val triptychWidth = screenWidth + mapWidth * 2
        val columns = 2
        val rows = (samples.size + columns - 1) / columns
        val overview = Bitmap.createBitmap(triptychWidth * columns, rows * rowHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(overview)
        canvas.drawColor(Color.BLACK)
        val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 16f }
        val drawPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        samples.forEachIndexed { index, sample ->
            val row = index / columns
            val col = index % columns
            val baseX = col * triptychWidth
            val baseY = row * rowHeight
            canvas.drawText("SCREEN | MINIMAP | BOT DETECTIONS - ${sample.first.name}", baseX + 6f, baseY + 20f, headerPaint)

            val screen = BitmapFactory.decodeFile(sample.first.absolutePath)
            if (screen != null) {
                val scaled = Bitmap.createScaledBitmap(screen, screenWidth, screenHeight, true)
                canvas.drawBitmap(scaled, baseX.toFloat(), (baseY + headerHeight).toFloat(), drawPaint)
                if (scaled !== screen) scaled.recycle()
                screen.recycle()
            }
            val crop = BitmapFactory.decodeFile(sample.second.absolutePath)
            if (crop != null) {
                val scaled = Bitmap.createScaledBitmap(crop, mapWidth, mapHeight, true)
                val y = baseY + headerHeight + (contentHeight - mapHeight) / 2
                canvas.drawBitmap(scaled, (baseX + screenWidth).toFloat(), y.toFloat(), drawPaint)
                if (scaled !== crop) scaled.recycle()
                crop.recycle()
            }
            val overlay = BitmapFactory.decodeFile(sample.third.absolutePath)
            if (overlay != null) {
                val scaled = Bitmap.createScaledBitmap(overlay, mapWidth, mapHeight, true)
                val y = baseY + headerHeight + (contentHeight - mapHeight) / 2
                canvas.drawBitmap(scaled, (baseX + screenWidth + mapWidth).toFloat(), y.toFloat(), drawPaint)
                if (scaled !== overlay) scaled.recycle()
                overlay.recycle()
            }
        }
        FileOutputStream(File(session, "comparison_overview.jpg")).use {
            overview.compress(Bitmap.CompressFormat.JPEG, 82, it)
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
