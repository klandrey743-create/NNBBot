package com.nbbot

import org.opencv.core.Mat
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Finds cells with repeated diagonal edge responses inside the existing geometry candidate.
 *
 * This is deliberately a diagnostic-only layer: it does not remove cells from geometry,
 * does not classify obstacles, and is not consumed by pathfinding or BotEngine.
 */
internal object HatchingCandidateDetector {
    private const val MIN_AXIS_GRADIENT = 18
    private const val MIN_COMBINED_GRADIENT = 70
    private const val MAX_GRADIENT_RATIO = 2.6
    private const val MIN_EDGES_PER_CELL = 2
    private const val MIN_EDGE_RATIO = 0.08

    fun detect(valueChannel: Mat, candidateMask: Mat): Map<String, Any> {
        val height = valueChannel.rows()
        val width = valueChannel.cols()
        if (valueChannel.empty() || candidateMask.empty() ||
            candidateMask.rows() != height || candidateMask.cols() != width ||
            height < 3 || width < 3
        ) {
            return mapOf(
                "hatching_detection_status" to "unavailable",
                "hatching_detection_method" to "diagonal_gradient_density_v1",
                "hatching_candidate_mask_rows" to List(MinimapGeometryExtractor.GRID_SIZE) {
                    "0".repeat(MinimapGeometryExtractor.GRID_SIZE)
                },
                "hatching_candidate_cells" to 0,
                "hatching_candidate_fraction" to 0.0
            )
        }

        val values = ByteArray(height * width)
        val candidates = ByteArray(height * width)
        valueChannel.get(0, 0, values)
        candidateMask.get(0, 0, candidates)

        val grid = MinimapGeometryExtractor.GRID_SIZE
        val rows = ArrayList<String>(grid)
        var candidateCells = 0
        var hatchCells = 0
        for (gridY in 0 until grid) {
            val line = StringBuilder(grid)
            val top = gridY * height / grid
            val bottom = (gridY + 1) * height / grid
            for (gridX in 0 until grid) {
                val left = gridX * width / grid
                val right = (gridX + 1) * width / grid
                var candidateCount = 0
                var diagonalEdgeCount = 0
                for (y in top until bottom) {
                    for (x in left until right) {
                        val index = y * width + x
                        if ((candidates[index].toInt() and 0xFF) == 0) continue
                        candidateCount++
                        if (x <= 0 || x >= width - 1 || y <= 0 || y >= height - 1) continue
                        val gx = abs(
                            (values[index + 1].toInt() and 0xFF) -
                                (values[index - 1].toInt() and 0xFF)
                        )
                        val gy = abs(
                            (values[index + width].toInt() and 0xFF) -
                                (values[index - width].toInt() and 0xFF)
                        )
                        if (isDiagonalGradient(gx, gy)) diagonalEdgeCount++
                    }
                }
                if (candidateCount > 0) candidateCells++
                val isHatching = isHatchingCell(diagonalEdgeCount, candidateCount)
                if (isHatching) hatchCells++
                line.append(if (isHatching) '1' else '0')
            }
            rows.add(line.toString())
        }

        return mapOf(
            "hatching_detection_status" to "diagnostic_candidate_only",
            "hatching_detection_method" to "diagonal_gradient_density_v1",
            "hatching_candidate_mask_rows" to rows,
            "hatching_candidate_cells" to hatchCells,
            "hatching_candidate_fraction" to hatchCells.toDouble() / (grid * grid),
            "hatching_candidate_fraction_of_geometry" to if (candidateCells == 0) 0.0
                else hatchCells.toDouble() / candidateCells
        )
    }

    internal fun isDiagonalGradient(gx: Int, gy: Int): Boolean {
        val smaller = min(gx, gy)
        val larger = max(gx, gy)
        return smaller >= MIN_AXIS_GRADIENT &&
            gx + gy >= MIN_COMBINED_GRADIENT &&
            larger.toDouble() <= smaller * MAX_GRADIENT_RATIO
    }

    internal fun isHatchingCell(edgeCount: Int, candidatePixelCount: Int): Boolean {
        if (candidatePixelCount <= 0 || edgeCount < MIN_EDGES_PER_CELL) return false
        return edgeCount.toDouble() / candidatePixelCount >= MIN_EDGE_RATIO
    }
}
