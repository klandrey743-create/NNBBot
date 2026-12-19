package com.nbbbot

enum class ScreenState { GREAT_HALL, DUNGEON_BRIEFING, LOADING_TRANSITION, DUNGEON_GAMEPLAY, COMBAT_VIEW, UNKNOWN }
enum class RunMode { ACTIVE, OBSERVE, RECOVERY, PAUSED, STOPPED }

data class BotSnapshot(
    val screen: ScreenState = ScreenState.UNKNOWN,
    val mode: RunMode = RunMode.OBSERVE,
    val confidence: Double = 0.0,
    val lastEvent: String = "initialized"
)

/**
 * Supervisory shell. Perception currently supplies candidate measurements only;
 * no gameplay action is permitted until a validated classifier and planner exist.
 */
class BotEngine {
    @Volatile var snapshot: BotSnapshot = BotSnapshot()
        private set

    fun onFrame(analysis: Map<String, Any?>) {
        snapshot = BotSnapshot(
            screen = ScreenState.UNKNOWN,
            mode = RunMode.OBSERVE,
            confidence = 0.0,
            lastEvent = "unverified_perception"
        )
        DiagnosticStore.event("engine_observation", mapOf(
            "screen_state" to snapshot.screen.name,
            "run_mode" to snapshot.mode.name,
            "confidence" to snapshot.confidence,
            "analysis_status" to (analysis["status"] ?: "missing")
        ))
    }

    fun pause() {
        snapshot = snapshot.copy(mode = RunMode.PAUSED, lastEvent = "user_pause")
        DiagnosticStore.event("engine_paused")
    }
}
