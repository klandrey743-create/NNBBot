package com.nbbot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MinimapViewportContentClassifierTest {
    private fun rectangle(left: Int, top: Int, width: Int, height: Int): List<String> =
        List(48) { y ->
            buildString {
                for (x in 0 until 48) {
                    append(if (x in left until left + width && y in top until top + height) '1' else '0')
                }
            }
        }

    @Test fun firstFrameEstablishesBaselineAndIdenticalGeometryIsStable() {
        MinimapViewportContentClassifier.reset()
        val first = MinimapViewportContentClassifier.observe(rectangle(8, 8, 20, 18))
        assertEquals(MinimapViewportContentStatus.UNKNOWN, first.status)
        assertFalse(first.evidenceAvailable)

        val second = MinimapViewportContentClassifier.observe(rectangle(8, 8, 20, 18))
        assertEquals(MinimapViewportContentStatus.STABLE_GEOMETRY_PATTERN, second.status)
        assertTrue(second.evidenceAvailable)
        assertEquals(1.0, second.intersectionOverUnion!!, 0.0001)
    }

    @Test fun translationIsRejectedAsChangedViewportGeometry() {
        MinimapViewportContentClassifier.reset()
        MinimapViewportContentClassifier.observe(rectangle(8, 8, 20, 18))
        val result = MinimapViewportContentClassifier.observe(rectangle(12, 8, 20, 18))
        assertEquals(MinimapViewportContentStatus.CHANGED_GEOMETRY_PATTERN, result.status)
        assertEquals("GEOMETRY_TRANSLATED", result.reason)
    }

    @Test fun extentChangeIsRejectedAsPossibleZoomOrViewportChange() {
        MinimapViewportContentClassifier.reset()
        MinimapViewportContentClassifier.observe(rectangle(8, 8, 20, 18))
        val result = MinimapViewportContentClassifier.observe(rectangle(8, 8, 15, 14))
        assertEquals(MinimapViewportContentStatus.CHANGED_GEOMETRY_PATTERN, result.status)
        assertEquals("GEOMETRY_EXTENT_CHANGED", result.reason)
    }

    @Test fun unrelatedGeometryPatternIsRejected() {
        MinimapViewportContentClassifier.reset()
        MinimapViewportContentClassifier.observe(rectangle(4, 4, 12, 12))
        val result = MinimapViewportContentClassifier.observe(rectangle(28, 28, 12, 12))
        assertEquals(MinimapViewportContentStatus.CHANGED_GEOMETRY_PATTERN, result.status)
        assertEquals("GEOMETRY_TRANSLATED", result.reason)
    }

    @Test fun invalidGeometryClearsBaselineFailClosed() {
        MinimapViewportContentClassifier.reset()
        MinimapViewportContentClassifier.observe(rectangle(8, 8, 20, 18))
        val invalid = MinimapViewportContentClassifier.observe(listOf("bad"))
        assertEquals(MinimapViewportContentStatus.UNKNOWN, invalid.status)
        assertFalse(invalid.evidenceAvailable)

        val afterReset = MinimapViewportContentClassifier.observe(rectangle(8, 8, 20, 18))
        assertEquals(MinimapViewportContentStatus.UNKNOWN, afterReset.status)
    }
}
