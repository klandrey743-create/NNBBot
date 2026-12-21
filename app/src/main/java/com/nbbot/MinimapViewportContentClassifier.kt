package com.nbbot

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Compares the extracted 48x48 candidate-geometry pattern between consecutive
 * confirmed minimap frames. This is a conservative viewport-change signal only:
 * it cannot identify a dungeon/floor or prove world-coordinate continuity.
 */
enum class MinimapViewportContentStatus {
    UNKNOWN,
    STABLE_GEOMETRY_PATTERN,
    CHANGED_GEOMETRY_PATTERN
}

data class MinimapViewportContentEvidence(
    val status: MinimapViewportContentStatus,
    val reason: String,
    val evidenceAvailable: Boolean,
    val intersectionOverUnion: Double? = null,
    val centroidShift: Double? = null,
    val widthScale: Double? = null,
    val heightScale: Double? = null,
    val scope: String = "GEOMETRY_PATTERN_CONTINUITY_NOT_MAP_IDENTITY"
)

object MinimapViewportContentClassifier {
    private const val GRID_SIZE = 48
    private const val MIN_CANDIDATE_CELLS = 8
    private const val MIN_IOU = 0.82
    private const val MAX_CENTROID_SHIFT = 0.04
    private const val MIN_EXTENT_SCALE = 0.90
    private const val MAX_EXTENT_SCALE = 1.10

    private data class Signature(
        val occupied: Set<Int>,
        val minX: Int,
        val minY: Int,
        val maxX: Int,
        val maxY: Int,
        val centroidX: Double,
        val centroidY: Double
    ) {
        val width: Int get() = maxX - minX + 1
        val height: Int get() = maxY - minY + 1
    }

    private var previous: Signature? = null

    @Synchronized
    fun reset() {
        previous = null
    }

    @Synchronized
    fun observe(rows: List<String>?): MinimapViewportContentEvidence {
        val current = parse(rows) ?: run {
            previous = null
            return unknown("INVALID_OR_INSUFFICIENT_GEOMETRY")
        }
        val baseline = previous
        previous = current
        if (baseline == null) return unknown("BASELINE_ESTABLISHED_NEEDS_NEXT_FRAME")

        val intersection = baseline.occupied.count { it in current.occupied }
        val union = baseline.occupied.size + current.occupied.size - intersection
        if (union <= 0) return unknown("EMPTY_GEOMETRY_UNION")
        val iou = intersection.toDouble() / union
        val shift = kotlin.math.hypot(
            current.centroidX - baseline.centroidX,
            current.centroidY - baseline.centroidY
        )
        val widthScale = current.width.toDouble() / baseline.width
        val heightScale = current.height.toDouble() / baseline.height

        val reason = when {
            widthScale !in MIN_EXTENT_SCALE..MAX_EXTENT_SCALE ||
                heightScale !in MIN_EXTENT_SCALE..MAX_EXTENT_SCALE -> "GEOMETRY_EXTENT_CHANGED"
            shift > MAX_CENTROID_SHIFT -> "GEOMETRY_TRANSLATED"
            iou < MIN_IOU -> "GEOMETRY_PATTERN_CHANGED"
            else -> "GEOMETRY_PATTERN_STABLE"
        }
        val stable = reason == "GEOMETRY_PATTERN_STABLE"
        return MinimapViewportContentEvidence(
            status = if (stable) MinimapViewportContentStatus.STABLE_GEOMETRY_PATTERN
                else MinimapViewportContentStatus.CHANGED_GEOMETRY_PATTERN,
            reason = reason,
            evidenceAvailable = true,
            intersectionOverUnion = iou,
            centroidShift = shift,
            widthScale = widthScale,
            heightScale = heightScale
        )
    }

    private fun parse(rows: List<String>?): Signature? {
        if (rows == null || rows.size != GRID_SIZE || rows.any { it.length != GRID_SIZE }) return null
        if (rows.any { row -> row.any { it != '0' && it != '1' } }) return null
        val cells = LinkedHashSet<Int>()
        var sumX = 0.0
        var sumY = 0.0
        var minX = GRID_SIZE
        var minY = GRID_SIZE
        var maxX = -1
        var maxY = -1
        for (y in 0 until GRID_SIZE) {
            for (x in 0 until GRID_SIZE) {
                if (rows[y][x] != '1') continue
                cells.add(y * GRID_SIZE + x)
                sumX += x.toDouble()
                sumY += y.toDouble()
                minX = min(minX, x)
                minY = min(minY, y)
                maxX = max(maxX, x)
                maxY = max(maxY, y)
            }
        }
        if (cells.size < MIN_CANDIDATE_CELLS || maxX < minX || maxY < minY) return null
        return Signature(
            occupied = cells,
            minX = minX,
            minY = minY,
            maxX = maxX,
            maxY = maxY,
            centroidX = sumX / cells.size / (GRID_SIZE - 1),
            centroidY = sumY / cells.size / (GRID_SIZE - 1)
        )
    }

    private fun unknown(reason: String) = MinimapViewportContentEvidence(
        status = MinimapViewportContentStatus.UNKNOWN,
        reason = reason,
        evidenceAvailable = false
    )
}
