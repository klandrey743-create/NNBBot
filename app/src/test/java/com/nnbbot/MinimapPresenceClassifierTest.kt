package com.nbbot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MinimapPresenceClassifierTest {
    @Test fun recognizesMapFrameFromRealRecordingAtSecondTen() {
        // Fractions measured from the 2026-12-18 recording and its calibrated minimap ROI.
        val realMapFrame = MinimapPresenceFeatures(0.303, 0.407, 0.303)
        val result = MinimapPresenceClassifier.classify(realMapFrame)
        assertEquals(MinimapPresence.PRESENT, result.presence)
        assertTrue(result.confidence >= MinimapPresenceClassifier.MIN_ACCEPT_CONFIDENCE)
    }

    @Test fun rejectsInventoryFrameFromRealRecordingAtSecondFourteen() {
        // Inventory cards create gold pixels and a bright right edge, but lack compass/left rail.
        val realInventoryFrame = MinimapPresenceFeatures(0.0, 0.053, 0.542)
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

    @Test fun missingOrInvalidMeasurementsFailClosed() {
        assertEquals(MinimapPresence.UNKNOWN, MinimapPresenceClassifier.classify(null).presence)
        assertEquals(
            MinimapPresence.UNKNOWN,
            MinimapPresenceClassifier.classify(MinimapPresenceFeatures(Double.NaN, 0.4, 0.4)).presence
        )
    }
}
