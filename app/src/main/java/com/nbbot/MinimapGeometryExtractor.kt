package com.nbbot

import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc

/**
 * Conservative extraction of room/corridor-shaped regions from the minimap.
 * Gold outlines provide candidate geometry; brightness adds a provisional visibility layer.
 */
object MinimapGeometryExtractor {
    const val GRID_SIZE = 48
    // The caller now supplies an already-cropped playfield ROI. Do not crop it again.
    private const val VIEW_LEFT = 0
    private const val VIEW_TOP = 0
    private const val VIEW_RIGHT_MARGIN = 0
    private const val VIEW_BOTTOM_MARGIN = 0
    private const val MIN_CONTOUR_AREA = 8.0

    fun extract(minimapHsv: Mat): Map<String, Any?> {
        if (minimapHsv.empty() || minimapHsv.cols() <= VIEW_LEFT + VIEW_RIGHT_MARGIN ||
            minimapHsv.rows() <= VIEW_TOP + VIEW_BOTTOM_MARGIN
        ) return mapOf(
            "status" to "geometry_unavailable",
            "reason" to "minimap_crop_too_small",
            "semantic_result" to "UNVERIFIED"
        )

        val width = minimapHsv.cols() - VIEW_LEFT - VIEW_RIGHT_MARGIN
        val height = minimapHsv.rows() - VIEW_TOP - VIEW_BOTTOM_MARGIN
        val viewport = minimapHsv.submat(Rect(VIEW_LEFT, VIEW_TOP, width, height))
        val rawOutline = Mat()
        val closedOutline = Mat()
        val filled = Mat.zeros(height, width, CvType.CV_8UC1)
        val small = Mat()
        val candidateCoverage = Mat()
        val brightCoverage = Mat()
        val value = Mat()
        val bright = Mat()
        val brightOnCandidate = Mat()
        try {
            Core.inRange(
                viewport,
                Scalar(5.0, 75.0, 80.0),
                Scalar(35.0, 255.0, 255.0),
                rawOutline
            )
            val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(3.0, 3.0))
            try {
                Imgproc.morphologyEx(
                    rawOutline, closedOutline, Imgproc.MORPH_CLOSE, kernel,
                    org.opencv.core.Point(-1.0, -1.0), 2
                )
            } finally {
                kernel.release()
            }

            val contourInput = closedOutline.clone()
            val contours = ArrayList<MatOfPoint>()
            val hierarchy = Mat()
            var acceptedContours = 0
            try {
                Imgproc.findContours(
                    contourInput, contours, hierarchy,
                    Imgproc.RETR_EXTERNAL, Imgproc.CHAIN_APPROX_SIMPLE
                )
                contours.forEachIndexed { index, contour ->
                    if (Imgproc.contourArea(contour) >= MIN_CONTOUR_AREA) {
                        Imgproc.drawContours(filled, contours, index, Scalar(255.0), Imgproc.FILLED)
                        acceptedContours++
                    }
                }
            } finally {
                contours.forEach { it.release() }
                contourInput.release()
                hierarchy.release()
            }

            Imgproc.resize(
                filled, candidateCoverage,
                Size(GRID_SIZE.toDouble(), GRID_SIZE.toDouble()),
                0.0, 0.0, Imgproc.INTER_AREA
            )
            candidateCoverage.copyTo(small)
            Imgproc.threshold(small, small, 42.0, 255.0, Imgproc.THRESH_BINARY)

            Core.extractChannel(viewport, value, 2)
            Core.inRange(value, Scalar(145.0), Scalar(255.0), bright)
            Core.bitwise_and(bright, filled, brightOnCandidate)
            Imgproc.resize(
                brightOnCandidate, brightCoverage,
                Size(GRID_SIZE.toDouble(), GRID_SIZE.toDouble()),
                0.0, 0.0, Imgproc.INTER_AREA
            )

            val rows = ArrayList<String>(GRID_SIZE)
            val brightRatios = ArrayList<List<Double>>(GRID_SIZE)
            var occupiedCells = 0
            for (row in 0 until GRID_SIZE) {
                val line = StringBuilder(GRID_SIZE)
                val ratios = ArrayList<Double>(GRID_SIZE)
                for (column in 0 until GRID_SIZE) {
                    val sample = small.get(row, column)?.firstOrNull()?.toInt()?.and(0xFF) ?: 0
                    val candidate = candidateCoverage.get(row, column)?.firstOrNull() ?: 0.0
                    val brightSample = brightCoverage.get(row, column)?.firstOrNull() ?: 0.0
                    if (sample > 0) {
                        line.append('1')
                        occupiedCells++
                    } else {
                        line.append('0')
                    }
                    ratios.add(
                        if (candidate <= 0.0) 0.0
                        else (brightSample / candidate).coerceIn(0.0, 1.0)
                    )
                }
                rows.add(line.toString())
                brightRatios.add(ratios)
            }
            val visibleRows = MinimapSemanticClassifier.visibleMaskRows(rows, brightRatios)

            // Independent diagnostic layer only. It never modifies the geometry or visibility masks.
            val hatching = HatchingCandidateDetector.detect(value, filled)

            val labels = Mat()
            val stats = Mat()
            val centroids = Mat()
            var componentCount = 0
            var bounds: List<Int>? = null
            try {
                componentCount = Imgproc.connectedComponentsWithStats(
                    small, labels, stats, centroids, 8, CvType.CV_32S
                ) - 1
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
                    minX = minOf(minX, left)
                    minY = minOf(minY, top)
                    maxX = maxOf(maxX, left + componentWidth - 1)
                    maxY = maxOf(maxY, top + componentHeight - 1)
                }
                if (maxX >= minX && maxY >= minY) {
                    bounds = listOf(minX, minY, maxX - minX + 1, maxY - minY + 1)
                }
            } finally {
                labels.release()
                stats.release()
                centroids.release()
            }

            val candidatePixels = Core.countNonZero(filled)
            val brightPixels = Core.countNonZero(brightOnCandidate)
            return mapOf(
                "status" to "geometry_candidate_extracted",
                "algorithm" to "gold_outline_contour_fill_with_brightness_inner_roi_v4",
                "semantic_result" to "BRIGHTNESS_HEURISTIC_UNVERIFIED",
                "coordinate_space" to "normalized_minimap_viewport",
                "viewport_roi_in_minimap_crop" to listOf(VIEW_LEFT, VIEW_TOP, width, height),
                "grid_size" to GRID_SIZE,
                "explored_mask_rows" to rows,
                "visible_mask_rows" to visibleRows,
                "visible_cell_count" to visibleRows.sumOf { row -> row.count { it == '1' } },
                "visible_threshold" to MinimapSemanticClassifier.DEFAULT_MIN_VISIBLE_RATIO,
                "candidate_bounds_grid" to bounds,
                "accepted_outline_contours" to acceptedContours,
                "connected_components" to componentCount,
                "candidate_cells" to occupiedCells,
                "candidate_area_fraction" to occupiedCells.toDouble() / (GRID_SIZE * GRID_SIZE),
                "bright_candidate_fraction" to if (candidatePixels == 0) 0.0
                    else brightPixels.toDouble() / candidatePixels,
                "registration_status" to "FIXED_VIEWPORT_ONLY_AUTO_ZOOM_NOT_REGISTERED"
            ) + hatching
        } finally {
            viewport.release()
            rawOutline.release()
            closedOutline.release()
            filled.release()
            small.release()
            candidateCoverage.release()
            brightCoverage.release()
            value.release()
            bright.release()
            brightOnCandidate.release()
        }
    }
}
