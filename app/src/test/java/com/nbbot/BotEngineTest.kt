package com.nbbot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class BotEngineTest {
    private fun confirmedGeometryFrame() = mapOf(
        "status" to "features_extracted",
        "map_presence" to MinimapPresence.PRESENT.name,
        "map_presence_confidence" to 0.92,
        "geometry" to mapOf(
            "status" to "geometry_candidate_extracted",
            "explored_mask_rows" to listOf("1100", "1100", "0000", "0000")
        )
    )

    @Test fun unknownPerceptionNeverEnablesGameplayActions() {
        val engine = BotEngine()
        engine.onFrame(mapOf("status" to "candidate_masks_created"))
        assertEquals(ScreenState.UNKNOWN, engine.snapshot.screen)
        assertEquals(RunMode.OBSERVE, engine.snapshot.mode)
        assertEquals(0.0, engine.snapshot.confidence, 0.0)
    }

    @Test fun onlyConfirmedMinimapWithGeometryUpdatesPersistentMap() {
        val engine = BotEngine()
        engine.onFrame(confirmedGeometryFrame())
        assertEquals(ScreenState.MINIMAP_OPEN, engine.snapshot.screen)
        assertEquals(RunMode.OBSERVE, engine.snapshot.mode)
        assertEquals(0.92, engine.snapshot.confidence, 0.0001)
        assertEquals(4, engine.snapshot.candidateFeatureCount)
        assertEquals(1, engine.snapshot.mapObservations)
        assertEquals(4, engine.mapSnapshot()["candidate_cells"])
    }

    @Test fun colourFeaturesWithoutGeometryDoNotUpdateMapMemory() {
        val engine = BotEngine()
        engine.onFrame(mapOf(
            "status" to "features_extracted",
            "map_presence" to MinimapPresence.PRESENT.name,
            "map_presence_confidence" to 0.92,
            "cyan_components" to listOf(mapOf("x" to 0.5, "y" to 0.5))
        ))
        assertEquals(ScreenState.MINIMAP_OPEN, engine.snapshot.screen)
        assertEquals(0, engine.snapshot.candidateFeatureCount)
        assertEquals(0, engine.snapshot.mapObservations)
        assertEquals(0, engine.mapSnapshot()["candidate_cells"])
    }

    @Test fun featuresFromOtherScreensDoNotReachMapMemory() {
        val engine = BotEngine()
        engine.onFrame(mapOf(
            "status" to "features_extracted",
            "map_presence" to MinimapPresence.ABSENT.name,
            "map_presence_confidence" to 0.90,
            "yellow_components" to listOf(mapOf("x" to 0.5, "y" to 0.5))
        ))
        assertEquals(ScreenState.UNKNOWN, engine.snapshot.screen)
        assertEquals(0, engine.snapshot.candidateFeatureCount)
        assertEquals(0, engine.snapshot.mapObservations)
        assertEquals(0, engine.mapSnapshot()["candidate_cells"])
    }

    @Test fun spatialMemoryIsNotMistakenForWorldMapBeforeRegistration() {
        val summary = BotEngine().mapSnapshot()
        assertEquals(false, summary["world_map_ready"])
        assertEquals(false, summary["world_map_merge_allowed"])
        assertEquals("GEOMETRY_CANDIDATE_NOT_VERIFIED_WALKABLE_OR_OCCUPIED", summary["semantic_result"])
        assertEquals("SINGLE_FRAME_ONLY_PAN_ZOOM_NOT_REGISTERED", summary["registration_status"])
        assertFalse(summary["world_map_ready"] as Boolean)
        assertFalse(summary["world_map_merge_allowed"] as Boolean)
        assertFalse(summary.containsKey("occupied_cells"))
        assertEquals("GEOMETRY_CANDIDATE_NOT_VERIFIED_WALKABLE_OR_OCCUPIED", summary["semantic_result"])
    }

    @Test fun pauseIsExplicitAndSafe() {
        val engine = BotEngine()
        engine.pause()
        assertEquals(RunMode.PAUSED, engine.snapshot.mode)
    }
}
