package com.nbbot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MinimapRegistrationSessionAuditTest {
    @Test fun summarizesStatusesReasonsAndAcceptedTransformMetrics() {
        val frames = listOf(
            mapOf<String, Any?>("status" to "registration_candidate", "reason" to "QUALITY_GATE_PASSED", "accepted_for_diagnostics" to true, "inlier_count" to 40, "inlier_ratio" to 0.8, "scale" to 1.02, "inlier_grid_cell_count" to 6),
            mapOf<String, Any?>("status" to "registration_candidate", "reason" to "QUALITY_GATE_PASSED", "accepted_for_diagnostics" to true, "inlier_count" to 20, "inlier_ratio" to 0.5, "scale" to 0.98, "inlier_grid_cell_count" to 4),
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

    @Test fun summarizesIndependentAnchorComparisonAvailabilityAndErrors() {
        val frames = listOf(
            mapOf<String, Any?>(
                "status" to "registration_candidate",
                "anchor_chain_audit" to mapOf(
                    "status" to "chain_continues",
                    "direct_comparison" to mapOf(
                        "status" to "comparison_available",
                        "rms_disagreement_px" to 2.0,
                        "max_disagreement_px" to 4.0,
                        "scale_delta" to 0.01,
                        "rotation_delta_degrees" to 0.5
                    )
                )
            ),
            mapOf<String, Any?>(
                "status" to "registration_candidate",
                "anchor_chain_audit" to mapOf(
                    "status" to "chain_continues",
                    "direct_comparison" to mapOf(
                        "status" to "comparison_unavailable",
                        "reason" to "DIRECT_ANCHOR_REGISTRATION_UNAVAILABLE"
                    )
                )
            ),
            mapOf<String, Any?>(
                "status" to "registration_candidate",
                "anchor_chain_audit" to mapOf(
                    "status" to "chain_reanchored",
                    "direct_comparison" to mapOf(
                        "status" to "comparison_unavailable",
                        "reason" to "CHAIN_REANCHORED_AFTER_DISCONTINUITY"
                    )
                )
            )
        )
        val result = MinimapRegistrationSessionAudit.summarize(frames)
        val summary = result["anchor_chain_comparison_summary"] as Map<*, *>
        assertEquals(1, summary["comparison_available_count"])
        assertEquals(2, summary["comparison_unavailable_count"])
        assertEquals(3, summary["frame_count_with_anchor_chain_audit"])
        assertEquals(1, (summary["chain_status_counts"] as Map<*, *>)["chain_reanchored"])
        assertEquals(true, summary["independent_anchor_comparison_available"])
        val metrics = summary["comparison_metric_summary"] as Map<*, *>
        val rms = metrics["rms_disagreement_px"] as Map<*, *>
        assertEquals(2.0, rms["median"])
        val chain = result["transform_chain_audit"] as Map<*, *>
        assertEquals(true, chain["independent_anchor_comparison_available"])
        assertEquals(false, summary["world_map_merge_allowed"])
        assertEquals(false, summary["world_map_ready"])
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
        val result = MinimapRegistrationSessionAudit.summarize(listOf(mapOf<String, Any?>(
            "status" to "registration_candidate", "accepted_for_diagnostics" to true, "scale" to Double.NaN
        )))
        val metrics = result["candidate_metric_summary"] as Map<*, *>
        assertFalse(metrics.containsKey("scale"))
    }

    @Test fun composesOnlyExactlyLinkedAcceptedEdges() {
        val audit = MinimapRegistrationSessionAudit.buildTransformChains(listOf(edge("f1", "f2", 10.0, 0.0), edge("f2", "f3", 0.0, 5.0)))
        assertEquals(1, audit["segment_count"])
        val segment = (audit["segments"] as List<*>).single() as Map<*, *>
        assertEquals(2, segment["edge_count"])
        assertEquals("f1", segment["start_frame"])
        assertEquals("f3", segment["end_frame"])
        val matrix = segment["composed_transform_2x3"] as List<*>
        assertEquals(listOf(1.0, 0.0, 10.0), matrix[0])
        assertEquals(listOf(0.0, 1.0, 5.0), matrix[1])
        assertFalse(audit["world_map_merge_allowed"] as Boolean)
        assertFalse(audit["world_map_ready"] as Boolean)
    }

    @Test fun rejectedEdgeBreaksChainAndNeverBridgesGap() {
        val audit = MinimapRegistrationSessionAudit.buildTransformChains(listOf(
            edge("f1", "f2", 3.0, 0.0),
            mapOf("source_frame" to "f2", "target_frame" to "f3", "status" to "registration_rejected", "accepted_for_diagnostics" to false),
            edge("f3", "f4", 0.0, 4.0)
        ))
        assertEquals(2, audit["segment_count"])
    }

    @Test fun unlinkedFramesStartANewSegment() {
        val audit = MinimapRegistrationSessionAudit.buildTransformChains(listOf(edge("f1", "f2", 1.0, 0.0), edge("f9", "f10", 0.0, 2.0)))
        assertEquals(2, audit["segment_count"])
    }

    @Test fun malformedTransformIsIgnoredAndBreaksChain() {
        val audit = MinimapRegistrationSessionAudit.buildTransformChains(listOf(
            edge("f1", "f2", 1.0, 0.0),
            mapOf("source_frame" to "f2", "target_frame" to "f3", "status" to "registration_candidate", "accepted_for_diagnostics" to true,
                "transform_2x3" to listOf(listOf(Double.NaN, 0.0, 0.0), listOf(0.0, 1.0, 0.0))),
            edge("f3", "f4", 0.0, 2.0)
        ))
        assertEquals(2, audit["segment_count"])
    }

    private fun edge(source: String, target: String, tx: Double, ty: Double) = mapOf<String, Any?>(
        "source_frame" to source, "target_frame" to target, "status" to "registration_candidate",
        "accepted_for_diagnostics" to true,
        "transform_2x3" to listOf(listOf(1.0, 0.0, tx), listOf(0.0, 1.0, ty))
    )
}
