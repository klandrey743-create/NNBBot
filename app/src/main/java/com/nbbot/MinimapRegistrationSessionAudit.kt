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

        return linkedMapOf(
            "schema_version" to 1,
            "scope" to "CONSECUTIVE_CONFIRMED_MINIMAP_FRAMES_ONLY",
            "frame_registration_count" to frames.size,
            "status_counts" to statusCounts,
            "reason_counts" to reasonCounts,
            "candidate_count" to candidates.size,
            "rejected_count" to rejected.size,
            "candidate_metric_summary" to metricSummary,
            "world_map_merge_allowed" to false,
            "world_map_ready" to false,
            "note" to "Pairwise transforms are diagnostic candidates only. Session statistics do not establish global coordinates, map connectivity, walkability or navigation safety."
        )
    }
}
