package com.nbbot

/**
 * Tracks one uninterrupted sequence of accepted viewport-to-viewport transforms.
 * A missing direct anchor estimate is informational only: it never invalidates
 * an otherwise continuous sequential chain.
 */
internal class MinimapAnchorChainState {
    private var anchorFrame: String? = null
    private var lastFrame: String? = null
    private var anchorToLast = MinimapTransformChainAudit.Affine2x3.IDENTITY
    private var width = 0
    private var height = 0
    private var edgeCount = 0

    @Synchronized
    fun reset() {
        anchorFrame = null
        lastFrame = null
        anchorToLast = MinimapTransformChainAudit.Affine2x3.IDENTITY
        width = 0
        height = 0
        edgeCount = 0
    }

    @Synchronized
    fun begin(frame: String?, viewportWidth: Int, viewportHeight: Int): Map<String, Any?> {
        reset()
        if (frame.isNullOrBlank() || viewportWidth <= 0 || viewportHeight <= 0) {
            return unavailable("INVALID_ANCHOR_FRAME_OR_VIEWPORT")
        }
        anchorFrame = frame
        lastFrame = frame
        width = viewportWidth
        height = viewportHeight
        return snapshot("anchor_initialized")
    }

    @Synchronized
    fun acceptEdge(
        sourceFrame: String?,
        targetFrame: String?,
        transformSourceToTarget: MinimapTransformChainAudit.Affine2x3,
        viewportWidth: Int,
        viewportHeight: Int,
        directAnchorToCurrent: MinimapTransformChainAudit.Affine2x3? = null
    ): Map<String, Any?> {
        if (anchorFrame == null || lastFrame == null) {
            return reanchor(targetFrame, viewportWidth, viewportHeight, "CHAIN_NOT_INITIALIZED")
        }
        if (sourceFrame.isNullOrBlank() || targetFrame.isNullOrBlank() ||
            sourceFrame != lastFrame || sourceFrame == targetFrame
        ) {
            return reanchor(targetFrame, viewportWidth, viewportHeight, "DISCONTINUOUS_OR_INVALID_EDGE")
        }
        if (viewportWidth != width || viewportHeight != height) {
            return reanchor(targetFrame, viewportWidth, viewportHeight, "VIEWPORT_DIMENSIONS_CHANGED")
        }
        if (!transformSourceToTarget.isFinite()) {
            return reanchor(targetFrame, viewportWidth, viewportHeight, "NON_FINITE_PAIRWISE_TRANSFORM")
        }

        val composed = MinimapTransformChainAudit.compose(anchorToLast, transformSourceToTarget)
        if (!composed.isFinite()) {
            return reanchor(targetFrame, viewportWidth, viewportHeight, "NON_FINITE_COMPOSED_TRANSFORM")
        }
        anchorToLast = composed
        lastFrame = targetFrame
        edgeCount++

        val directComparison = if (directAnchorToCurrent == null) {
            mapOf(
                "status" to "comparison_unavailable",
                "reason" to "DIRECT_ANCHOR_REGISTRATION_UNAVAILABLE"
            )
        } else {
            try {
                MinimapTransformChainAudit.compare(
                    directAnchorToCurrent, anchorToLast, width, height
                ) + mapOf("status" to "comparison_available")
            } catch (_: IllegalArgumentException) {
                mapOf(
                    "status" to "comparison_unavailable",
                    "reason" to "INVALID_DIRECT_ANCHOR_TRANSFORM"
                )
            }
        }
        return snapshot("chain_continues") + mapOf(
            "direct_comparison" to directComparison
        )
    }

    private fun reanchor(
        frame: String?,
        viewportWidth: Int,
        viewportHeight: Int,
        reason: String
    ): Map<String, Any?> {
        val initialized = begin(frame, viewportWidth, viewportHeight)
        return if (initialized["status"] == "anchor_initialized") {
            initialized + mapOf(
                "status" to "chain_reanchored",
                "reason" to reason,
                "direct_comparison" to mapOf(
                    "status" to "comparison_unavailable",
                    "reason" to "CHAIN_REANCHORED",
                    "reanchor_reason" to reason
                )
            )
        } else {
            initialized + mapOf("reanchor_reason" to reason)
        }
    }

    private fun snapshot(status: String): Map<String, Any?> = mapOf(
        "status" to status,
        "anchor_frame" to (anchorFrame ?: ""),
        "last_frame" to (lastFrame ?: ""),
        "edge_count" to edgeCount,
        "anchor_to_last_transform_2x3" to listOf(
            listOf(anchorToLast.m00, anchorToLast.m01, anchorToLast.m02),
            listOf(anchorToLast.m10, anchorToLast.m11, anchorToLast.m12)
        ),
        "world_map_merge_allowed" to false,
        "world_map_ready" to false
    )

    private fun unavailable(reason: String) = mapOf(
        "status" to "chain_unavailable",
        "reason" to reason,
        "world_map_merge_allowed" to false,
        "world_map_ready" to false
    )
}
