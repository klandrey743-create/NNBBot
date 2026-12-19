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
        val currentGeometryCells = if (confirmedMinimap) explorationMap.observe(analysis) else 0
        snapshot = BotSnapshot(
            screen = if (confirmedMinimap) ScreenState.MINIMAP_OPEN else ScreenState.UNKNOWN,
            mode = RunMode.OBSERVE,
            confidence = if (confirmedMinimap) confidence else 0.0,
            lastEvent = when {
                confirmedMinimap && currentGeometryCells > 0 -> "minimap_geometry_snapshot_updated"
                confirmedMinimap -> "minimap_confirmed_with_empty_geometry"
                presence == MinimapPresence.ABSENT.name -> "minimap_not_present"
                else -> "minimap_presence_unverified"
            },
            candidateFeatureCount = currentGeometryCells,
            mapObservations = explorationMap.observationCount
        )
        DiagnosticStore.event("engine_observation", mapOf(
            "screen_state" to snapshot.screen.name,
            "run_mode" to snapshot.mode.name,
            "confidence" to snapshot.confidence,
            "analysis_status" to (analysis["status"] ?: "missing"),
            "map_presence" to (presence ?: MinimapPresence.UNKNOWN.name),
            "map_presence_confidence" to confidence,
            "current_geometry_cells" to currentGeometryCells,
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
 * Stores only the latest confirmed minimap frame.
 *
 * The game changes minimap zoom and viewport position while exploring. Until
 * frames are registered into a common coordinate system, unioning their masks
 * creates a false, smeared map. This snapshot is therefore intentionally
 * frame-local; it is not cumulative exploration memory or a world map.
 */
class ExplorationMap(private val gridSize: Int = MinimapGeometryExtractor.GRID_SIZE) {
    private val candidate = BooleanArray(gridSize * gridSize)
    private val visibleNow = BooleanArray(gridSize * gridSize)
    private var observations = 0
    private var currentCandidateCells = 0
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
        // An all-empty mask is not useful geometry evidence. Do not let a
        // transient extraction miss erase the last confirmed non-empty view.
        if (exploredRows.all { row -> row.all { it == '0' } }) return 0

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

        // Replace, do not union: source and target coordinates are only the
        // current minimap viewport, whose scale and offset can change.
        candidate.fill(false)
        visibleNow.fill(false)
        observations++
        for (sourceY in 0 until sourceHeight) {
            for (sourceX in 0 until sourceWidth) {
                val targetX = (sourceX * gridSize / sourceWidth).coerceIn(0, gridSize - 1)
                val targetY = (sourceY * gridSize / sourceHeight).coerceIn(0, gridSize - 1)
                val index = targetY * gridSize + targetX
                if (exploredRows[sourceY][sourceX] == '1') {
                    candidate[index] = true
                    if (visibleRows[sourceY][sourceX] == '1') visibleNow[index] = true
                }
            }
        }
        currentCandidateCells = candidate.count { it }
        return currentCandidateCells
    }

    @Synchronized
    fun summary(): Map<String, Any> {
        val rows = (0 until gridSize).map { y ->
            buildString(gridSize) {
                for (x in 0 until gridSize) append(if (candidate[y * gridSize + x]) '1' else '0')
            }
        }
        val states = (0 until gridSize).map { y ->
            buildString(gridSize) {
                for (x in 0 until gridSize) {
                    val index = y * gridSize + x
                    append(when {
                        visibleNow[index] -> 'V'
                        candidate[index] -> 'E'
                        else -> 'U'
                    })
                }
            }
        }
        return mapOf(
            "kind" to "latest_confirmed_minimap_snapshot",
            "coordinate_space" to "normalized_minimap_viewport",
            "world_map_ready" to false,
            "registration_status" to "NO_CROSS_FRAME_REGISTRATION_LATEST_FRAME_ONLY",
            "merge_policy" to "REPLACE_WITH_LATEST_CONFIRMED_FRAME",
            "semantic_result" to "GEOMETRY_CANDIDATE_UNVERIFIED",
            "grid_size" to gridSize,
            "observations" to observations,
            "occupied_cells" to currentCandidateCells,
            "candidate_cells" to currentCandidateCells,
            "visible_cells" to visibleNow.count { it },
            "mask_rows" to rows,
            "state_rows" to states
        )
    }
}
