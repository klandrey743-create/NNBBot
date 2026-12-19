package com.nbbot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExplorationMapTest {
    @Test fun accumulatesFeatureCellsAcrossFrames() {
        val map = ExplorationMap(10)
        val frame = mapOf(
            "status" to "features_extracted",
            "cyan_components" to listOf(mapOf("x" to 0.25, "y" to 0.5)),
            "red_components" to listOf(mapOf("x" to 0.25, "y" to 0.5)),
            "yellow_components" to emptyList<Map<String, Any>>()
        )
        assertEquals(2, map.observe(frame))
        assertEquals(2, map.observe(frame))
        val summary = map.summary()
        assertEquals(2, summary["observations"])
        assertEquals(1, summary["occupied_cells"])
        assertEquals(4, summary["total_feature_hits"])
    }

    @Test fun ignoresUnverifiedOrInvalidMeasurements() {
        val map = ExplorationMap()
        assertEquals(0, map.observe(mapOf("status" to "opencv_unavailable")))
        assertEquals(0, map.observe(mapOf(
            "status" to "features_extracted",
            "cyan_components" to listOf(mapOf("x" to Double.NaN, "y" to 0.5))
        )))
        assertEquals(1, map.observationCount)
        assertTrue((map.summary()["occupied_cells"] as Int) == 0)
    }
}
