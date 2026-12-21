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
        val observationsBefore = explorationMap.observationCount
        val candidateCells = if (confirmedMinimap) explorationMap.observe(analysis) else 0
        val mapUpdated = explorationMap.observationCount > observationsBefore
        snapshot = BotSnapshot(
            screen = if (confirmedMinimap) ScreenState.MINIMAP_OPEN else ScreenState.UNKNOWN,
            mode = RunMode.OBSERVE,
            confidence = if (confirmedMinimap) confidence else 0.0,
            lastEvent = when {
                confirmedMinimap && mapUpdated -> "minimap_current_frame_updated"
                confirmedMinimap -> "minimap_geometry_rejected"
                presence == MinimapPresence.ABSENT.name -> "minimap_not_present"
                else -> "minimap_presence_unverified"
            },
            candidateFeatureCount = candidateCells,
            mapObservations = explorationMap.observationCount
        )
        DiagnosticStore.event("engine_observation", mapOf(
            "screen_state" to snapshot.screen.name,
            "run_mode" to snapshot.mode.name,
            "confidence" to snapshot.confidence,
            "analysis_status" to (analysis["status"] ?: "missing"),
            "map_presence" to (presence ?: MinimapPresence.UNKNOWN.name),
            "map_presence_confidence" to confidence,
            "current_frame_candidate_cells" to candidateCells,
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
 * Latest confirmed minimap frame in viewport coordinates.
 *
 * Frames are deliberately replaced, never unioned. Until a reliable pan/zoom
 * registration transform exists, cells from different frames cannot be assumed
 * to refer to the same world location. Candidate geometry is not verified
 * walkable/free/occupied space.
 *
 * State encoding: U = unknown, E = geometry candidate, V = visible geometry
 * candidate. Neither E nor V is a wall, floor, occupied or walkable label.
 */
class ExplorationMap(private val gridSize: Int = MinimapGeometryExtractor.GRID_SIZE) {
    private val candidateNow = BooleanArray(gridSize * gridSize)
    private val visibleNow = BooleanArray(gridSize * gridSize)
    private var observations = 0
    private var candidateCells = 0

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

        // A valid new observation atomically replaces the previous viewport mask.
        // Invalid/unconfirmed frames above leave the last good snapshot untouched.
        candidateNow.fill(false)
        visibleNow.fill(false)
        observations++
        for (sourceY in 0 until sourceHeight) {
            for (sourceX in 0 until sourceWidth) {
                val targetX = (sourceX * gridSize / sourceWidth).coerceIn(0, gridSize - 1)
                val targetY = (sourceY * gridSize / sourceHeight).coerceIn(0, gridSize - 1)
                val index = targetY * gridSize + targetX
                if (exploredRows[sourceY][sourceX] == '1') {
                    candidateNow[index] = true
                    if (visibleRows[sourceY][sourceX] == '1') visibleNow[index] = true
                }
            }
        }
        candidateCells = candidateNow.count { it }
        return candidateCells
    }

    @Synchronized
    fun summary(): Map<String, Any> {
        val rows = (0 until gridSize).map { y ->
            buildString(gridSize) {
                for (x in 0 until gridSize) {
                    append(if (candidateNow[y * gridSize + x]) '1' else '0')
                }
            }
        }
        val states = (0 until gridSize).map { y ->
            buildString(gridSize) {
                for (x in 0 until gridSize) {
                    val index = y * gridSize + x
                    append(when {
                        visibleNow[index] -> 'V'
                        candidateNow[index] -> 'E'
                        else -> 'U'
                    })
                }
            }
        }
        return mapOf(
            "schema_version" to 2,
            "kind" to "current_frame_minimap_geometry_candidate",
            "coordinate_space" to "normalized_minimap_viewport",
            "world_map_ready" to false,
            "world_map_merge_allowed" to false,
            "registration_status" to "SINGLE_FRAME_ONLY_PAN_ZOOM_NOT_REGISTERED",
            "merge_policy" to "REPLACE_WITH_LATEST_CONFIRMED_FRAME_NO_UNREGISTERED_UNION",
            "semantic_result" to "GEOMETRY_CANDIDATE_NOT_VERIFIED_WALKABLE_OR_OCCUPIED",
            "state_encoding" to mapOf(
                "U" to "UNKNOWN",
                "E" to "GEOMETRY_CANDIDATE_NOT_VERIFIED",
                "V" to "VISIBLE_GEOMETRY_CANDIDATE_NOT_VERIFIED"
            ),
            "grid_size" to gridSize,
            "observations" to observations,
            "candidate_cells" to candidateCells,
            "visible_cells" to visibleNow.count { it },
            "mask_rows" to rows,
            "state_rows" to states
        )
    }
}
