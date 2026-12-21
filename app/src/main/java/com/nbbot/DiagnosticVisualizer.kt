package com.nbbot

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/** Saves frame-aligned diagnostics and the latest confirmed minimap frame snapshot. */
object DiagnosticVisualizer {
    private const val MAP_CELL_SIZE = 8
    private const val MAP_HEADER_HEIGHT = 32
    private const val MAP_FOOTER_HEIGHT = 34

    internal fun resolveSessionDirectory(sourceFrame: File): File? {
        val originalDirectory = sourceFrame.parentFile ?: return null
        if (originalDirectory.name != "original") return null
        val framesDirectory = originalDirectory.parentFile ?: return null
        if (framesDirectory.name != "frames") return null
        return framesDirectory.parentFile
    }

    fun saveFrameArtifacts(
        sourceFrame: File,
        screen: Bitmap,
        analysis: Map<String, Any?>,
        mapSnapshot: Map<String, Any>
    ): Map<String, Any?> {
        return try {
            val roi = (analysis["roi"] as? List<*>)?.mapNotNull { (it as? Number)?.toInt() }
            if (roi == null || roi.size != 4) {
                return mapOf("status" to "skipped", "reason" to "roi_unavailable", "source_frame" to sourceFrame.name)
            }
            val x = roi[0].coerceIn(0, screen.width - 1)
            val y = roi[1].coerceIn(0, screen.height - 1)
            val width = roi[2].coerceAtLeast(1).coerceAtMost(screen.width - x)
            val height = roi[3].coerceAtLeast(1).coerceAtMost(screen.height - y)
            val session = resolveSessionDirectory(sourceFrame)
                ?: return mapOf("status" to "failed", "reason" to "session_directory_missing")
            val stem = sourceFrame.nameWithoutExtension
            val minimapDir = File(session, "frames/minimap").apply { mkdirs() }
            val botMapDir = File(session, "frames/bot_map").apply { mkdirs() }
            val cropFile = File(minimapDir, "$stem.jpg")
            val overlayFile = File(botMapDir, "$stem.jpg")
            val detailsFile = File(botMapDir, "$stem.json")
            val mapStateFile = File(botMapDir, "map_state.png")
            val frameMapStateFile = File(botMapDir, "${stem}_map.png")
            val snapshotFresh = mapSnapshot["snapshot_matches_source_frame"] == true

            val crop = Bitmap.createBitmap(screen, x, y, width, height)
            try {
                FileOutputStream(cropFile).use {
                    if (!crop.compress(Bitmap.CompressFormat.JPEG, 92, it)) {
                        throw IllegalStateException("minimap_crop_compress_failed")
                    }
                }
                val overlay = crop.copy(Bitmap.Config.ARGB_8888, true)
                    ?: throw IllegalStateException("bot_map_bitmap_copy_failed")
                try {
                    drawDetections(overlay, analysis)
                    FileOutputStream(overlayFile).use {
                        if (!overlay.compress(Bitmap.CompressFormat.JPEG, 92, it)) {
                            throw IllegalStateException("bot_map_compress_failed")
                        }
                    }
                } finally {
                    overlay.recycle()
                }
            } finally {
                crop.recycle()
            }

            if (snapshotFresh) {
                val mapBitmap = renderMapSnapshot(mapSnapshot)
                    ?: throw IllegalStateException("bot_map_state_unavailable")
                try {
                    FileOutputStream(mapStateFile).use {
                        if (!mapBitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) {
                            throw IllegalStateException("bot_map_state_compress_failed")
                        }
                    }
                    FileOutputStream(frameMapStateFile).use {
                        if (!mapBitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) {
                            throw IllegalStateException("bot_map_frame_state_compress_failed")
                        }
                    }
                } finally {
                    mapBitmap.recycle()
                }
            }

            val geometry = analysis["geometry"] as? Map<*, *> ?: emptyMap<String, Any>()
            val details = JSONObject()
                .put("schema_version", 7)
                .put("source_frame", "frames/original/${sourceFrame.name}")
                .put("minimap_crop", "frames/minimap/${cropFile.name}")
                .put("bot_map_visualization", "frames/bot_map/${overlayFile.name}")
                .put("bot_map_state_image", "frames/bot_map/${mapStateFile.name}")
                .put("bot_map_frame_state_image", if (snapshotFresh) "frames/bot_map/${frameMapStateFile.name}" else "")
                .put("map_snapshot_fresh_for_source_frame", snapshotFresh)
                .put("map_snapshot_source_frame", mapSnapshot["source_frame"]?.toString() ?: "")
                .put("source_resolution_px", JSONArray().put(screen.width).put(screen.height))
                .put("roi_px", JSONArray().put(x).put(y).put(width).put(height))
                .put("roi_normalized", JSONArray(analysis["roi_normalized"] as? Collection<*> ?: emptyList<Any>()))
                .put("analysis_status", analysis["status"]?.toString() ?: "unknown")
                .put("semantic_result", analysis["semantic_result"]?.toString() ?: "UNVERIFIED")
                .put("pairwise_registration", JSONObject(analysis["registration"] as? Map<*, *> ?: emptyMap<String, Any>()))
                .put("geometry_overlap_audit", JSONObject(analysis["geometry_overlap_audit"] as? Map<*, *> ?: emptyMap<String, Any>()))
                .put("red_components", JSONArray(analysis["red_components"] as? Collection<*> ?: emptyList<Any>()))
                .put("cyan_components", JSONArray(analysis["cyan_components"] as? Collection<*> ?: emptyList<Any>()))
                .put("yellow_components", JSONArray(analysis["yellow_components"] as? Collection<*> ?: emptyList<Any>()))
                .put("geometry", JSONObject(geometry))
                .put("spatial_frequency_summary", JSONObject(mapSnapshot))
                .put("map_kind", "CURRENT_FRAME_GEOMETRY_CANDIDATE")
                .put("world_map_ready", false)
                .put("world_map_registration", "SINGLE_FRAME_ONLY_PAN_ZOOM_NOT_REGISTERED")
            val pairwiseAuditFile = createPairwiseAuditImage(session, cropFile, analysis)
            details.put("pairwise_visual_audit", pairwiseAuditFile?.relativeTo(session)?.path ?: "")
            detailsFile.writeText(details.toString(2))

            mapOf(
                "status" to "saved",
                "source_frame" to "frames/original/${sourceFrame.name}",
                "minimap_crop" to "frames/minimap/${cropFile.name}",
                "bot_map_visualization" to "frames/bot_map/${overlayFile.name}",
                "bot_map_state_image" to "frames/bot_map/${mapStateFile.name}",
                "bot_map_frame_state_image" to if (snapshotFresh) "frames/bot_map/${frameMapStateFile.name}" else "",
                "map_snapshot_fresh_for_source_frame" to snapshotFresh,
                "details_json" to "frames/bot_map/${detailsFile.name}",
                "roi_px" to listOf(x, y, width, height),
                "map_kind" to "CURRENT_FRAME_GEOMETRY_CANDIDATE"
            )
        } catch (t: Throwable) {
            mapOf(
                "status" to "failed",
                "source_frame" to sourceFrame.name,
                "error" to t.javaClass.simpleName,
                "message" to (t.message ?: "")
            )
        }
    }

