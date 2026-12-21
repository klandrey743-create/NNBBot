package com.nbbot

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest

object DiagnosticExporter {
    internal fun mapStateReportFields(session: File): Map<String, Any> {
        val image = File(session, "frames/bot_map/map_state.png")
        val exists = image.isFile
        return mapOf(
            "bot_map_state_image_present" to exists,
            "bot_map_state_image" to if (exists) "frames/bot_map/map_state.png" else "",
            "map_registration_status" to "SINGLE_FRAME_ONLY_PAN_ZOOM_NOT_REGISTERED",
            "map_registration_note" to "map_state.png is the latest confirmed single-frame geometry candidate. Invalid or unconfirmed frames do not replace it. Frames are not accumulated or registered across pan/zoom changes. Candidate geometry is not confirmed walkable floor; V cells use an unverified brightness heuristic."
        )
    }

    @Synchronized fun export(context: Context, sessionOverride: File? = null): File? {
        return try {
            val root = File(context.filesDir, "diagnostics")
            val frozenSession = DiagnosticStore.freezeForExport()
            val session = if (sessionOverride != null) {
                val canonicalRoot = root.canonicalFile
                val canonicalSession = sessionOverride.canonicalFile
                if (!canonicalSession.isDirectory ||
                    canonicalSession.parentFile != canonicalRoot ||
                    !canonicalSession.name.matches(Regex("session-[A-Za-z0-9._-]+"))
                ) return null
                canonicalSession
            } else {
                frozenSession ?: root.listFiles()?.filter { it.isDirectory }?.maxByOrNull { it.lastModified() }
                    ?: return null
            }
            removeTemporaryArtifacts(session)
            createAnalysisOverview(session)
            createAdditionalOverviews(session)
            val registrationAudit = createRegistrationAudit(session)
            val eventsFile = File(session, "events.jsonl")
            if (!eventsFile.exists()) eventsFile.createNewFile()
            val sourceFiles = session.walkTopDown().filter { it.isFile && it.name !in setOf("manifest.json", "report.json") }.toList()
            val manifest = JSONArray()
            sourceFiles.forEach { file ->
                manifest.put(JSONObject().put("path", file.relativeTo(session).path)
                    .put("bytes", file.length()).put("sha256", sha256(file)))
            }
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
            val mapStateFields = mapStateReportFields(session)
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
                .put("frame_artifact_alignment", "per-frame files share a filename stem; map_state.png is a session-level latest-confirmed-frame snapshot")
                .put("bot_map_state_image_present", mapStateFields["bot_map_state_image_present"])
                .put("bot_map_state_image", mapStateFields["bot_map_state_image"])
                .put("map_registration_status", mapStateFields["map_registration_status"])
                .put("map_registration_note", mapStateFields["map_registration_note"])
                .put("pairwise_registration_audit", registrationAudit)
                .put("pairwise_registration_audit_file", "registration_audit.json")
                .put("visible_mask_semantics", "BRIGHTNESS_HEURISTIC_UNVERIFIED")
                .put("minimap_roi_reference", JSONObject()
                    .put("screen_width_px", 1220).put("screen_height_px", 2712)
                    .put("left_px", 0).put("top_px", 1930).put("width_px", 315).put("height_px", 330))
                .put("frames_saved_total", summary?.optLong("frames_saved", frameCount.toLong()) ?: frameCount)
                .put("capture_complete", captureComplete)
                .put("capture_summary", summary ?: JSONObject())
                .put("warnings", warnings)
                .put("session_ready", true)
                .toString(2))
            session
        } catch (t: Throwable) {
            DiagnosticStore.event("diagnostic_export_failed", mapOf("error" to t.javaClass.simpleName))
            null
        }
    }


    /**
     * Builds a session-level audit from the per-frame JSON records. These pairwise
     * transforms are not a global map registration and must never enable map fusion.
     */
    internal fun createRegistrationAudit(session: File): JSONObject {
        val detailsDirectory = File(session, "frames/bot_map")
        val frameRecords = detailsDirectory.listFiles()
            ?.filter { it.isFile && it.extension.equals("json", ignoreCase = true) }
            ?.sortedBy { frameNumber(it.name) }
            ?.mapNotNull { file ->
                try {
                    val details = JSONObject(file.readText())
                    val registration = details.optJSONObject("pairwise_registration") ?: return@mapNotNull null
                    val record = linkedMapOf<String, Any?>("source_frame" to details.optString("source_frame", file.name))
                    val fields = listOf(
                        "status", "reason", "accepted_for_diagnostics", "source_frame", "target_frame",
                        "transform_2x3", "pairwise_correspondences_sample", "pairwise_correspondences_sample_columns",
                        "inlier_count", "inlier_ratio", "median_reprojection_error_px", "scale",
                        "display_mode_evidence_available", "same_display_mode_basis",
                        "rotation_degrees", "translation_x_px", "translation_y_px",
                        "inlier_grid_cell_count", "inlier_grid_column_count", "inlier_grid_row_count",
                        "anchor_chain_audit"
                    )
                    fields.forEach { key ->
                        if (registration.has(key) && !registration.isNull(key)) {
                            record[key] = when (key) {
                                "transform_2x3" -> {
                                    val matrix = registration.optJSONArray(key)
                                    if (matrix == null) registration.get(key) else {
                                        (0 until matrix.length()).map { rowIndex ->
                                            val row = matrix.optJSONArray(rowIndex)
                                            if (row == null) emptyList<Double>() else {
                                                (0 until row.length()).map { columnIndex ->
                                                    row.optDouble(columnIndex, Double.NaN)
                                                }
                                            }
                                        }
                                    }
                                }
                                "anchor_chain_audit" -> registration.optJSONObject(key)?.let { jsonObjectToMap(it) }
                                else -> registration.get(key)
                            }
                        }
                    }
                    details.optJSONObject("geometry_overlap_audit")?.let { geometryAudit ->
                        record["geometry_overlap_audit"] = jsonObjectToMap(geometryAudit)
                    }
                    record
                } catch (_: Throwable) {
                    null
                }
            } ?: emptyList()

        val summary = MinimapRegistrationSessionAudit.summarize(frameRecords)
        val frameArray = JSONArray()
        frameRecords.forEach { record ->
            val json = JSONObject()
            record.forEach { (key, value) -> json.put(key, toJsonValue(value)) }
            frameArray.put(json)
        }
        val output = JSONObject()
            .put("summary", JSONObject(summary))
            .put("frames", frameArray)
            .put("world_map_merge_allowed", false)
            .put("world_map_ready", false)
        File(session, "registration_audit.json").writeText(output.toString(2))
        return output
    }

    private fun removeTemporaryArtifacts(session: File) {
        session.walkTopDown()
            .filter { it.isFile && (it.extension.equals("tmp", true) || it.extension.equals("part", true)) }
            .forEach { it.delete() }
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
        val tileHeight = try {
            (tileWidth.toDouble() * first.height / first.width).toInt().coerceAtLeast(1)
        } finally {
            first.recycle()
        }
        val labelHeight = 34
        val rows = (selected.size + 1) / 2
        val overview = Bitmap.createBitmap(tileWidth * 2, rows * (tileHeight + labelHeight), Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(overview)
            canvas.drawColor(Color.BLACK)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 20f }
            selected.forEachIndexed { index, file ->
                val x = (index % 2) * tileWidth
                val y = (index / 2) * (tileHeight + labelHeight)
                drawScaledTile(canvas, file, x, y, tileWidth, tileHeight)
                canvas.drawText(file.name, x + 6f, y + tileHeight + 24f, paint)
            }
            FileOutputStream(File(session, "analysis_overview.jpg")).use {
                overview.compress(Bitmap.CompressFormat.JPEG, 78, it)
            }
        } finally {
            overview.recycle()
        }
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
        val tileHeight = try {
            (tileWidth.toDouble() * first.height / first.width).toInt().coerceAtLeast(1)
        } finally {
            first.recycle()
        }
        val labelHeight = 30
        val rows = (samples.size + 1) / 2
        val overview = Bitmap.createBitmap(tileWidth * 2, rows * (tileHeight + labelHeight), Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(overview)
            canvas.drawColor(Color.BLACK)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 17f }
            samples.forEachIndexed { index, file ->
                val x = (index % 2) * tileWidth
                val y = (index / 2) * (tileHeight + labelHeight)
                drawScaledTile(canvas, file, x, y, tileWidth, tileHeight)
                canvas.drawText(file.name, x + 5f, y + tileHeight + 21f, paint)
            }
            FileOutputStream(File(session, outputName)).use {
                overview.compress(Bitmap.CompressFormat.JPEG, 86, it)
            }
        } finally {
            overview.recycle()
        }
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
        val screenHeight = try {
            (screenWidth.toDouble() * firstScreen.height / firstScreen.width).toInt().coerceAtLeast(1)
        } finally {
            firstScreen.recycle()
        }
        val mapWidth = 315
        val mapHeight = try {
            (mapWidth.toDouble() * firstCrop.height / firstCrop.width).toInt().coerceAtLeast(1)
        } finally {
            firstCrop.recycle()
        }

        val headerHeight = 28
        val contentHeight = maxOf(screenHeight, mapHeight)
        val rowHeight = headerHeight + contentHeight
        val triptychWidth = screenWidth + mapWidth * 2
        val columns = 2
        val rows = (samples.size + columns - 1) / columns
        val overview = Bitmap.createBitmap(triptychWidth * columns, rows * rowHeight, Bitmap.Config.ARGB_8888)
        try {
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

                drawScaledTile(canvas, sample.first, baseX, baseY + headerHeight, screenWidth, screenHeight, drawPaint)
                val mapY = baseY + headerHeight + (contentHeight - mapHeight) / 2
                drawScaledTile(canvas, sample.second, baseX + screenWidth, mapY, mapWidth, mapHeight, drawPaint)
                drawScaledTile(canvas, sample.third, baseX + screenWidth + mapWidth, mapY, mapWidth, mapHeight, drawPaint)
            }
            FileOutputStream(File(session, "comparison_overview.jpg")).use {
                overview.compress(Bitmap.CompressFormat.JPEG, 82, it)
            }
        } finally {
            overview.recycle()
        }
    }

    private fun drawScaledTile(
        canvas: Canvas,
        file: File,
        x: Int,
        y: Int,
        width: Int,
        height: Int,
        paint: Paint? = null
    ) {
        val source = BitmapFactory.decodeFile(file.absolutePath) ?: return
        try {
            val scaled = Bitmap.createScaledBitmap(source, width, height, true)
            try {
                canvas.drawBitmap(scaled, x.toFloat(), y.toFloat(), paint)
            } finally {
                if (scaled !== source) scaled.recycle()
            }
        } finally {
            source.recycle()
        }
    }

    /**
     * Keep the in-memory JSON tree typed exactly like its serialized representation.
     * JSONObject.put stores raw Map/Collection values, so wrap them before insertion.
     */
    private fun toJsonValue(value: Any?): Any? = when (value) {
        is JSONObject, is JSONArray -> value
        is Map<*, *> -> JSONObject(value)
        is Collection<*> -> JSONArray(value)
        else -> value
    }

    private fun jsonObjectToMap(value: JSONObject): Map<String, Any?> {
        val result = linkedMapOf<String, Any?>()
        val keys = value.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val item = value.get(key)
            result[key] = when (item) {
                is JSONObject -> jsonObjectToMap(item)
                is JSONArray -> (0 until item.length()).map { index ->
                    when (val nested = item.get(index)) {
                        is JSONObject -> jsonObjectToMap(nested)
                        is JSONArray -> (0 until nested.length()).map { nested.opt(it) }
                        else -> nested
                    }
                }
                else -> item
            }
        }
        return result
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
