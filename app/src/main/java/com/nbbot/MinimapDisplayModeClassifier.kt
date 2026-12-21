package com.nbbot

import kotlin.math.abs

/**
 * Compares only the fixed minimap frame/chrome signature across consecutive
 * confirmed observations. It does NOT identify a dungeon, level, map region,
 * zoom, or world-coordinate continuity.
 *
 * A matching signature is diagnostic evidence that the surrounding minimap
 * frame layout stayed stable; it is not sufficient by itself to authorize
 * pairwise map registration or map merging.
 */
enum class MinimapDisplayModeStatus {
    VERIFIED_SAME_CHROME,
    VERIFIED_CHANGED_CHROME,
    UNKNOWN
}

data class MinimapDisplayModeEvidence(
    val status: MinimapDisplayModeStatus,
    val reason: String,
    val evidenceAvailable: Boolean,
    val width: Int? = null,
    val height: Int? = null,
    val maxFeatureDelta: Double? = null,
    val scope: String = "MINIMAP_FRAME_CHROME_ONLY_NOT_LEVEL_OR_ZOOM_IDENTITY"
)

object MinimapDisplayModeClassifier {
    private const val MAX_COMPASS_DELTA = 0.08
    private const val MAX_RAIL_DELTA = 0.08
    private const val MAX_LEFT_RAIL_COVERAGE_DELTA = 0.18

    private data class Signature(
        val width: Int,
        val height: Int,
        val compass: Double,
        val leftRail: Double,
        val rightRail: Double,
        val leftRailCoverage: Double
    )

    private val lock = Any()
    private var previous: Signature? = null

    fun reset() = synchronized(lock) {
        previous = null
    }

    fun observe(
        width: Int,
        height: Int,
        features: MinimapPresenceFeatures?
    ): MinimapDisplayModeEvidence = synchronized(lock) {
        if (width < 160 || height < 160 || features == null) {
            previous = null
            return@synchronized unknown("MISSING_OR_INVALID_FRAME_STRUCTURE", width, height)
        }

        val values = listOf(
            features.compassGoldFraction,
            features.leftRailGoldFraction,
            features.rightRailGoldFraction,
            features.leftRailStrongRowCoverage
        )
        if (values.any { !it.isFinite() || it !in 0.0..1.0 }) {
            previous = null
            return@synchronized unknown("INVALID_FRAME_STRUCTURE_METRICS", width, height)
        }

        val current = Signature(
            width, height,
            features.compassGoldFraction,
            features.leftRailGoldFraction,
            features.rightRailGoldFraction,
            features.leftRailStrongRowCoverage
        )
        val baseline = previous
        previous = current
        if (baseline == null) {
            return@synchronized unknown("BASELINE_ESTABLISHED_NEEDS_NEXT_FRAME", width, height)
        }
        if (baseline.width != width || baseline.height != height) {
            return@synchronized MinimapDisplayModeEvidence(
                MinimapDisplayModeStatus.VERIFIED_CHANGED_CHROME,
                "FRAME_DIMENSIONS_CHANGED",
                true,
                width,
                height,
                null
            )
        }

        val deltas = listOf(
            abs(current.compass - baseline.compass) to MAX_COMPASS_DELTA,
            abs(current.leftRail - baseline.leftRail) to MAX_RAIL_DELTA,
            abs(current.rightRail - baseline.rightRail) to MAX_RAIL_DELTA,
            abs(current.leftRailCoverage - baseline.leftRailCoverage) to MAX_LEFT_RAIL_COVERAGE_DELTA
        )
        val maxDelta = deltas.maxOf { it.first }
        val changed = deltas.any { (delta, limit) -> delta > limit }
        MinimapDisplayModeEvidence(
            status = if (changed) MinimapDisplayModeStatus.VERIFIED_CHANGED_CHROME
                else MinimapDisplayModeStatus.VERIFIED_SAME_CHROME,
            reason = if (changed) "FRAME_CHROME_SIGNATURE_CHANGED" else "FRAME_CHROME_SIGNATURE_STABLE",
            evidenceAvailable = true,
            width = width,
            height = height,
            maxFeatureDelta = maxDelta
        )
    }

    private fun unknown(reason: String, width: Int, height: Int) = MinimapDisplayModeEvidence(
        status = MinimapDisplayModeStatus.UNKNOWN,
        reason = reason,
        evidenceAvailable = false,
        width = width,
        height = height
    )
}
