package com.nbbot

import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc

/**
 * Conservative first-pass extraction of the dungeon-shaped area from the minimap.
 * The output is a candidate mask, not yet a walkability or explored/visible classification.
 */
object MinimapGeometryExtractor {
    const val GRID_SIZE = 48
    private const val VIEW_LEFT = 18
    private const val VIEW_TOP = 36
    private const val VIEW_RIGHT_MARGIN = 18
    private const val VIEW_BOTTOM_MARGIN = 24

    fun extract(minimapHsv: Mat): Map<String, Any?> {
        if (minimapHsv.empty() || minimapHsv.cols() <= VIEW_LEFT + VIEW_RIGHT_MARGIN ||
            minimapHsv.rows() <= VIEW_TOP + VIEW_BOTTOM_MARGIN
        ) return mapOf("status" to "geometry_unavailable", "reason" to "minimap_crop_too_small",
            "semantic_result" to "UNVERIFIED")

        val width = minimapHsv.cols() - VIEW_LEFT - VIEW_RIGHT_MARGIN
        val height = minimapHsv.rows() - VIEW_TOP - VIEW_BOTTOM_MARGIN
        val viewport = minimapHsv.submat(Rect(VIEW_LEFT, VIEW_TOP, width, height))
        val raw = Mat()
        val blurred = Mat()
        val candidate = Mat()
        val opened = Mat()
        val closed = Mat()
        val small = Mat()
        val value = Mat()
        val bright = Mat()
        try {
            // Broad warm floor palette sampled from the 18 Dec gameplay recording.
            Core.inRange(viewport, Scalar(5.0, 45.0, 32.0), Scalar(35.0, 230.0, 135.0), raw)
            Imgproc.blur(raw, blurred, Size(7.0, 7.0))
            Imgproc.threshold(blurred, candidate, 100.0, 255.0, Imgproc.THRESH_BINARY)
            val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(3.0, 3.0))
            try {
                Imgproc.morphologyEx(candidate, opened, Imgproc.MORPH_OPEN, kernel)
                Imgproc.morphologyEx(opened, closed, Imgproc.MORPH_CLOSE, kernel)
            } finally {
                kernel.release()
            }

            Imgproc.resize(closed, small, Size(GRID_SIZE.toDouble(), GRID_SIZE.toDouble()), 0.0, 0.0, Imgproc.INTER_AREA)
            Imgproc.threshold(small, small, 42.0, 255.0, Imgproc.THRESH_BINARY)

            val rows = ArrayList<String>(GRID_SIZE)
            var occupiedCells = 0
            for (row in 0 until GRID_SIZE) {
                val line = StringBuilder(GRID_SIZE)
                for (column in 0 until GRID_SIZE) {
                    val sample = small.get(row, column)?.firstOrNull()?.toInt()?.and(0xFF) ?: 0
                    if (sample > 0) { line.append('1'); occupiedCells++ } else line.append('0')
                }
                rows.add(line.toString())
            }

            val labels = Mat()
            val stats = Mat()
            val centroids = Mat()
            var componentCount = 0
            var bounds: List<Int>? = null
            try {
                componentCount = Imgproc.connectedComponentsWithStats(small, labels, stats, centroids, 8, CvType.CV_32S) - 1
                var minX = GRID_SIZE
                var minY = GRID_SIZE
                var maxX = -1
                var maxY = -1
                for (label in 1..componentCount) {
                    val area = stats.get(label, Imgproc.CC_STAT_AREA)?.firstOrNull()?.toInt() ?: 0
                    if (area < 2) continue
                    val left = stats.get(label, Imgproc.CC_STAT_LEFT)?.firstOrNull()?.toInt() ?: continue
                    val top = stats.get(label, Imgproc.CC_STAT_TOP)?.firstOrNull()?.toInt() ?: continue
                    val componentWidth = stats.get(label, Imgproc.CC_STAT_WIDTH)?.firstOrNull()?.toInt() ?: continue
                    val componentHeight = stats.get(label, Imgproc.CC_STAT_HEIGHT)?.firstOrNull()?.toInt() ?: continue
                    minX = minOf(minX, left); minY = minOf(minY, top)
                    maxX = maxOf(maxX, left + componentWidth - 1)
                    maxY = maxOf(maxY, top + componentHeight - 1)
                }
                if (maxX >= minX && maxY >= minY) bounds = listOf(minX, minY, maxX - minX + 1, maxY - minY + 1)
            } finally {
                labels.release(); stats.release(); centroids.release()
            }

            Core.extractChannel(viewport, value, 2)
            Core.inRange(value, Scalar(115.0), Scalar(255.0), bright)
            val brightOnCandidate = Mat()
            try {
                Core.bitwise_and(bright, closed, brightOnCandidate)
                val candidatePixels = Core.countNonZero(closed)
                val brightPixels = Core.countNonZero(brightOnCandidate)
                return mapOf(
                    "status" to "geometry_candidate_extracted",
                    "algorithm" to "warm_floor_palette_local_density_morphology_v1",
                    "semantic_result" to "UNVERIFIED",
                    "coordinate_space" to "normalized_minimap_viewport",
                    "viewport_roi_in_minimap_crop" to listOf(VIEW_LEFT, VIEW_TOP, width, height),
                    "grid_size" to GRID_SIZE,
                    "explored_mask_rows" to rows,
                    "candidate_bounds_grid" to bounds,
                    "connected_components" to componentCount,
                    "candidate_cells" to occupiedCells,
                    "candidate_area_fraction" to occupiedCells.toDouble() / (GRID_SIZE * GRID_SIZE),
                    "bright_candidate_fraction" to if (candidatePixels == 0) 0.0 else brightPixels.toDouble() / candidatePixels,
                    "registration_status" to "FIXED_VIEWPORT_ONLY_AUTO_ZOOM_NOT_REGISTERED"
                )
            } finally {
                brightOnCandidate.release()
            }
        } finally {
            viewport.release(); raw.release(); blurred.release(); candidate.release()
            opened.release(); closed.release(); small.release(); value.release(); bright.release()
        }
    }
}