    /**
     * Creates an offline-only side-by-side audit. Green lines are RANSAC inliers;
     * red lines are Lowe-ratio matches rejected by RANSAC. This never alters game frames.
     */
    private fun createPairwiseAuditImage(
        session: File,
        currentCropFile: File,
        analysis: Map<String, Any?>
    ): File? {
        val registration = analysis["registration"] as? Map<*, *> ?: return null
        val sourceName = registration["source_frame"] as? String ?: return null
        val targetName = registration["target_frame"] as? String ?: return null
        if (sourceName.isBlank() || targetName.isBlank() || sourceName == targetName) return null
        val records = registration["pairwise_correspondences_sample"] as? List<*> ?: return null
        if (records.isEmpty()) return null
        val previousFile = File(session, "frames/minimap/$sourceName")
        if (!previousFile.isFile || !currentCropFile.isFile) return null
        val previous = BitmapFactory.decodeFile(previousFile.absolutePath) ?: return null
        val current = BitmapFactory.decodeFile(currentCropFile.absolutePath) ?: run {
            previous.recycle()
            return null
        }
        try {
            if (previous.width != current.width || previous.height != current.height) return null
            val header = 30
            val panelWidth = previous.width
            val panelHeight = previous.height
            val output = Bitmap.createBitmap(panelWidth * 2, panelHeight + header, Bitmap.Config.ARGB_8888)
            try {
            val canvas = Canvas(output)
            canvas.drawColor(Color.BLACK)
            val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 12f
                typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            }
            canvas.drawText("SOURCE: $sourceName", 5f, 19f, text)
            canvas.drawText("TARGET: $targetName", panelWidth + 5f, 19f, text)
            canvas.drawBitmap(previous, 0f, header.toFloat(), null)
            canvas.drawBitmap(current, panelWidth.toFloat(), header.toFloat(), null)

            val content = analysis["content_roi_in_minimap_crop"] as? List<*> ?: listOf(0, 0, 0, 0)
            val offsetX = (content.getOrNull(0) as? Number)?.toFloat() ?: 0f
            val offsetY = (content.getOrNull(1) as? Number)?.toFloat() ?: 0f
            val inlierPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.GREEN
                strokeWidth = 1.1f
                style = Paint.Style.STROKE
            }
            val outlierPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.RED
                strokeWidth = 0.8f
                style = Paint.Style.STROKE
            }
            val pointPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
            var inliers = 0
            var outliers = 0
            records.forEach { raw ->
                val values = raw as? List<*> ?: return@forEach
                if (values.size < 6) return@forEach
                val sx = (values[0] as? Number)?.toFloat() ?: return@forEach
                val sy = (values[1] as? Number)?.toFloat() ?: return@forEach
                val tx = (values[2] as? Number)?.toFloat() ?: return@forEach
                val ty = (values[3] as? Number)?.toFloat() ?: return@forEach
                val isInlier = ((values[4] as? Number)?.toDouble() ?: 0.0) >= 0.5
                val x1 = offsetX + sx
                val y1 = header + offsetY + sy
                val x2 = panelWidth + offsetX + tx
                val y2 = header + offsetY + ty
                canvas.drawLine(x1, y1, x2, y2, if (isInlier) inlierPaint else outlierPaint)
                pointPaint.color = if (isInlier) Color.GREEN else Color.RED
                canvas.drawCircle(x1, y1, 2f, pointPaint)
                canvas.drawCircle(x2, y2, 2f, pointPaint)
                if (isInlier) inliers++ else outliers++
            }
            val legend = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 10f }
            canvas.drawRect(5f, 5f, 17f, 8f, inlierPaint)
            canvas.drawText("INLIER $inliers", 21f, 11f, legend)
            canvas.drawRect(110f, 5f, 122f, 8f, outlierPaint)
            canvas.drawText("RANSAC OUTLIER $outliers", 126f, 11f, legend)

            val targetStem = currentCropFile.nameWithoutExtension
            val outputFile = File(session, "frames/bot_map/pairwise_audit_$targetStem.jpg")
            FileOutputStream(outputFile).use {
                if (!output.compress(Bitmap.CompressFormat.JPEG, 90, it)) {
                    throw IllegalStateException("pairwise_audit_compress_failed")
                }
            }
            return outputFile
            } finally {
                output.recycle()
            }
        } finally {
            previous.recycle()
            current.recycle()
        }
    }

    private fun renderMapSnapshot(mapSnapshot: Map<String, Any>): Bitmap? {
        val rows = mapSnapshot["state_rows"] as? List<*> ?: return null
        val grid = (mapSnapshot["grid_size"] as? Number)?.toInt() ?: return null
        if (grid <= 0 || rows.size != grid) return null
        val stateRows = rows.map { it as? String ?: return null }
        if (stateRows.any { row -> row.length != grid || row.any { it !in "UEV" } }) return null

        val mapWidth = grid * MAP_CELL_SIZE
        val bitmap = Bitmap.createBitmap(
            mapWidth,
            MAP_HEADER_HEIGHT + grid * MAP_CELL_SIZE + MAP_FOOTER_HEIGHT,
            Bitmap.Config.ARGB_8888
        )
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.rgb(17, 23, 31))
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 11f
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        }
        canvas.drawText("CURRENT FRAME CANDIDATE", 7f, 20f, text)

        val cellPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(55, 220, 230, 240)
            style = Paint.Style.STROKE
            strokeWidth = 0.45f
        }
        val top = MAP_HEADER_HEIGHT.toFloat()
        stateRows.forEachIndexed { y, row ->
            for (x in 0 until grid) {
                cellPaint.color = when (row[x]) {
                    'V' -> Color.rgb(58, 174, 197)
                    'E' -> Color.rgb(156, 119, 69)
                    else -> Color.rgb(31, 39, 49)
                }
                val left = x * MAP_CELL_SIZE.toFloat()
                val cellTop = top + y * MAP_CELL_SIZE
                val rect = RectF(left, cellTop, left + MAP_CELL_SIZE, cellTop + MAP_CELL_SIZE)
                canvas.drawRect(rect, cellPaint)
                canvas.drawRect(rect, gridPaint)
            }
        }

        val legendY = (MAP_HEADER_HEIGHT + grid * MAP_CELL_SIZE + 14).toFloat()
        text.textSize = 9f
        val legend = listOf(
            Triple(Color.rgb(31, 39, 49), "UNKNOWN", 7f),
            Triple(Color.rgb(156, 119, 69), "CANDIDATE", mapWidth * 0.34f),
            Triple(Color.rgb(58, 174, 197), "VISIBLE", mapWidth * 0.69f)
        )
        legend.forEach { (color, label, left) ->
            cellPaint.color = color
            canvas.drawRect(left, legendY - 8f, left + 7f, legendY - 1f, cellPaint)
            canvas.drawText(label, left + 10f, legendY, text)
        }
        text.textSize = 8f
        text.color = Color.LTGRAY
        canvas.drawText("LATEST FRAME ONLY - NOT REGISTERED", 7f, bitmap.height - 5f, text)
        return bitmap
    }

    private fun drawDetections(bitmap: Bitmap, analysis: Map<String, Any?>) {
        val canvas = Canvas(bitmap)
        drawGeometryMask(canvas, bitmap, analysis)
        drawHatchingMask(canvas, bitmap, analysis)
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        drawComponents(canvas, bitmap, analysis["red_components"], analysis, Color.RED, stroke, fill)
        drawComponents(canvas, bitmap, analysis["cyan_components"], analysis, Color.CYAN, stroke, fill)
        drawComponents(canvas, bitmap, analysis["yellow_components"], analysis, Color.YELLOW, stroke, fill)
        val banner = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(190, 0, 0, 0) }
        val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 8f }
        canvas.drawRect(0f, 0f, bitmap.width.toFloat(), 19f, banner)
        canvas.drawText("GREEN=GEOMETRY CANDIDATE | AMBER=HATCHING (NOT BLOCKED)", 4f, 13f, label)
    }

    private fun drawGeometryMask(canvas: Canvas, bitmap: Bitmap, analysis: Map<String, Any?>) {
        val geometry = analysis["geometry"] as? Map<*, *> ?: return
        drawGridMask(
            canvas, bitmap, geometry["explored_mask_rows"], geometry, analysis,
            Color.argb(72, 30, 220, 110)
        )
    }

    private fun drawHatchingMask(canvas: Canvas, bitmap: Bitmap, analysis: Map<String, Any?>) {
        val geometry = analysis["geometry"] as? Map<*, *> ?: return
        drawGridMask(
            canvas, bitmap, geometry["hatching_candidate_mask_rows"], geometry, analysis,
            Color.argb(170, 255, 178, 35)
        )
    }

    /** Grid coordinates are relative to the inner playfield ROI, not the outer minimap crop. */
    private fun drawGridMask(
        canvas: Canvas,
        bitmap: Bitmap,
        rawRows: Any?,
        geometry: Map<*, *>,
        analysis: Map<String, Any?>,
        color: Int
    ) {
        val rows = rawRows as? List<*> ?: return
        val grid = (geometry["grid_size"] as? Number)?.toInt() ?: return
        if (grid <= 0 || rows.size != grid) return
        val viewport = geometry["viewport_roi_in_minimap_crop"] as? List<*> ?: return
        if (viewport.size != 4) return
        val content = analysis["content_roi_in_minimap_crop"] as? List<*> ?: listOf(0, 0, 0, 0)
        if (content.size != 4) return
        val left = ((viewport[0] as? Number)?.toFloat() ?: return) +
            ((content[0] as? Number)?.toFloat() ?: 0f)
        val top = ((viewport[1] as? Number)?.toFloat() ?: return) +
            ((content[1] as? Number)?.toFloat() ?: 0f)
        val width = (viewport[2] as? Number)?.toFloat() ?: return
        val height = (viewport[3] as? Number)?.toFloat() ?: return
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        val cellWidth = width / grid
        val cellHeight = height / grid
        rows.forEachIndexed { y, rawLine ->
            val line = rawLine as? String ?: return@forEachIndexed
            if (line.length != grid) return@forEachIndexed
            for (x in 0 until grid) {
                if (line[x] != '1') continue
                val l = left + x * cellWidth
                val t = top + y * cellHeight
                canvas.drawRect(RectF(l, t, l + cellWidth + 0.3f, t + cellHeight + 0.3f), paint)
            }
        }
    }

    internal fun componentBoundsInCrop(
        left: Float, top: Float, width: Float, height: Float,
        contentOffsetX: Float, contentOffsetY: Float
    ): List<Float> = listOf(
        contentOffsetX + left,
        contentOffsetY + top,
        contentOffsetX + left + width,
        contentOffsetY + top + height
    )

    private fun drawComponents(
        canvas: Canvas,
        bitmap: Bitmap,
        raw: Any?,
        analysis: Map<String, Any?>,
        color: Int,
        stroke: Paint,
        fill: Paint
    ) {
        val components = raw as? List<*> ?: return
        val content = analysis["content_roi_in_minimap_crop"] as? List<*> ?: listOf(0, 0, bitmap.width, bitmap.height)
        if (content.size != 4) return
        val offsetX = (content[0] as? Number)?.toFloat() ?: 0f
        val offsetY = (content[1] as? Number)?.toFloat() ?: 0f
        val contentWidth = (content[2] as? Number)?.toFloat() ?: bitmap.width.toFloat()
        val contentHeight = (content[3] as? Number)?.toFloat() ?: bitmap.height.toFloat()
        if (contentWidth <= 0f || contentHeight <= 0f) return
        stroke.color = color
        fill.color = color
        components.forEach { item ->
            val feature = item as? Map<*, *> ?: return@forEach
            val left = (feature["left"] as? Number)?.toFloat() ?: return@forEach
            val top = (feature["top"] as? Number)?.toFloat() ?: return@forEach
            val width = (feature["width"] as? Number)?.toFloat() ?: return@forEach
            val height = (feature["height"] as? Number)?.toFloat() ?: return@forEach
            // Components are measured in the inner content ROI; translate to crop coordinates.
            val centerX = offsetX + (((feature["x"] as? Number)?.toFloat() ?: 0f) * contentWidth)
            val centerY = offsetY + (((feature["y"] as? Number)?.toFloat() ?: 0f) * contentHeight)
            val bounds = componentBoundsInCrop(left, top, width, height, offsetX, offsetY)
            canvas.drawRect(RectF(
                bounds[0].coerceIn(0f, bitmap.width.toFloat()),
                bounds[1].coerceIn(0f, bitmap.height.toFloat()),
                bounds[2].coerceIn(0f, bitmap.width.toFloat()),
                bounds[3].coerceIn(0f, bitmap.height.toFloat())
            ), stroke)
            canvas.drawCircle(centerX, centerY, 3.5f, fill)
        }
    }
}
