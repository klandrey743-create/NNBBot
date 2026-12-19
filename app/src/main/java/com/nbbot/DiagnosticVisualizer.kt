package com.nbbot

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/** Saves frame-aligned minimap diagnostics. This is not a stitched world map. */
object DiagnosticVisualizer {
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

            val geometry = analysis["geometry"] as? Map<*, *> ?: emptyMap<String, Any>()
            val details = JSONObject()
                .put("schema_version", 2)
                .put("source_frame", "frames/original/${sourceFrame.name}")
                .put("minimap_crop", "frames/minimap/${cropFile.name}")
                .put("bot_map_visualization", "frames/bot_map/${overlayFile.name}")
                .put("source_resolution_px", JSONArray().put(screen.width).put(screen.height))
                .put("roi_px", JSONArray().put(x).put(y).put(width).put(height))
                .put("roi_normalized", JSONArray(analysis["roi_normalized"] as? Collection<*> ?: emptyList<Any>()))
                .put("analysis_status", analysis["status"]?.toString() ?: "unknown")
                .put("semantic_result", analysis["semantic_result"]?.toString() ?: "UNVERIFIED")
                .put("red_components", JSONArray(analysis["red_components"] as? Collection<*> ?: emptyList<Any>()))
                .put("cyan_components", JSONArray(analysis["cyan_components"] as? Collection<*> ?: emptyList<Any>()))
                .put("yellow_components", JSONArray(analysis["yellow_components"] as? Collection<*> ?: emptyList<Any>()))
                .put("geometry", JSONObject(geometry))
                .put("spatial_frequency_summary", JSONObject(mapSnapshot))
                .put("map_kind", "FRAME_RELATIVE_GEOMETRY_CANDIDATE")
                .put("world_map_registration", "FIXED_VIEWPORT_ONLY_AUTO_ZOOM_NOT_REGISTERED")
            detailsFile.writeText(details.toString(2))

            mapOf(
                "status" to "saved",
                "source_frame" to "frames/original/${sourceFrame.name}",
                "minimap_crop" to "frames/minimap/${cropFile.name}",
                "bot_map_visualization" to "frames/bot_map/${overlayFile.name}",
                "details_json" to "frames/bot_map/${detailsFile.name}",
                "roi_px" to listOf(x, y, width, height),
                "map_kind" to "FRAME_RELATIVE_GEOMETRY_CANDIDATE"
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

    private fun drawDetections(bitmap: Bitmap, analysis: Map<String, Any?>) {
        val canvas = Canvas(bitmap)
        drawGeometryMask(canvas, bitmap, analysis["geometry"])
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        drawComponents(canvas, bitmap, analysis["red_components"], Color.RED, stroke, fill)
        drawComponents(canvas, bitmap, analysis["cyan_components"], Color.CYAN, stroke, fill)
        drawComponents(canvas, bitmap, analysis["yellow_components"], Color.YELLOW, stroke, fill)
        val banner = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(190, 0, 0, 0) }
        val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 10f }
        canvas.drawRect(0f, 0f, bitmap.width.toFloat(), 19f, banner)
        canvas.drawText("FLOOR CANDIDATE + MARKERS — SEMANTICS UNVERIFIED", 4f, 13f, label)
    }

    private fun drawGeometryMask(canvas: Canvas, bitmap: Bitmap, raw: Any?) {
        val geometry = raw as? Map<*, *> ?: return
        val rows = geometry["explored_mask_rows"] as? List<*> ?: return
        val grid = (geometry["grid_size"] as? Number)?.toInt() ?: return
        if (grid <= 0 || rows.size != grid) return
        val viewport = geometry["viewport_roi_in_minimap_crop"] as? List<*> ?: return
        if (viewport.size != 4) return
        val left = (viewport[0] as? Number)?.toFloat() ?: return
        val top = (viewport[1] as? Number)?.toFloat() ?: return
        val width = (viewport[2] as? Number)?.toFloat() ?: return
        val height = (viewport[3] as? Number)?.toFloat() ?: return
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(72, 30, 220, 110) }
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

    private fun drawComponents(
        canvas: Canvas,
        bitmap: Bitmap,
        raw: Any?,
        color: Int,
        stroke: Paint,
        fill: Paint
    ) {
        val components = raw as? List<*> ?: return
        stroke.color = color
        fill.color = color
        components.forEach { item ->
            val feature = item as? Map<*, *> ?: return@forEach
            val left = (feature["left"] as? Number)?.toFloat() ?: return@forEach
            val top = (feature["top"] as? Number)?.toFloat() ?: return@forEach
            val width = (feature["width"] as? Number)?.toFloat() ?: return@forEach
            val height = (feature["height"] as? Number)?.toFloat() ?: return@forEach
            val centerX = ((feature["x"] as? Number)?.toFloat() ?: 0f) * bitmap.width
            val centerY = ((feature["y"] as? Number)?.toFloat() ?: 0f) * bitmap.height
            canvas.drawRect(RectF(
                left.coerceIn(0f, bitmap.width.toFloat()),
                top.coerceIn(0f, bitmap.height.toFloat()),
                (left + width).coerceIn(0f, bitmap.width.toFloat()),
                (top + height).coerceIn(0f, bitmap.height.toFloat())
            ), stroke)
            canvas.drawCircle(centerX, centerY, 3.5f, fill)
        }
    }
}
