package com.nbbot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MinimapRegistrationSessionAuditTest {
    @Test fun summarizesStatusesReasonsAndAcceptedTransformMetrics() {
        val frames = listOf(
            mapOf<String, Any?>(
                "status" to "registration_candidate", "reason" to "QUALITY_GATE_PASSED",
                "accepted_for_diagnostics" to true, "inlier_count" to 40,
                "inlier_ratio" to 0.8, "scale" to 1.02, "inlier_grid_cell_count" to 6
            ),
            mapOf<String, Any?>(
                "status" to "registration_candidate", "reason" to "QUALITY_GATE_PASSED",
                "accepted_for_diagnostics" to true, "inlier_count" to 20,
                "inlier_ratio" to 0.5, "scale" to 0.98, "inlier_grid_cell_count" to 4
            ),
            mapOf<String, Any?>("status" to "registration_rejected", "reason" to "TOO_FEW_INLIERS"),
            mapOf<String, Any?>("status" to "registration_warmup", "reason" to "FIRST_CONFIRMED_FRAME")
        )

        val result = MinimapRegistrationSessionAudit.summarize(frames)
        assertEquals(4, result["frame_registration_count"])
        assertEquals(2, result["candidate_count"])
        assertEquals(1, result["rejected_count"])
        val statuses = result["status_counts"] as Map<*, *>
        assertEquals(2, statuses["registration_candidate"])
        assertEquals(1, statuses["registration_rejected"])
        val reasons = result["reason_counts"] as Map<*, *>
        assertEquals(2, reasons["QUALITY_GATE_PASSED"])
        val metrics = result["candidate_metric_summary"] as Map<*, *>
        val scale = metrics["scale"] as Map<*, *>
        assertEquals(0.98, scale["min"])
        assertEquals(1.0, scale["median"])
        assertEquals(1.02, scale["max"])
        assertEquals(false, result["world_map_merge_allowed"])
        assertEquals(false, result["world_map_ready"])
    }

    @Test fun emptySessionProducesExplicitZeroCountsAndSafeFlags() {
        val result = MinimapRegistrationSessionAudit.summarize(emptyList())
        assertEquals(0, result["frame_registration_count"])
        assertEquals(0, result["candidate_count"])
        assertEquals(0, result["rejected_count"])
        assertTrue((result["status_counts"] as Map<*, *>).isEmpty())
        assertFalse(result["world_map_merge_allowed"] as Boolean)
    }

    @Test fun ignoresNonFiniteMetricValues() {
        val result = MinimapRegistrationSessionAudit.summarize(
            listOf(mapOf<String, Any?>(
                "status" to "registration_candidate",
                "accepted_for_diagnostics" to true,
                "scale" to Double.NaN
            ))
        )
        val metrics = result["candidate_metric_summary"] as Map<*, *>
        assertFalse(metrics.containsKey("scale"))
    }
}
