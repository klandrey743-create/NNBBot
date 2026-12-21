package com.nbbot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MinimapViewportMotionClassifierTest {
    private fun evidence(
        scale: Double = 1.0,
        tx: Double = 0.0,
        ty: Double = 0.0,
        rotation: Double = 0.0,
        inliers: Int = 80,
        ratio: Double = 0.8,
        error: Double = 1.2
    ) = mapOf<String, Any?>(
        "inlier_count" to inliers,
        "inlier_ratio" to ratio,
        "median_reprojection_error_px" to error,
        "scale" to scale,
        "translation_x_px" to tx,
        "translation_y_px" to ty,
        "rotation_degrees" to rotation
    )

    @Test fun stableTransformIsReportedAsStable() {
        val result = MinimapViewportMotionClassifier.classify(evidence(), 239, 206)
        assertEquals(MinimapViewportMotionStatus.STABLE_VIEWPORT, result.status)
        assertTrue(result.evidenceAvailable)
    }

    @Test fun scaleChangeIsReportedAsZoom() {
        val result = MinimapViewportMotionClassifier.classify(evidence(scale = 1.12), 239, 206)
        assertEquals(MinimapViewportMotionStatus.ZOOM_DETECTED, result.status)
    }

    @Test fun translationIsReportedAsPan() {
        val result = MinimapViewportMotionClassifier.classify(evidence(tx = 22.0), 239, 206)
        assertEquals(MinimapViewportMotionStatus.PAN_DETECTED, result.status)
    }

    @Test fun weakFeatureEvidenceFailsClosed() {
        val result = MinimapViewportMotionClassifier.classify(evidence(inliers = 4), 239, 206)
        assertEquals(MinimapViewportMotionStatus.UNKNOWN, result.status)
        assertFalse(result.evidenceAvailable)
    }

    @Test fun missingTransformFailsClosed() {
        val result = MinimapViewportMotionClassifier.classify(mapOf("status" to "registration_warmup"), 239, 206)
        assertEquals(MinimapViewportMotionStatus.UNKNOWN, result.status)
    }
}
