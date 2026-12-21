package com.nbbot

/**
 * Aggregates per-frame pairwise registration diagnostics for an entire capture session.
 * This is an audit/reporting utility only; it never authorizes map fusion or navigation.
 */
object MinimapRegistrationSessionAudit {
    private val numericFields = listOf(
        "inlier_count", "inlier_ratio", "median_reprojection_error_px",
        "scale", "rotation_degrees", "translation_x_px", "translation_y_px",
        "inlier_grid_cell_count", "inlier_grid_column_count", "inlier_grid_row_count"
    )

    fun summarize(frames: List<Map<String, Any?>>): Map<String, Any?> {
        val statusCounts = linkedMapOf<String, Int>()
        val reasonCounts = linkedMapOf<String, Int>()
        frames.forEach { frame ->
            val status = frame["status"]?.toString() ?: "missing_status"
            val reason = frame["reason"]?.toString() ?: "unspecified"
            statusCounts[status] = (statusCounts[status] ?: 0) + 1
            reasonCounts[reason] = (reasonCounts[reason] ?: 0) + 1
        }

        val candidates = frames.filter {
            it["status"]?.toString() == "registration_candidate" &&
                it["accepted_for_diagnostics"] == true
        }
        val rejected = frames.filter { it["status"]?.toString() == "registration_rejected" }
        val metricSummary = linkedMapOf<String, Any?>()
        numericFields.forEach { field ->
            val values = candidates.mapNotNull { (it[field] as? Number)?.toDouble() }
                .filter { it.isFinite() }
                .sorted()
            if (values.isNotEmpty()) {
                val middle = values.size / 2
                val median = if (values.size % 2 == 0) {
                    (values[middle - 1] + values[middle]) / 2.0
                } else values[middle]
                metricSummary[field] = mapOf(
                    "count" to values.size,
                    "min" to values.first(),
                    "median" to median,
                    "max" to values.last()
                )
            }
        }

        val chain = buildTransformChains(frames)
        val anchorComparisonSummary = summarizeAnchorComparisons(frames)
        return linkedMapOf(
            "schema_version" to 2,
            "scope" to "CONSECUTIVE_CONFIRMED_MINIMAP_FRAMES_ONLY",
            "frame_registration_count" to frames.size,
            "status_counts" to statusCounts,
            "reason_counts" to reasonCounts,
            "candidate_count" to candidates.size,
            "rejected_count" to rejected.size,
            "candidate_metric_summary" to metricSummary,
            "transform_chain_audit" to chain,
            "anchor_chain_comparison_summary" to anchorComparisonSummary,
            "world_map_merge_allowed" to false,
            "world_map_ready" to false,
            "note" to "Composed transforms describe only uninterrupted diagnostic registration chains. They are not independently verified global coordinates and do not establish map connectivity, walkability or navigation safety."
        )
    }

    private fun summarizeAnchorComparisons(frames: List<Map<String, Any?>>): Map<String, Any?> {
        val chainStatusCounts = linkedMapOf<String, Int>()
        val comparisonStatusCounts = linkedMapOf<String, Int>()
        val metricFields = listOf(
            "rms_disagreement_px", "max_disagreement_px", "scale_delta", "rotation_delta_degrees"
        )
        val metricValues = metricFields.associateWith { ArrayList<Double>() }

        frames.forEach { frame ->
            val chain = frame["anchor_chain_audit"] as? Map<*, *> ?: return@forEach
            val chainStatus = chain["status"]?.toString() ?: "missing_status"
            chainStatusCounts[chainStatus] = (chainStatusCounts[chainStatus] ?: 0) + 1
            val comparison = chain["direct_comparison"] as? Map<*, *> ?: return@forEach
            val comparisonStatus = comparison["status"]?.toString() ?: "missing_status"
            comparisonStatusCounts[comparisonStatus] = (comparisonStatusCounts[comparisonStatus] ?: 0) + 1
            if (comparisonStatus == "comparison_available") {
                metricFields.forEach { field ->
                    val value = (comparison[field] as? Number)?.toDouble()
                    if (value != null && value.isFinite()) metricValues.getValue(field).add(value)
                }
            }
        }

        val metricSummary = linkedMapOf<String, Any?>()
        metricValues.forEach { (field, values) ->
            if (values.isNotEmpty()) {
                values.sort()
                val middle = values.size / 2
                val median = if (values.size % 2 == 0) {
                    (values[middle - 1] + values[middle]) / 2.0
                } else values[middle]
                metricSummary[field] = mapOf(
                    "count" to values.size,
                    "min" to values.first(),
                    "median" to median,
                    "max" to values.last()
                )
            }
        }
        val availableCount = comparisonStatusCounts["comparison_available"] ?: 0
        val unavailableCount = comparisonStatusCounts["comparison_unavailable"] ?: 0
        return linkedMapOf(
            "frame_count_with_anchor_chain_audit" to chainStatusCounts.values.sum(),
            "chain_status_counts" to chainStatusCounts,
            "comparison_status_counts" to comparisonStatusCounts,
            "comparison_available_count" to availableCount,
            "comparison_unavailable_count" to unavailableCount,
            "comparison_metric_summary" to metricSummary,
            "independent_anchor_comparison_available" to (availableCount > 0),
            "world_map_merge_allowed" to false,
            "world_map_ready" to false
        )
    }

