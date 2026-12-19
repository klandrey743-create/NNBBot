package com.nbbot

import org.junit.Assert.assertEquals
import org.junit.Test

class BotEngineTest {
    @Test fun unknownPerceptionNeverEnablesGameplayActions() {
        val engine = BotEngine()
        engine.onFrame(mapOf("status" to "candidate_masks_created"))
        assertEquals(ScreenState.UNKNOWN, engine.snapshot.screen)
        assertEquals(RunMode.OBSERVE, engine.snapshot.mode)
        assertEquals(0.0, engine.snapshot.confidence, 0.0)
    }

    @Test fun onlyConfirmedMinimapIsExposedAsMinimapOpen() {
        val engine = BotEngine()
        engine.onFrame(mapOf(
            "status" to "features_extracted",
            "map_presence" to MinimapPresence.PRESENT.name,
            "map_presence_confidence" to 0.92,
            "cyan_components" to listOf(mapOf("x" to 0.5, "y" to 0.5))
        ))
        assertEquals(ScreenState.MINIMAP_OPEN, engine.snapshot.screen)
        assertEquals(RunMode.OBSERVE, engine.snapshot.mode)
        assertEquals(0.92, engine.snapshot.confidence, 0.0001)
        assertEquals(1, engine.snapshot.candidateFeatureCount)
    }

    @Test fun colourFeaturesFromInventoryDoNotReachMapMemory() {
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
        assertEquals(0, engine.mapSnapshot()["total_feature_hits"])
    }

    @Test fun spatialFrequencyIsNotMistakenForWorldMapBeforeRegistration() {
        val summary = BotEngine().mapSnapshot()
        assertEquals(false, summary["world_map_ready"])
        assertEquals("NOT_IMPLEMENTED_AUTO_ZOOM_AND_FRAME_ALIGNMENT", summary["registration_status"])
    }

    @Test fun pauseIsExplicitAndSafe() {
        val engine = BotEngine()
        engine.pause()
        assertEquals(RunMode.PAUSED, engine.snapshot.mode)
    }
}
