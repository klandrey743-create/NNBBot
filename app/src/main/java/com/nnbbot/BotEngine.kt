package com.nbbot

enum class ScreenState { GREAT_HALL, DUNGEON_BRIEFING, LOADING_TRANSITION, DUNGEON_GAMEPLAY, COMBAT_VIEW, MINIMAP_OPEN, UNKNOWN }
enum class RunMode { ACTIVE, OBSERVE, RECOVERY, PAUSED, STOPPED }

data class BotSnapshot(
    val screen: ScreenState = ScreenState.UNKNOWN,
    val mode: RunMode = RunMode.OBSERVE,
    val confidence: Double = 0.0,
    val lastEvent: String = "initialized",
    val candidateFeatureCount: Int = 0,
    val mapObservations: Int = 0
)

/**
 * Conservative perception supervisor. A minimap overlay is not the same as a classified
 * gameplay screen. Until the full screen classifier exists, every other screen remains UNKNOWN.
 */
class BotEngine {
    @Volatile var snapshot: BotSnapshot = BotSnapshot()
        private set

    private val explorationMap = ExplorationMap()

    @Synchronized
    fun onFrame(analysis: Map<String, Any?>) {
        val presence = analysis["map_presence"] as? String
        val confidence = (analysis["map_presence_confidence"] as? Number)?.toDouble() ?: 0.0
        val confirmedMinimap = presence == MinimapPresence.PRESENT.name &&
            confidence >= MinimapPresenceClassifier.MIN_ACCEPT_CONFIDENCE &&
            analysis["status"] == "features_extracted"

        val features = if (confirmedMinimap) explorationMap.observe(analysis) else 0
        snapshot = BotSnapshot(
            screen = if (confirmedMinimap) ScreenState.MINIMAP_OPEN else ScreenState.UNKNOWN,
            mode = RunMode.OBSERVE,
            confidence = if (confirmedMinimap) confidence else 0.0,
            lastEvent = when {
                confirmedMinimap && features > 0 -> "minimap_features_observed"
                confirmedMinimap -> "minimap_confirmed_without_features"
                presence == MinimapPresence.ABSENT.name -> "minimap_not_present"
                else -> "minimap_presence_unverified"
            },
            candidateFeatureCount = features,
            mapObservations = explorationMap.observationCount
        )
        DiagnosticStore.event("engine_observation", mapOf(
            "screen_state" to snapshot.screen.name,
            "run_mode" to snapshot.mode.name,
            "confidence" to snapshot.confidence,
            "analysis_status" to (analysis["status"] ?: "missing"),
            "map_presence" to (presence ?: MinimapPresence.UNKNOWN.name),
            "map_presence_confidence" to confidence,
            "candidate_feature_count" to features,
            "map_observations" to snapshot.mapObservations,
            "map_summary" to explorationMap.summary()
        ))
    }

    fun mapSnapshot(): Map<String, Any> = explorationMap.summary()

    fun pause() {
        snapshot = snapshot.copy(mode = RunMode.PAUSED, lastEvent = "user_pause")
        DiagnosticStore.event("engine_paused")
    }
}

/** Spatial memory of features from confirmed minimap frames; not a registered world map. */
class ExplorationMap(private val gridSize: Int = 20) {
    private val visits = IntArray(gridSize * gridSize)
    private var observations = 0
    val observationCount: Int get() = observations

    @Synchronized
    fun observe(analysis: Map<String, Any?>): Int {
        val presence = analysis["map_presence"] as? String
        val confidence = (analysis["map_presence_confidence"] as? Number)?.toDouble() ?: 0.0
        if (analysis["status"] != "features_extracted" ||
            presence != MinimapPresence.PRESENT.name ||
            confidence < MinimapPresenceClassifier.MIN_ACCEPT_CONFIDENCE
        ) return 0

        observations++
        var count = 0
        listOf("red_components", "cyan_components", "yellow_components").forEach { key ->
            val components = analysis[key] as? List<*> ?: return@forEach
            components.forEach { item ->
                val feature = item as? Map<*, *> ?: return@forEach
                val x = (feature["x"] as? Number)?.toDouble() ?: return@forEach
                val y = (feature["y"] as? Number)?.toDouble() ?: return@forEach
                if (!x.isFinite() || !y.isFinite()) return@forEach
                val col = (x * gridSize).toInt().coerceIn(0, gridSize - 1)
                val row = (y * gridSize).toInt().coerceIn(0, gridSize - 1)
                visits[row * gridSize + col] = (visits[row * gridSize + col] + 1).coerceAtMost(100_000)
                count++
            }
        }
        return count
    }

    @Synchronized
    fun summary(): Map<String, Any> {
        val occupied = visits.indices.filter { visits[it] > 0 }
        return mapOf(
            "kind" to "unregistered_minimap_feature_frequency",
            "coordinate_space" to "frame_relative_minimap_crop",
            "world_map_ready" to false,
            "registration_status" to "NOT_IMPLEMENTED_AUTO_ZOOM_AND_FRAME_ALIGNMENT",
            "grid_size" to gridSize,
            "observations" to observations,
            "occupied_cells" to occupied.size,
            "total_feature_hits" to visits.sum(),
            "cells" to occupied.map { index ->
                mapOf("x" to index % gridSize, "y" to index / gridSize, "hits" to visits[index])
            }
        )
    }
}
