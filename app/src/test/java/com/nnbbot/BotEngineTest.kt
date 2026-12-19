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
