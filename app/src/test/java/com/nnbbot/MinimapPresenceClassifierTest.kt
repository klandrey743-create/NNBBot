package com.nbbot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MinimapPresenceClassifierTest {
    @Test fun recognizesMapFrameFromRealRecordingAtSecondTen() {
        // Fractions measured from the 2026-12-18 recording and its calibrated minimap ROI.
        val realMapFrame = MinimapPresenceFeatures(0.29, 0.40, 0.35)
        val result = MinimapPresenceClassifier.classify(realMapFrame)
        assertEquals(MinimapPresence.PRESENT, result.presence)
        assertTrue(result.confidence >= MinimapPresenceClassifier.MIN_ACCEPT_CONFIDENCE)
    }

    @Test fun rejectsInventoryFrameFromRealRecordingAtSecondFourteen() {
        // Inventory cards create gold pixels and a bright right edge, but lack compass/left rail.
        val realInventoryFrame = MinimapPresenceFeatures(0.0, 0.048, 0.541)
        val result = MinimapPresenceClassifier.classify(realInventoryFrame)
        assertEquals(MinimapPresence.ABSENT, result.presence)
        assertTrue(result.confidence >= MinimapPresenceClassifier.MIN_ACCEPT_CONFIDENCE)
    }

    @Test fun rejectsPartialMapAndRequiresAllThreeStructuralCues() {
        assertEquals(
            MinimapPresence.UNKNOWN,
            MinimapPresenceClassifier.classify(MinimapPresenceFeatures(0.30, 0.40, 0.03)).presence
        )
    }

    @Test fun rejectsGoldOverlayThatDoesNotFormAContinuousMinimapRail() {
        // At 75s the overlay contains enough gold pixels to mimic all three coarse cues,
        // but no row in the expected left rail has a strong continuous border.
        val overlayFrame = MinimapPresenceFeatures(0.36, 0.31, 0.33, 0.0)
        assertEquals(MinimapPresence.UNKNOWN, MinimapPresenceClassifier.classify(overlayFrame).presence)
    }

    @Test fun missingOrInvalidMeasurementsFailClosed() {
        assertEquals(MinimapPresence.UNKNOWN, MinimapPresenceClassifier.classify(null).presence)
        assertEquals(
            MinimapPresence.UNKNOWN,
            MinimapPresenceClassifier.classify(MinimapPresenceFeatures(Double.NaN, 0.4, 0.4)).presence
        )
    }
}
