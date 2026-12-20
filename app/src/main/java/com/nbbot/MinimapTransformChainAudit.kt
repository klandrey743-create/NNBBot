package com.nbbot

import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * Pure affine math for comparing an independently estimated anchor-to-current
 * transform with a transform composed from consecutive viewport registrations.
 *
 * Transform direction is source viewport -> target viewport. Composition is
 * explicitly ordered: compose(first, second) means second(first(point)).
 * This utility is diagnostic only and never authorizes map fusion/navigation.
 */
object MinimapTransformChainAudit {
    data class Affine2x3(
        val m00: Double,
        val m01: Double,
        val m02: Double,
        val m10: Double,
        val m11: Double,
        val m12: Double
    ) {
        fun isFinite(): Boolean = listOf(m00, m01, m02, m10, m11, m12).all { it.isFinite() }

        fun map(x: Double, y: Double): Point = Point(
            m00 * x + m01 * y + m02,
            m10 * x + m11 * y + m12
        )

        fun scale(): Double = hypot(m00, m10)

        fun rotationDegrees(): Double = Math.toDegrees(kotlin.math.atan2(m10, m00))

        companion object {
            val IDENTITY = Affine2x3(1.0, 0.0, 0.0, 0.0, 1.0, 0.0)
        }
    }

    data class Point(val x: Double, val y: Double)

    /** Returns second ∘ first, preserving source -> target direction. */
    fun compose(first: Affine2x3, second: Affine2x3): Affine2x3 {
        require(first.isFinite() && second.isFinite()) { "Transforms must be finite" }
        return Affine2x3(
            m00 = second.m00 * first.m00 + second.m01 * first.m10,
            m01 = second.m00 * first.m01 + second.m01 * first.m11,
            m02 = second.m00 * first.m02 + second.m01 * first.m12 + second.m02,
            m10 = second.m10 * first.m00 + second.m11 * first.m10,
            m11 = second.m10 * first.m01 + second.m11 * first.m11,
            m12 = second.m10 * first.m02 + second.m11 * first.m12 + second.m12
        )
    }

    /**
     * Compares two transforms over viewport corners and center. The result reports
     * disagreement only; callers must choose thresholds using real capture evidence.
     */
    fun compare(
        directAnchorToCurrent: Affine2x3,
        composedAnchorToCurrent: Affine2x3,
        viewportWidth: Int,
        viewportHeight: Int
    ): Map<String, Any?> {
        require(viewportWidth > 0 && viewportHeight > 0) { "Viewport dimensions must be positive" }
        require(directAnchorToCurrent.isFinite() && composedAnchorToCurrent.isFinite()) {
            "Transforms must be finite"
        }
        val w = viewportWidth.toDouble() - 1.0
        val h = viewportHeight.toDouble() - 1.0
        val samples = listOf(
            Point(0.0, 0.0), Point(w, 0.0), Point(0.0, h),
            Point(w, h), Point(w / 2.0, h / 2.0)
        )
        val errors = samples.map { point ->
            val direct = directAnchorToCurrent.map(point.x, point.y)
            val composed = composedAnchorToCurrent.map(point.x, point.y)
            hypot(direct.x - composed.x, direct.y - composed.y)
        }
        val rms = sqrt(errors.sumOf { it * it } / errors.size)
        return linkedMapOf(
            "sample_count" to samples.size,
            "rms_disagreement_px" to rms,
            "max_disagreement_px" to errors.maxOrNull(),
            "scale_delta" to kotlin.math.abs(directAnchorToCurrent.scale() - composedAnchorToCurrent.scale()),
            "rotation_delta_degrees" to angularDifference(
                directAnchorToCurrent.rotationDegrees(),
                composedAnchorToCurrent.rotationDegrees()
            ),
            "world_map_merge_allowed" to false,
            "world_map_ready" to false
        )
    }

    private fun angularDifference(first: Double, second: Double): Double {
        var difference = (first - second) % 360.0
        if (difference > 180.0) difference -= 360.0
        if (difference < -180.0) difference += 360.0
        return kotlin.math.abs(difference)
    }
}
