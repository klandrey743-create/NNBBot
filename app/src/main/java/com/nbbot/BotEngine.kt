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

/** Conservative perception supervisor. Gameplay actions remain disabled. */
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
        val newCells = if (confirmedMinimap) explorationMap.observe(analysis) else 0
        snapshot = BotSnapshot(
            screen = if (confirmedMinimap) ScreenState.MINIMAP_OPEN else ScreenState.UNKNOWN,
            mode = RunMode.OBSERVE,
            confidence = if (confirmedMinimap) confidence else 0.0,
            lastEvent = when {
                confirmedMinimap && newCells > 0 -> "minimap_geometry_updated"
                confirmedMinimap -> "minimap_confirmed_without_new_geometry"
                presence == MinimapPresence.ABSENT.name -> "minimap_not_present"
                else -> "minimap_presence_unverified"
            },
            candidateFeatureCount = newCells,
            mapObservations = explorationMap.observationCount
        )
        DiagnosticStore.event("engine_observation", mapOf(
            "screen_state" to snapshot.screen.name,
            "run_mode" to snapshot.mode.name,
            "confidence" to snapshot.confidence,
            "analysis_status" to (analysis["status"] ?: "missing"),
            "map_presence" to (presence ?: MinimapPresence.UNKNOWN.name),
            "map_presence_confidence" to confidence,
            "new_geometry_cells" to newCells,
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

/**
 * Persistent union of candidate floor cells in the fixed minimap viewport.
 * This is not yet a world-coordinate map: zoom/pan registration and semantic
 * walkability classification are deliberately not claimed.
 */
class ExplorationMap(private val gridSize: Int = MinimapGeometryExtractor.GRID_SIZE) {
    private val hits = IntArray(gridSize * gridSize)
    private val visibleNow = BooleanArray(gridSize * gridSize)
    private var observations = 0
    private var totalCandidateHits = 0
    val observationCount: Int get() = observations

    @Synchronized
    fun observe(analysis: Map<String, Any?>): Int {
        val presence = analysis["map_presence"] as? String
        val confidence = (analysis["map_presence_confidence"] as? Number)?.toDouble() ?: 0.0
        if (analysis["status"] != "features_extracted" ||
            presence != MinimapPresence.PRESENT.name ||
            confidence < MinimapPresenceClassifier.MIN_ACCEPT_CONFIDENCE
        ) return 0

        val geometry = analysis["geometry"] as? Map<*, *> ?: return 0
        if (geometry["status"] != "geometry_candidate_extracted") return 0
        val sourceRows = geometry["explored_mask_rows"] as? List<*> ?: return 0
        if (sourceRows.isEmpty()) return 0
        val exploredRows = sourceRows.map { it as? String ?: return 0 }
        val sourceHeight = exploredRows.size
        val sourceWidth = exploredRows.first().length
        if (sourceWidth == 0 || exploredRows.any { row ->
            row.length != sourceWidth || row.any { it != '0' && it != '1' }
        }) return 0

        val rawVisibleRows = geometry["visible_mask_rows"] as? List<*>
        val visibleRows = if (rawVisibleRows == null) {
            List(sourceHeight) { "0".repeat(sourceWidth) }
        } else {
            if (rawVisibleRows.size != sourceHeight) return 0
            rawVisibleRows.map { it as? String ?: return 0 }
        }
        if (visibleRows.any { row ->
            row.length != sourceWidth || row.any { it != '0' && it != '1' }
        }) return 0
        for (y in 0 until sourceHeight) {
            for (x in 0 until sourceWidth) {
                if (visibleRows[y][x] == '1' && exploredRows[y][x] != '1') return 0
            }
        }

        observations++
        visibleNow.fill(false)
        var newCells = 0
        for (sourceY in 0 until sourceHeight) {
            for (sourceX in 0 until sourceWidth) {
                val targetX = (sourceX * gridSize / sourceWidth).coerceIn(0, gridSize - 1)
                val targetY = (sourceY * gridSize / sourceHeight).coerceIn(0, gridSize - 1)
                val index = targetY * gridSize + targetX
                if (exploredRows[sourceY][sourceX] == '1') {
                    if (hits[index] == 0) newCells++
                    hits[index] = (hits[index] + 1).coerceAtMost(100_000)
                    totalCandidateHits++
                    if (visibleRows[sourceY][sourceX] == '1') visibleNow[index] = true
                }
            }
        }
        return newCells
    }

    @Synchronized
    fun summary(): Map<String, Any> {
        val occupied = hits.indices.count { hits[it] > 0 }
        val rows = (0 until gridSize).map { y ->
            buildString(gridSize) {
                for (x in 0 until gridSize) append(if (hits[y * gridSize + x] > 0) '1' else '0')
            }
        }
        val states = (0 until gridSize).map { y ->
            buildString(gridSize) {
                for (x in 0 until gridSize) {
                    val index = y * gridSize + x
                    append(when {
                        visibleNow[index] -> 'V'
                        hits[index] > 0 -> 'E'
                        else -> 'U'
                    })
                }
            }
        }
        return mapOf(
            "kind" to "persistent_fixed_viewport_minimap_candidate",
            "coordinate_space" to "normalized_minimap_viewport",
            "world_map_ready" to false,
            "registration_status" to "FIXED_VIEWPORT_ONLY_AUTO_ZOOM_NOT_REGISTERED",
            "merge_policy" to "UNION_CANDIDATE_CELLS_FIXED_VIEWPORT_APPROXIMATE",
            "semantic_result" to "BRIGHTNESS_HEURISTIC_UNVERIFIED",
            "grid_size" to gridSize,
            "observations" to observations,
            "occupied_cells" to occupied,
            "visible_cells" to visibleNow.count { it },
            "total_candidate_hits" to totalCandidateHits,
            "mask_rows" to rows,
            "state_rows" to states
        )
    }
}
