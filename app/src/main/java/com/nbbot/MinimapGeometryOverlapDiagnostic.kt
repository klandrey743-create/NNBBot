package com.nbbot

import kotlin.math.hypot

/**
 * Compares consecutive confirmed minimap candidate masks on their normalized viewport grid.
 *
 * This is a diagnostic metric only. It does not estimate alignment, accept a transform,
 * change ExplorationMap, or authorize world-map merging.
 */
object MinimapGeometryOverlapDiagnostic {
    private data class CandidateMask(
        val frameName: String,
        val rows: List<String>,
        val width: Int,
        val height: Int,
        val candidateCells: Int
    )

    private var previous: CandidateMask? = null

    @Synchronized
    fun reset() {
        previous = null
    }

    @Synchronized
    fun observe(
        frameName: String?,
        geometryStatus: String?,
        rawMaskRows: Any?
    ): Map<String, Any?> {
        val targetName = frameName?.trim()?.takeIf { it.isNotEmpty() }
        if (targetName == null) {
            val sourceName = previous?.frameName
            previous = null
            return unavailable("INVALID_FRAME_NAME", sourceName, "")
        }
        if (geometryStatus != "geometry_candidate_extracted") {
            val sourceName = previous?.frameName
            previous = null
            return unavailable("GEOMETRY_NOT_CONFIRMED", sourceName, targetName)
        }

        val rows = when (rawMaskRows) {
            is List<*> -> rawMaskRows
            else -> {
                val sourceName = previous?.frameName
                previous = null
                return unavailable("MASK_ROWS_MISSING", sourceName, targetName)
            }
        }
        if (rows.isEmpty()) {
            val sourceName = previous?.frameName
            previous = null
            return unavailable("MASK_ROWS_EMPTY", sourceName, targetName)
        }
        if (rows.any { it !is String }) {
            val sourceName = previous?.frameName
            previous = null
            return unavailable("MASK_ROW_NOT_STRING", sourceName, targetName)
        }

        @Suppress("UNCHECKED_CAST")
        val maskRows = rows as List<String>
        val width = maskRows.first().length
        if (width <= 0) {
            val sourceName = previous?.frameName
            previous = null
            return unavailable("MASK_ROW_EMPTY", sourceName, targetName)
        }
        if (maskRows.any { it.length != width }) {
            val sourceName = previous?.frameName
            previous = null
            return unavailable("MASK_ROWS_RAGGED", sourceName, targetName)
        }
        if (maskRows.any { row -> row.any { it != '0' && it != '1' } }) {
            val sourceName = previous?.frameName
            previous = null
            return unavailable("MASK_ROWS_NON_BINARY", sourceName, targetName)
        }

        val candidateCells = maskRows.sumOf { row -> row.count { it == '1' } }
        if (candidateCells == 0) {
            val sourceName = previous?.frameName
            previous = null
            return unavailable("EMPTY_CANDIDATE_MASK", sourceName, targetName)
        }

        val current = CandidateMask(
            frameName = targetName,
            rows = maskRows.toList(),
            width = width,
            height = maskRows.size,
            candidateCells = candidateCells
        )
        val source = previous
        if (source == null) {
            previous = current
            return warmup(current)
        }

        if (source.frameName == current.frameName) {
            previous = current
            return reanchored(source, current, "DUPLICATE_FRAME_NAME")
        }
        if (source.width != current.width || source.height != current.height) {
            previous = current
            return reanchored(source, current, "MASK_GRID_DIMENSIONS_CHANGED")
        }

        val result = compare(source, current)
        previous = current
        return result
    }

    private fun warmup(mask: CandidateMask): Map<String, Any?> =
        baseResult(
            status = "geometry_overlap_warmup",
            reason = "FIRST_CONFIRMED_GEOMETRY_FRAME",
            sourceFrame = "",
            targetFrame = mask.frameName
        ) + mapOf(
            "grid_width" to mask.width,
            "grid_height" to mask.height,
            "target_candidate_cells" to mask.candidateCells
        )

