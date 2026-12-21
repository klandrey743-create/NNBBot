package com.nbbot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MinimapDisplayModeClassifierTest {
    private fun frame(
        compass: Double = 0.33,
        left: Double = 0.40,
        right: Double = 0.32,
        coverage: Double = 0.64
    ) = MinimapPresenceFeatures(compass, left, right, coverage)

    @Test fun firstFrameOnlyEstablishesBaselineAndSecondStableFrameMatchesChrome() {
        MinimapDisplayModeClassifier.reset()
        val first = MinimapDisplayModeClassifier.observe(315, 330, frame())
        assertEquals(MinimapDisplayModeStatus.UNKNOWN, first.status)
        assertFalse(first.evidenceAvailable)

        val second = MinimapDisplayModeClassifier.observe(315, 330, frame(
            compass = 0.35, left = 0.38, right = 0.34, coverage = 0.70
        ))
        assertEquals(MinimapDisplayModeStatus.VERIFIED_SAME_CHROME, second.status)
        assertTrue(second.evidenceAvailable)
        assertEquals("MINIMAP_FRAME_CHROME_ONLY_NOT_LEVEL_OR_ZOOM_IDENTITY", second.scope)
    }

    @Test fun changedFrameDimensionsAreReportedAndBecomeNewBaseline() {
        MinimapDisplayModeClassifier.reset()
        MinimapDisplayModeClassifier.observe(315, 330, frame())

        val changed = MinimapDisplayModeClassifier.observe(320, 330, frame())
        assertEquals(MinimapDisplayModeStatus.VERIFIED_CHANGED_CHROME, changed.status)
        assertEquals("FRAME_DIMENSIONS_CHANGED", changed.reason)

        val next = MinimapDisplayModeClassifier.observe(320, 330, frame())
        assertEquals(MinimapDisplayModeStatus.VERIFIED_SAME_CHROME, next.status)
    }

    @Test fun largeStructuralDeltaReportsChangedChrome() {
        MinimapDisplayModeClassifier.reset()
        MinimapDisplayModeClassifier.observe(315, 330, frame())

        val changed = MinimapDisplayModeClassifier.observe(
            315, 330, frame(compass = 0.50)
        )
        assertEquals(MinimapDisplayModeStatus.VERIFIED_CHANGED_CHROME, changed.status)
        assertEquals("FRAME_CHROME_SIGNATURE_CHANGED", changed.reason)
    }

    @Test fun missingOrInvalidFeaturesFailClosedAndClearBaseline() {
        MinimapDisplayModeClassifier.reset()
        MinimapDisplayModeClassifier.observe(315, 330, frame())

        val missing = MinimapDisplayModeClassifier.observe(315, 330, null)
        assertEquals(MinimapDisplayModeStatus.UNKNOWN, missing.status)
        assertFalse(missing.evidenceAvailable)

        val invalid = MinimapDisplayModeClassifier.observe(
            315, 330, frame(compass = Double.NaN)
        )
        assertEquals(MinimapDisplayModeStatus.UNKNOWN, invalid.status)

        val afterReset = MinimapDisplayModeClassifier.observe(315, 330, frame())
        assertEquals(MinimapDisplayModeStatus.UNKNOWN, afterReset.status)
    }

    @Test fun invalidDimensionsFailClosed() {
        MinimapDisplayModeClassifier.reset()
        val result = MinimapDisplayModeClassifier.observe(0, 330, frame())
        assertEquals(MinimapDisplayModeStatus.UNKNOWN, result.status)
        assertFalse(result.evidenceAvailable)
    }
}
