package com.nbbot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MinimapTransformChainAuditTest {
    private fun close(expected: Double, actual: Double, tolerance: Double = 1e-6) {
        assertEquals(expected, actual, tolerance)
    }

    @Test fun identityCompositionPreservesTransform() {
        val transform = MinimapTransformChainAudit.Affine2x3(
            1.0, 0.0, 12.0,
            0.0, 1.0, -7.0
        )
        val result = MinimapTransformChainAudit.compose(
            MinimapTransformChainAudit.Affine2x3.IDENTITY,
            transform
        )
        close(12.0, result.m02)
        close(-7.0, result.m12)
        close(1.0, result.m00)
        close(1.0, result.m11)
    }

    @Test fun compositionAppliesFirstTransformThenSecond() {
        val first = MinimapTransformChainAudit.Affine2x3(
            1.0, 0.0, 10.0,
            0.0, 1.0, 0.0
        )
        val second = MinimapTransformChainAudit.Affine2x3(
            1.0, 0.0, 0.0,
            0.0, 1.0, 5.0
        )
        val composed = MinimapTransformChainAudit.compose(first, second)
        val point = composed.map(2.0, 3.0)
        close(12.0, point.x)
        close(8.0, point.y)
    }

    @Test fun compositionIncludesRotationAndScale() {
        val scale = MinimapTransformChainAudit.Affine2x3(
            2.0, 0.0, 0.0,
            0.0, 2.0, 0.0
        )
        val translate = MinimapTransformChainAudit.Affine2x3(
            1.0, 0.0, 3.0,
            0.0, 1.0, 4.0
        )
        val composed = MinimapTransformChainAudit.compose(scale, translate)
        val point = composed.map(1.0, 2.0)
        close(5.0, point.x)
        close(8.0, point.y)
    }

    @Test fun identicalTransformsHaveZeroDisagreementAndSafeFlags() {
        val transform = MinimapTransformChainAudit.Affine2x3(
            0.98, -0.1, 8.0,
            0.1, 0.98, -4.0
        )
        val result = MinimapTransformChainAudit.compare(transform, transform, 259, 258)
        close(0.0, result["rms_disagreement_px"] as Double)
        close(0.0, result["max_disagreement_px"] as Double)
        assertEquals(5, result["sample_count"])
        assertFalse(result["world_map_merge_allowed"] as Boolean)
        assertFalse(result["world_map_ready"] as Boolean)
    }

    @Test fun detectsDriftAcrossViewportRatherThanOnlyAtOrigin() {
        val direct = MinimapTransformChainAudit.Affine2x3.IDENTITY
        val composed = MinimapTransformChainAudit.Affine2x3(
            1.0, 0.0, 2.0,
            0.0, 1.0, 0.0
        )
        val result = MinimapTransformChainAudit.compare(direct, composed, 259, 258)
        close(2.0, result["rms_disagreement_px"] as Double)
        close(2.0, result["max_disagreement_px"] as Double)
        assertTrue((result["rms_disagreement_px"] as Double) > 0.0)
    }

    @Test fun rejectsInvalidViewportAndNonFiniteTransforms() {
        try {
            MinimapTransformChainAudit.compare(
                MinimapTransformChainAudit.Affine2x3.IDENTITY,
                MinimapTransformChainAudit.Affine2x3.IDENTITY,
                0, 258
            )
            throw AssertionError("Expected invalid viewport to be rejected")
        } catch (_: IllegalArgumentException) { }

        val invalid = MinimapTransformChainAudit.Affine2x3(
            Double.NaN, 0.0, 0.0,
            0.0, 1.0, 0.0
        )
        assertTrue(runCatching {
            MinimapTransformChainAudit.compose(invalid, MinimapTransformChainAudit.Affine2x3.IDENTITY)
        }.isFailure)
    }
}
