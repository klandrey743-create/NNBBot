package com.nbbot

enum class MinimapPresence { PRESENT, ABSENT, UNKNOWN }

data class MinimapPresenceFeatures(
    val compassGoldFraction: Double,
    val leftRailGoldFraction: Double,
    val rightRailGoldFraction: Double,
    val leftRailStrongRowCoverage: Double = 1.0
)

data class MinimapPresenceResult(
    val presence: MinimapPresence,
    val confidence: Double,
    val reason: String
)

/** Fail-closed structural detector calibrated against the 2026-12-18 recording. */
object MinimapPresenceClassifier {
    const val MIN_ACCEPT_CONFIDENCE = 0.80
    private const val COMPASS_PRESENT = 0.10
    private const val RAIL_PRESENT = 0.12
    private const val COMPASS_ABSENT = 0.04
    private const val RAIL_ABSENT = 0.08
    private const val LEFT_RAIL_STRONG_ROW_COVERAGE_PRESENT = 0.50

    fun classify(features: MinimapPresenceFeatures?): MinimapPresenceResult {
        if (features == null) return MinimapPresenceResult(MinimapPresence.UNKNOWN, 0.0, "missing_structural_features")
        val values = listOf(
            features.compassGoldFraction,
            features.leftRailGoldFraction,
            features.rightRailGoldFraction,
            features.leftRailStrongRowCoverage
        )
        if (values.any { !it.isFinite() || it !in 0.0..1.0 }) {
            return MinimapPresenceResult(MinimapPresence.UNKNOWN, 0.0, "invalid_structural_features")
        }
        val compass = features.compassGoldFraction
        val left = features.leftRailGoldFraction
        val right = features.rightRailGoldFraction
        val leftRailCoverage = features.leftRailStrongRowCoverage
        if (compass >= COMPASS_PRESENT && left >= RAIL_PRESENT && right >= RAIL_PRESENT &&
            leftRailCoverage >= LEFT_RAIL_STRONG_ROW_COVERAGE_PRESENT
        ) {
            val margin = minOf(
                (compass - COMPASS_PRESENT) / (1.0 - COMPASS_PRESENT),
                (left - RAIL_PRESENT) / (1.0 - RAIL_PRESENT),
                (right - RAIL_PRESENT) / (1.0 - RAIL_PRESENT),
                (leftRailCoverage - LEFT_RAIL_STRONG_ROW_COVERAGE_PRESENT) /
                    (1.0 - LEFT_RAIL_STRONG_ROW_COVERAGE_PRESENT)
            ).coerceIn(0.0, 1.0)
            return MinimapPresenceResult(
                MinimapPresence.PRESENT,
                (0.85 + margin * 0.14).coerceAtMost(0.99),
                "compass_and_frame_rails_with_continuous_left_rail"
            )
        }
        if (compass < COMPASS_ABSENT && (left < RAIL_ABSENT || right < RAIL_ABSENT)) {
            return MinimapPresenceResult(MinimapPresence.ABSENT, 0.90, "required_frame_structure_missing")
        }
        return MinimapPresenceResult(MinimapPresence.UNKNOWN, 0.40, "ambiguous_or_partially_occluded_frame")
    }
}
