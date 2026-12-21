package com.nbbot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MinimapAnchorChainStateTest {
    private fun translation(x: Double, y: Double) =
        MinimapTransformChainAudit.Affine2x3(1.0, 0.0, x, 0.0, 1.0, y)

    @Test fun initializesAnchorWithIdentityTransform() {
        val state = MinimapAnchorChainState()
        val result = state.begin("frame-1", 259, 258)
        assertEquals("anchor_initialized", result["status"])
        assertEquals("frame-1", result["anchor_frame"])
        assertEquals(0, result["edge_count"])
    }

    @Test fun composesAcceptedEdgesInSourceToTargetOrder() {
        val state = MinimapAnchorChainState()
        state.begin("frame-1", 259, 258)
        state.acceptEdge("frame-1", "frame-2", translation(10.0, 0.0), 259, 258)
        val result = state.acceptEdge("frame-2", "frame-3", translation(0.0, 5.0), 259, 258)
        assertEquals("frame-3", result["last_frame"])
        assertEquals(2, result["edge_count"])
        @Suppress("UNCHECKED_CAST")
        val matrix = result["anchor_to_last_transform_2x3"] as List<List<Double>>
        assertEquals(10.0, matrix[0][2], 1e-9)
        assertEquals(5.0, matrix[1][2], 1e-9)
    }

    @Test fun unavailableDirectComparisonDoesNotBreakSequentialChain() {
        val state = MinimapAnchorChainState()
        state.begin("frame-1", 259, 258)
        val result = state.acceptEdge(
            "frame-1", "frame-2", translation(4.0, 0.0), 259, 258,
            directAnchorToCurrent = null
        )
        assertEquals("chain_continues", result["status"])
        @Suppress("UNCHECKED_CAST")
        val comparison = result["direct_comparison"] as Map<String, Any?>
        assertEquals("comparison_unavailable", comparison["status"])
        assertEquals("frame-2", result["last_frame"])
        assertEquals(1, result["edge_count"])
    }

    @Test fun directTransformIsComparedAgainstComposedChain() {
        val state = MinimapAnchorChainState()
        state.begin("frame-1", 259, 258)
        val result = state.acceptEdge(
            "frame-1", "frame-2", translation(4.0, -2.0), 259, 258,
            directAnchorToCurrent = translation(4.0, -2.0)
        )
        @Suppress("UNCHECKED_CAST")
        val comparison = result["direct_comparison"] as Map<String, Any?>
        assertEquals("comparison_available", comparison["status"])
        assertEquals(0.0, comparison["rms_disagreement_px"] as Double, 1e-9)
    }

    @Test fun discontinuousEdgeTerminatesChainWithoutBridgingGap() {
        val state = MinimapAnchorChainState()
        state.begin("frame-1", 259, 258)
        state.acceptEdge("frame-1", "frame-2", translation(1.0, 0.0), 259, 258)
        val result = state.acceptEdge("frame-9", "frame-10", translation(1.0, 0.0), 259, 258)
        assertEquals("chain_unavailable", result["status"])
        assertEquals("DISCONTINUOUS_OR_INVALID_EDGE", result["reason"])
        assertFalse(result["world_map_ready"] as Boolean)
    }

    @Test fun dimensionChangeTerminatesChain() {
        val state = MinimapAnchorChainState()
        state.begin("frame-1", 259, 258)
        val result = state.acceptEdge("frame-1", "frame-2", translation(1.0, 0.0), 300, 258)
        assertEquals("VIEWPORT_DIMENSIONS_CHANGED", result["reason"])
    }

    @Test fun resetRequiresNewAnchor() {
        val state = MinimapAnchorChainState()
        state.begin("frame-1", 259, 258)
        state.reset()
        val result = state.acceptEdge("frame-1", "frame-2", translation(1.0, 0.0), 259, 258)
        assertEquals("CHAIN_NOT_INITIALIZED", result["reason"])
        assertTrue(result.containsKey("world_map_merge_allowed"))
    }
}
