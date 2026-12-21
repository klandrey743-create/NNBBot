package com.nbbot

import kotlin.math.abs
import kotlin.math.hypot

/**
 * Interprets the independent ORB/RANSAC transform produced by MinimapPairwiseRegistrar.
 * This is a frame-to-frame viewport motion signal, not a floor/map identity proof.
 */
enum class MinimapViewportMotionStatus {
    UNKNOWN,
    STABLE_VIEWPORT,
    PAN_DETECTED,
    ZOOM_DETECTED,
    ROTATION_DETECTED,
    COMBINED_VIEWPORT_CHANGE
}

data class MinimapViewportMotionEvidence(
    val status: MinimapViewportMotionStatus,
    val reason: String,
    val evidenceAvailable: Boolean,
    val scale: Double? = null,
    val translationFraction: Double? = null,
    val rotationDegrees: Double? = null,
    val inlierCount: Int? = null,
    val inlierRatio: Double? = null,
    val reprojectionErrorPx: Double? = null,
    val scope: String = "PAIRWISE_FEATURE_MOTION_NOT_DUNGEON_OR_FLOOR_IDENTITY"
)

object MinimapViewportMotionClassifier {
    private const val MIN_INLIERS = 25
    private const val MIN_INLIER_RATIO = 0.30
    private const val MAX_REPROJECTION_ERROR = 3.5
    private const val STABLE_SCALE_DELTA = 0.025
    private const val STABLE_TRANSLATION_FRACTION = 0.025
    private const val STABLE_ROTATION_DEGREES = 1.0
    private const val ZOOM_SCALE_DELTA = 0.06
    private const val PAN_TRANSLATION_FRACTION = 0.06
    private const val ROTATION_CHANGE_DEGREES = 2.0

    fun classify(registration: Map<String, Any?>?, width: Int, height: Int): MinimapViewportMotionEvidence {
        if (width <= 0 || height <= 0 || registration == null) return unknown("MISSING_REGISTRATION_EVIDENCE")
        val inliers = (registration["inlier_count"] as? Number)?.toInt()
        val ratio = (registration["inlier_ratio"] as? Number)?.toDouble()
        val error = (registration["median_reprojection_error_px"] as? Number)?.toDouble()
        val scale = (registration["scale"] as? Number)?.toDouble()
        val tx = (registration["translation_x_px"] as? Number)?.toDouble()
        val ty = (registration["translation_y_px"] as? Number)?.toDouble()
        val rotation = (registration["rotation_degrees"] as? Number)?.toDouble()
        val ratioValue = ratio ?: return unknown("TRANSFORM_METRICS_UNAVAILABLE")
        val errorValue = error ?: return unknown("TRANSFORM_METRICS_UNAVAILABLE")
        val scaleValue = scale ?: return unknown("TRANSFORM_METRICS_UNAVAILABLE")
        val txValue = tx ?: return unknown("TRANSFORM_METRICS_UNAVAILABLE")
        val tyValue = ty ?: return unknown("TRANSFORM_METRICS_UNAVAILABLE")
        val rotationValue = rotation ?: return unknown("TRANSFORM_METRICS_UNAVAILABLE")
        if (listOf(ratioValue, errorValue, scaleValue, txValue, tyValue, rotationValue).any { !it.isFinite() }) {
            return unknown("TRANSFORM_METRICS_NON_FINITE")
        }
        if (inliers == null) return unknown("TRANSFORM_METRICS_UNAVAILABLE")
        if (inliers < MIN_INLIERS || ratioValue < MIN_INLIER_RATIO || errorValue > MAX_REPROJECTION_ERROR ||
            scaleValue <= 0.0
        ) return unknown("INSUFFICIENT_FEATURE_REGISTRATION_QUALITY")

        val translation = hypot(txValue / width, tyValue / height)
        val scaleDelta = abs(scaleValue - 1.0)
        val rotationDelta = abs(rotationValue)
        val zoom = scaleDelta >= ZOOM_SCALE_DELTA
        val pan = translation >= PAN_TRANSLATION_FRACTION
        val rotated = rotationDelta >= ROTATION_CHANGE_DEGREES
        val status = when {
            zoom && (pan || rotated) -> MinimapViewportMotionStatus.COMBINED_VIEWPORT_CHANGE
            zoom -> MinimapViewportMotionStatus.ZOOM_DETECTED
            pan -> MinimapViewportMotionStatus.PAN_DETECTED
            rotated -> MinimapViewportMotionStatus.ROTATION_DETECTED
            scaleDelta <= STABLE_SCALE_DELTA &&
                translation <= STABLE_TRANSLATION_FRACTION &&
                rotationDelta <= STABLE_ROTATION_DEGREES -> MinimapViewportMotionStatus.STABLE_VIEWPORT
            else -> MinimapViewportMotionStatus.UNKNOWN
        }
        return MinimapViewportMotionEvidence(
            status = status,
            reason = when (status) {
                MinimapViewportMotionStatus.STABLE_VIEWPORT -> "FEATURE_TRANSFORM_WITHIN_STABILITY_LIMITS"
                MinimapViewportMotionStatus.PAN_DETECTED -> "FEATURE_TRANSFORM_TRANSLATION_EXCEEDS_LIMIT"
                MinimapViewportMotionStatus.ZOOM_DETECTED -> "FEATURE_TRANSFORM_SCALE_EXCEEDS_LIMIT"
                MinimapViewportMotionStatus.ROTATION_DETECTED -> "FEATURE_TRANSFORM_ROTATION_EXCEEDS_LIMIT"
                MinimapViewportMotionStatus.COMBINED_VIEWPORT_CHANGE -> "FEATURE_TRANSFORM_SCALE_AND_POSITION_CHANGED"
                MinimapViewportMotionStatus.UNKNOWN -> "TRANSFORM_CHANGE_IN_AMBIGUOUS_RANGE"
            },
            evidenceAvailable = status != MinimapViewportMotionStatus.UNKNOWN,
            scale = scaleValue,
            translationFraction = translation,
            rotationDegrees = rotationValue,
            inlierCount = inliers,
            inlierRatio = ratioValue,
            reprojectionErrorPx = errorValue
        )
    }

    private fun unknown(reason: String) = MinimapViewportMotionEvidence(
        status = MinimapViewportMotionStatus.UNKNOWN,
        reason = reason,
        evidenceAvailable = false
    )
}
