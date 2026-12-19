package com.nbbot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExplorationMapTest {
    private fun confirmedFrame() = mapOf(
        "status" to "features_extracted",
        "map_presence" to MinimapPresence.PRESENT.name,
        "map_presence_confidence" to 0.95,
        "cyan_components" to listOf(mapOf("x" to 0.25, "y" to 0.5)),
        "red_components" to listOf(mapOf("x" to 0.25, "y" to 0.5)),
        "yellow_components" to emptyList<Map<String, Any>>()
    )

    @Test fun accumulatesFeatureCellsOnlyFromConfirmedMinimapFrames() {
        val map = ExplorationMap(10)
        val frame = confirmedFrame()
        assertEquals(2, map.observe(frame))
        assertEquals(2, map.observe(frame))
        val summary = map.summary()
        assertEquals(2, summary["observations"])
        assertEquals(1, summary["occupied_cells"])
        assertEquals(4, summary["total_feature_hits"])
    }

    @Test fun ignoresFramesWithoutConfirmedMinimapEvenWhenColourFeaturesExist() {
        val map = ExplorationMap()
        val frame = confirmedFrame().toMutableMap()
        frame["map_presence"] = MinimapPresence.ABSENT.name
        assertEquals(0, map.observe(frame))
        frame["map_presence"] = MinimapPresence.UNKNOWN.name
        assertEquals(0, map.observe(frame))
        frame.remove("map_presence")
        assertEquals(0, map.observe(frame))
        assertEquals(0, map.observationCount)
        assertEquals(0, map.summary()["total_feature_hits"])
    }

    @Test fun ignoresLowConfidenceAndInvalidMeasurements() {
        val map = ExplorationMap()
        val lowConfidence = confirmedFrame().toMutableMap()
        lowConfidence["map_presence_confidence"] = 0.79
        assertEquals(0, map.observe(lowConfidence))
        val invalid = confirmedFrame().toMutableMap()
        invalid["red_components"] = emptyList<Map<String, Any>>()
        invalid["yellow_components"] = emptyList<Map<String, Any>>()
        invalid["cyan_components"] = listOf(mapOf("x" to Double.NaN, "y" to 0.5))
        assertEquals(0, map.observe(invalid))
        assertEquals(1, map.observationCount)
        assertTrue((map.summary()["occupied_cells"] as Int) == 0)
    }
}