    /**
     * Compose consecutive source->target transforms only while frame names link exactly.
     * Any rejected/missing/malformed edge breaks the chain; no gap is bridged.
     */
    internal fun buildTransformChains(frames: List<Map<String, Any?>>): Map<String, Any?> {
        data class Matrix(val a: Double, val b: Double, val tx: Double, val c: Double, val d: Double, val ty: Double) {
            fun asList() = listOf(listOf(a, b, tx), listOf(c, d, ty))
        }
        fun parse(value: Any?): Matrix? {
            val rows = value as? List<*> ?: return null
            if (rows.size != 2) return null
            val first = rows[0] as? List<*> ?: return null
            val second = rows[1] as? List<*> ?: return null
            if (first.size != 3 || second.size != 3) return null
            val n = (first + second).map { (it as? Number)?.toDouble() ?: return null }
            if (n.any { !it.isFinite() }) return null
            return Matrix(n[0], n[1], n[2], n[3], n[4], n[5])
        }
        fun compose(first: Matrix, second: Matrix): Matrix = Matrix(
            second.a * first.a + second.b * first.c,
            second.a * first.b + second.b * first.d,
            second.a * first.tx + second.b * first.ty + second.tx,
            second.c * first.a + second.d * first.c,
            second.c * first.b + second.d * first.d,
            second.c * first.tx + second.d * first.ty + second.ty
        )

        val segments = ArrayList<Map<String, Any?>>()
        var startFrame = ""
        var lastTarget = ""
        var edgeCount = 0
        var accumulated: Matrix? = null

        fun finish() {
            val transform = accumulated ?: return
            segments.add(linkedMapOf(
                "start_frame" to startFrame,
                "end_frame" to lastTarget,
                "edge_count" to edgeCount,
                "composed_transform_2x3" to transform.asList()
            ))
        }

        frames.forEach { frame ->
            val accepted = frame["status"]?.toString() == "registration_candidate" &&
                frame["accepted_for_diagnostics"] == true
            val source = frame["source_frame"]?.toString().orEmpty()
            val target = frame["target_frame"]?.toString().orEmpty()
            val transform = parse(frame["transform_2x3"])
            if (!accepted || source.isBlank() || target.isBlank() || transform == null ||
                (accumulated != null && source != lastTarget)
            ) {
                finish()
                accumulated = null
                edgeCount = 0
                startFrame = ""
                lastTarget = ""
            }
            if (accepted && transform != null && source.isNotBlank() && target.isNotBlank()) {
                if (accumulated == null) {
                    startFrame = source
                    accumulated = transform
                    edgeCount = 1
                } else {
                    accumulated = compose(accumulated!!, transform)
                    edgeCount++
                }
                lastTarget = target
            }
        }
        finish()
        return linkedMapOf(
            "segment_count" to segments.size,
            "segments" to segments,
            "composition_direction" to "SOURCE_TO_TARGET",
            "gap_policy" to "RESET_CHAIN_ON_REJECTED_OR_UNLINKED_EDGE",
            "independent_anchor_comparison_available" to frames.any { frame ->
                val chain = frame["anchor_chain_audit"] as? Map<*, *>
                val comparison = chain?.get("direct_comparison") as? Map<*, *>
                comparison?.get("status")?.toString() == "comparison_available"
            },
            "world_map_merge_allowed" to false,
            "world_map_ready" to false
        )
    }
}