    private fun reanchored(
        source: CandidateMask,
        target: CandidateMask,
        reason: String
    ): Map<String, Any?> =
        baseResult(
            status = "geometry_overlap_reanchored",
            reason = reason,
            sourceFrame = source.frameName,
            targetFrame = target.frameName
        ) + mapOf(
            "source_grid_width" to source.width,
            "source_grid_height" to source.height,
            "grid_width" to target.width,
            "grid_height" to target.height,
            "source_candidate_cells" to source.candidateCells,
            "target_candidate_cells" to target.candidateCells,
            "same_grid_dimensions" to false
        )

    private fun compare(
        source: CandidateMask,
        target: CandidateMask
    ): Map<String, Any?> {
        var intersection = 0
        var union = 0
        var sourceX = 0L
        var sourceY = 0L
        var targetX = 0L
        var targetY = 0L

        for (y in 0 until source.height) {
            val sourceRow = source.rows[y]
            val targetRow = target.rows[y]
            for (x in 0 until source.width) {
                val sourceSet = sourceRow[x] == '1'
                val targetSet = targetRow[x] == '1'
                if (sourceSet) {
                    sourceX += x
                    sourceY += y
                }
                if (targetSet) {
                    targetX += x
                    targetY += y
                }
                if (sourceSet || targetSet) union++
                if (sourceSet && targetSet) intersection++
            }
        }

        val smallerCount = minOf(source.candidateCells, target.candidateCells)
        val largerCount = maxOf(source.candidateCells, target.candidateCells)
        val sumCount = source.candidateCells + target.candidateCells
        val sourceCenterX = sourceX.toDouble() / source.candidateCells
        val sourceCenterY = sourceY.toDouble() / source.candidateCells
        val targetCenterX = targetX.toDouble() / target.candidateCells
        val targetCenterY = targetY.toDouble() / target.candidateCells
        val centroidDistance = hypot(
            (sourceCenterX - targetCenterX) / source.width,
            (sourceCenterY - targetCenterY) / source.height
        )

        return baseResult(
            status = "geometry_overlap_computed",
            reason = "DIRECT_UNALIGNED_GRID_OVERLAP",
            sourceFrame = source.frameName,
            targetFrame = target.frameName
        ) + mapOf(
            "grid_width" to source.width,
            "grid_height" to source.height,
            "same_grid_dimensions" to true,
            "source_candidate_cells" to source.candidateCells,
            "target_candidate_cells" to target.candidateCells,
            "intersection_cells" to intersection,
            "union_cells" to union,
            "symmetric_difference_cells" to (union - intersection),
            "iou" to (intersection.toDouble() / union.toDouble()),
            "smaller_mask_containment" to (intersection.toDouble() / smallerCount.toDouble()),
            "dice_coefficient" to (2.0 * intersection / sumCount.toDouble()),
            "area_ratio" to (smallerCount.toDouble() / largerCount.toDouble()),
            "centroid_distance_normalized" to centroidDistance
        )
    }

    private fun unavailable(
        reason: String,
        sourceFrame: String?,
        targetFrame: String
    ): Map<String, Any?> =
        baseResult(
            status = "geometry_overlap_unavailable",
            reason = reason,
            sourceFrame = sourceFrame ?: "",
            targetFrame = targetFrame
        )

    private fun baseResult(
        status: String,
        reason: String,
        sourceFrame: String,
        targetFrame: String
    ): Map<String, Any?> = mapOf(
        "status" to status,
        "reason" to reason,
        "source_frame" to sourceFrame,
        "target_frame" to targetFrame,
        "coordinate_space" to "NORMALIZED_MINIMAP_VIEWPORT_GRID",
        "alignment" to "DIRECT_GRID_NO_WARP",
        "transform_applied" to false,
        "diagnostic_only" to true,
        "registration_decision" to "NONE",
        "world_map_ready" to false,
        "world_map_merge_allowed" to false
    )
}
