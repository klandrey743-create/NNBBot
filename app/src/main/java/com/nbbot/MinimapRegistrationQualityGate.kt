package com.nbbot

/**
 * Quality gate for a proposed pairwise minimap similarity transform.
 *
 * This class validates estimator evidence only. It does not estimate transforms,
 * update ExplorationMap, or authorize world-map merging.
 */
data class MinimapRegistrationEvidence(
    val viewportWidth: Int,
    val viewportHeight: Int,
    val inlierCount: Int,
    val inlierRatio: Double,
    val medianReprojectionErrorPx: Double,
    val scale: Double,
    val rotationDegrees: Double,
    val translationXpx: Double,
    val translationYpx: Double,
    val sameDisplayMode: Boolean,
    val displayModeEvidenceAvailable: Boolean,
    val inlierGridCellCount: Int,
    val inlierGridColumnCount: Int,
    val inlierGridRowCount: Int
)

data class MinimapRegistrationDecision(
    val acceptedForDiagnostics: Boolean,
    val reason: String,
    val worldMapMergeAllowed: Boolean = false
)

object MinimapRegistrationQualityGate {
    const val MIN_INLIERS = 25
    const val MIN_INLIER_RATIO = 0.30
    const val MAX_MEDIAN_REPROJECTION_ERROR_PX = 3.5
    const val MIN_SCALE = 0.60
    const val MAX_SCALE = 1.67
    const val MAX_ABS_ROTATION_DEGREES = 8.0
    const val MAX_TRANSLATION_FRACTION = 0.40
    const val MIN_INLIER_GRID_CELLS = 4
    const val MIN_INLIER_GRID_COLUMNS = 2
    const val MIN_INLIER_GRID_ROWS = 2
    private const val MAX_INLIER_GRID_CELLS = 16
    private const val MAX_INLIER_GRID_COLUMNS = 4
    private const val MAX_INLIER_GRID_ROWS = 4

    fun evaluate(evidence: MinimapRegistrationEvidence): MinimapRegistrationDecision {
        if (evidence.viewportWidth <= 0 || evidence.viewportHeight <= 0) {
            return reject("INVALID_VIEWPORT_DIMENSIONS")
        }
        if (!evidence.displayModeEvidenceAvailable) return reject("DISPLAY_MODE_UNVERIFIED")
        if (!evidence.sameDisplayMode) return reject("DISPLAY_MODE_CHANGED")
        if (evidence.inlierCount < 0) return reject("INVALID_INLIER_COUNT")

        val numericValues = listOf(
            evidence.inlierRatio,
            evidence.medianReprojectionErrorPx,
            evidence.scale,
            evidence.rotationDegrees,
            evidence.translationXpx,
            evidence.translationYpx
        )
        if (numericValues.any { !it.isFinite() }) return reject("NON_FINITE_METRIC")
        if (evidence.inlierRatio !in 0.0..1.0) return reject("INVALID_INLIER_RATIO")
        if (evidence.medianReprojectionErrorPx < 0.0) return reject("INVALID_REPROJECTION_ERROR")
        if (evidence.scale <= 0.0) return reject("INVALID_SCALE")

        if (evidence.inlierCount < MIN_INLIERS) return reject("TOO_FEW_INLIERS")
        if (evidence.inlierGridCellCount !in 0..MAX_INLIER_GRID_CELLS ||
            evidence.inlierGridColumnCount !in 0..MAX_INLIER_GRID_COLUMNS ||
            evidence.inlierGridRowCount !in 0..MAX_INLIER_GRID_ROWS
        ) return reject("INVALID_INLIER_SPATIAL_COVERAGE")
        if (evidence.inlierGridCellCount < MIN_INLIER_GRID_CELLS ||
            evidence.inlierGridColumnCount < MIN_INLIER_GRID_COLUMNS ||
            evidence.inlierGridRowCount < MIN_INLIER_GRID_ROWS
        ) return reject("INLIERS_SPATIALLY_CONCENTRATED")
        if (evidence.inlierRatio < MIN_INLIER_RATIO) return reject("LOW_INLIER_RATIO")
        if (evidence.medianReprojectionErrorPx > MAX_MEDIAN_REPROJECTION_ERROR_PX) {
            return reject("HIGH_REPROJECTION_ERROR")
        }
        if (evidence.scale !in MIN_SCALE..MAX_SCALE) return reject("SCALE_OUT_OF_RANGE")
        if (kotlin.math.abs(evidence.rotationDegrees) > MAX_ABS_ROTATION_DEGREES) {
            return reject("ROTATION_OUT_OF_RANGE")
        }
        if (kotlin.math.abs(evidence.translationXpx) > evidence.viewportWidth * MAX_TRANSLATION_FRACTION ||
            kotlin.math.abs(evidence.translationYpx) > evidence.viewportHeight * MAX_TRANSLATION_FRACTION
        ) return reject("TRANSLATION_OUT_OF_RANGE")

        return MinimapRegistrationDecision(
            acceptedForDiagnostics = true,
            reason = "PAIRWISE_TRANSFORM_PASSES_DIAGNOSTIC_QUALITY_GATE"
        )
    }

    private fun reject(reason: String) = MinimapRegistrationDecision(
        acceptedForDiagnostics = false,
        reason = reason
    )
}
