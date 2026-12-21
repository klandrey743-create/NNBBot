package com.nbbot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MinimapRegistrationQualityGateTest {
    private fun evidence(
        inliers: Int = 80,
        ratio: Double = 0.65,
        error: Double = 1.4,
        scale: Double = 1.0,
        rotation: Double = 0.5,
        dx: Double = 12.0,
        dy: Double = -8.0,
        sameMode: Boolean = true,
        modeEvidenceAvailable: Boolean = true,
        width: Int = 259,
        height: Int = 258,
        gridCells: Int = 8,
        gridColumns: Int = 3,
        gridRows: Int = 3
    ) = MinimapRegistrationEvidence(
        viewportWidth = width,
        viewportHeight = height,
        inlierCount = inliers,
        inlierRatio = ratio,
        medianReprojectionErrorPx = error,
        scale = scale,
        rotationDegrees = rotation,
        translationXpx = dx,
        translationYpx = dy,
        sameDisplayMode = sameMode,
        displayModeEvidenceAvailable = modeEvidenceAvailable,
        inlierGridCellCount = gridCells,
        inlierGridColumnCount = gridColumns,
        inlierGridRowCount = gridRows
    )

    @Test fun acceptsStrongPairwiseEvidenceForDiagnosticsOnly() {
        val result = MinimapRegistrationQualityGate.evaluate(evidence())
        assertTrue(result.acceptedForDiagnostics)
        assertFalse(result.worldMapMergeAllowed)
    }

    @Test fun rejectsUnverifiedDisplayModeEvidence() {
        assertEquals("DISPLAY_MODE_UNVERIFIED",
            MinimapRegistrationQualityGate.evaluate(evidence(modeEvidenceAvailable = false)).reason)
    }

    @Test fun rejectsDisplayModeTransitionsWhenEvidenceExists() {
        assertEquals("DISPLAY_MODE_CHANGED",
            MinimapRegistrationQualityGate.evaluate(evidence(sameMode = false, modeEvidenceAvailable = true)).reason)
    }

    @Test fun rejectsTooFewInliersEvenWhenRatioIsHigh() {
        assertEquals("TOO_FEW_INLIERS",
            MinimapRegistrationQualityGate.evaluate(evidence(inliers = 24)).reason)
    }

    @Test fun rejectsSpatiallyConcentratedInliers() {
        assertEquals("INLIERS_SPATIALLY_CONCENTRATED",
            MinimapRegistrationQualityGate.evaluate(evidence(gridCells = 3)).reason)
        assertEquals("INLIERS_SPATIALLY_CONCENTRATED",
            MinimapRegistrationQualityGate.evaluate(evidence(gridColumns = 1)).reason)
        assertEquals("INLIERS_SPATIALLY_CONCENTRATED",
            MinimapRegistrationQualityGate.evaluate(evidence(gridRows = 1)).reason)
    }

    @Test fun rejectsNegativeSpatialCoverageMetrics() {
        assertEquals("INVALID_INLIER_SPATIAL_COVERAGE",
            MinimapRegistrationQualityGate.evaluate(evidence(gridCells = -1)).reason)
    }


    @Test fun rejectsSpatialCoverageOutsideFourByFourGrid() {
        assertEquals("INVALID_INLIER_SPATIAL_COVERAGE",
            MinimapRegistrationQualityGate.evaluate(evidence(gridCells = 17)).reason)
        assertEquals("INVALID_INLIER_SPATIAL_COVERAGE",
            MinimapRegistrationQualityGate.evaluate(evidence(gridColumns = 5)).reason)
        assertEquals("INVALID_INLIER_SPATIAL_COVERAGE",
            MinimapRegistrationQualityGate.evaluate(evidence(gridRows = 5)).reason)
    }

    @Test fun rejectsWeakInlierRatio() {
        assertEquals("LOW_INLIER_RATIO",
            MinimapRegistrationQualityGate.evaluate(evidence(ratio = 0.29)).reason)
    }

    @Test fun rejectsLargeReprojectionError() {
        assertEquals("HIGH_REPROJECTION_ERROR",
            MinimapRegistrationQualityGate.evaluate(evidence(error = 3.51)).reason)
    }

    @Test fun allowsMeaningfulZoomButRejectsExtremeScale() {
        assertTrue(MinimapRegistrationQualityGate.evaluate(evidence(scale = 0.70)).acceptedForDiagnostics)
        assertEquals("SCALE_OUT_OF_RANGE",
            MinimapRegistrationQualityGate.evaluate(evidence(scale = 1.68)).reason)
    }

    @Test fun rejectsUnexpectedRotation() {
        assertEquals("ROTATION_OUT_OF_RANGE",
            MinimapRegistrationQualityGate.evaluate(evidence(rotation = 8.01)).reason)
    }

    @Test fun boundsTranslationRelativeToViewportSize() {
        assertTrue(MinimapRegistrationQualityGate.evaluate(evidence(dx = 100.0)).acceptedForDiagnostics)
        assertEquals("TRANSLATION_OUT_OF_RANGE",
            MinimapRegistrationQualityGate.evaluate(evidence(dx = 104.0)).reason)
    }

    @Test fun rejectsNonFiniteMetrics() {
        assertEquals("NON_FINITE_METRIC",
            MinimapRegistrationQualityGate.evaluate(evidence(ratio = Double.NaN)).reason)
    }

    @Test fun rejectsInvalidViewportDimensions() {
        assertEquals("INVALID_VIEWPORT_DIMENSIONS",
            MinimapRegistrationQualityGate.evaluate(evidence(width = 0)).reason)
    }
}
