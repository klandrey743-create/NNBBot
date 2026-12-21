package com.nbbot

import android.graphics.Bitmap
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.imgproc.Imgproc
import kotlin.math.roundToInt

/** Extracts minimap candidates only after the minimap frame structure is confirmed. */
object MinimapAnalyzer {
    private const val ROI_LEFT = 0.0
    private const val ROI_TOP = 1930.0 / 2712.0
    private const val ROI_RIGHT = 315.0 / 1220.0
    private const val ROI_BOTTOM = 2260.0 / 2712.0
    private const val MIN_COMPONENT_AREA = 3.0
    private const val MAX_COMPONENTS_PER_COLOR = 24

    // Inner playfield margins calibrated at a 315x330 minimap ROI. Scale them
    // with the actual detected ROI dimensions to preserve relative crop geometry.
    private const val REFERENCE_ROI_WIDTH = 315.0
    private const val REFERENCE_ROI_HEIGHT = 330.0
    private const val CONTENT_LEFT_REFERENCE = 38.0
    private const val CONTENT_TOP_REFERENCE = 96.0
    private const val CONTENT_RIGHT_REFERENCE = 38.0
    private const val CONTENT_BOTTOM_REFERENCE = 28.0

    @Synchronized
    fun analyze(bitmap: Bitmap, sourceFrameName: String? = null): Map<String, Any?> {
        val openCvAvailable = try {
            OpenCVLoader.initLocal()
        } catch (_: Throwable) {
            false
        }
        if (!openCvAvailable) {
            resetTemporalRegistrationState()
            return mapOf(
                "status" to "opencv_unavailable",
                "map_presence" to MinimapPresence.UNKNOWN.name,
                "map_presence_confidence" to 0.0
            )
        }
        val rgba = Mat()
        val rgb = Mat()
        val hsv = Mat()
        var region: Mat? = null
        try {
            Utils.bitmapToMat(bitmap, rgba)
            Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB)
            Imgproc.cvtColor(rgb, hsv, Imgproc.COLOR_RGB2HSV)
            val x = (bitmap.width * ROI_LEFT).toInt().coerceIn(0, bitmap.width - 1)
            val y = (bitmap.height * ROI_TOP).toInt().coerceIn(0, bitmap.height - 1)
            val width = ((bitmap.width * (ROI_RIGHT - ROI_LEFT)).toInt()).coerceAtLeast(1).coerceAtMost(bitmap.width - x)
            val height = ((bitmap.height * (ROI_BOTTOM - ROI_TOP)).toInt()).coerceAtLeast(1).coerceAtMost(bitmap.height - y)
            region = hsv.submat(Rect(x, y, width, height))

            val structural = measureStructure(region, width, height)
            val presence = MinimapPresenceClassifier.classify(structural)
            val displayModeEvidence = MinimapDisplayModeClassifier.observe(
                width,
                height,
                if (presence.presence == MinimapPresence.PRESENT &&
                    presence.confidence >= MinimapPresenceClassifier.MIN_ACCEPT_CONFIDENCE
                ) structural else null
            )
            val common = mapOf(
                "roi" to listOf(x, y, width, height),
                "roi_normalized" to listOf(ROI_LEFT, ROI_TOP, ROI_RIGHT, ROI_BOTTOM),
                "roi_reference" to mapOf(
                    "screen_width_px" to 1220, "screen_height_px" to 2712,
                    "left_px" to 0, "top_px" to 1930, "width_px" to 315, "height_px" to 330,
                    "calibration" to "reviewed_video_2026-12-18"
                ),
                "source_resolution" to listOf(bitmap.width, bitmap.height),
                "map_presence" to presence.presence.name,
                "map_presence_confidence" to presence.confidence,
                "map_presence_reason" to presence.reason,
                "display_mode_evidence" to mapOf(
                    "status" to displayModeEvidence.status.name,
                    "reason" to displayModeEvidence.reason,
                    "evidence_available" to displayModeEvidence.evidenceAvailable,
                    "max_feature_delta" to displayModeEvidence.maxFeatureDelta,
                    "scope" to displayModeEvidence.scope
                ),
                "map_structure" to mapOf(
                    "compass_gold_fraction" to structural?.compassGoldFraction,
                    "left_rail_gold_fraction" to structural?.leftRailGoldFraction,
                    "right_rail_gold_fraction" to structural?.rightRailGoldFraction,
                    "left_rail_strong_row_coverage" to structural?.leftRailStrongRowCoverage
                )
            )
            if (presence.presence != MinimapPresence.PRESENT ||
                presence.confidence < MinimapPresenceClassifier.MIN_ACCEPT_CONFIDENCE
            ) {
                resetTemporalRegistrationState()
                return common + ("status" to if (presence.presence == MinimapPresence.ABSENT) {
                    "map_not_present"
                } else {
                    "map_presence_uncertain"
                })
            }

            val contentBounds = computeContentRoi(width, height)
            val contentLeft = contentBounds[0]
            val contentTop = contentBounds[1]
            val contentWidth = contentBounds[2]
            val contentHeight = contentBounds[3]
            val contentRegion = region.submat(Rect(contentLeft, contentTop, contentWidth, contentHeight))
            val registrationGray = Mat()
            val red = Mat()
            val redLow = Mat()
            val redHigh = Mat()
            val cyan = Mat()
            val yellow = Mat()
            try {
                Core.inRange(contentRegion, Scalar(0.0, 100.0, 100.0), Scalar(10.0, 255.0, 255.0), redLow)
                Core.inRange(contentRegion, Scalar(170.0, 100.0, 100.0), Scalar(179.0, 255.0, 255.0), redHigh)
                Core.bitwise_or(redLow, redHigh, red)
                Core.inRange(contentRegion, Scalar(80.0, 70.0, 90.0), Scalar(105.0, 255.0, 255.0), cyan)
                Core.inRange(contentRegion, Scalar(18.0, 90.0, 100.0), Scalar(38.0, 255.0, 255.0), yellow)
                val area = (contentWidth * contentHeight).toDouble().coerceAtLeast(1.0)
                val geometry = MinimapGeometryExtractor.extract(contentRegion)
                val viewportContentEvidence = MinimapViewportContentClassifier.observe(
                    geometry["explored_mask_rows"] as? List<String>
                )
                val geometryOverlapAudit = MinimapGeometryOverlapDiagnostic.observe(
                    sourceFrameName,
                    geometry["status"] as? String,
                    geometry["explored_mask_rows"]
                )
                Core.extractChannel(contentRegion, registrationGray, 2)
                val registration = MinimapPairwiseRegistrar.observe(registrationGray, sourceFrameName)
                val viewportMotionEvidence = MinimapViewportMotionClassifier.classify(
                    registration,
                    registrationGray.cols(),
                    registrationGray.rows()
                )
                return common + mapOf(
                    "status" to "features_extracted",
                    "content_roi_in_minimap_crop" to contentBounds,
                    "content_roi_policy" to "EXCLUDE_FRAME_COMPASS_AND_CORNER_ORNAMENTS",
                    "red_fraction" to Core.countNonZero(red) / area,
                    "cyan_fraction" to Core.countNonZero(cyan) / area,
                    "yellow_fraction" to Core.countNonZero(yellow) / area,
                    "red_components" to components(red),
                    "cyan_components" to components(cyan),
                    "yellow_components" to components(yellow),
                    "registration" to registration,
                    "viewport_motion_evidence" to mapOf(
                        "status" to viewportMotionEvidence.status.name,
                        "reason" to viewportMotionEvidence.reason,
                        "evidence_available" to viewportMotionEvidence.evidenceAvailable,
                        "scale" to viewportMotionEvidence.scale,
                        "translation_fraction" to viewportMotionEvidence.translationFraction,
                        "rotation_degrees" to viewportMotionEvidence.rotationDegrees,
                        "inlier_count" to viewportMotionEvidence.inlierCount,
                        "inlier_ratio" to viewportMotionEvidence.inlierRatio,
                        "reprojection_error_px" to viewportMotionEvidence.reprojectionErrorPx,
                        "scope" to viewportMotionEvidence.scope
                    ),
                    "viewport_content_evidence" to mapOf(
                        "status" to viewportContentEvidence.status.name,
                        "reason" to viewportContentEvidence.reason,
                        "evidence_available" to viewportContentEvidence.evidenceAvailable,
                        "intersection_over_union" to viewportContentEvidence.intersectionOverUnion,
                        "centroid_shift" to viewportContentEvidence.centroidShift,
                        "width_scale" to viewportContentEvidence.widthScale,
                        "height_scale" to viewportContentEvidence.heightScale,
                        "scope" to viewportContentEvidence.scope
                    ),
                    "geometry_overlap_audit" to geometryOverlapAudit,
                    "geometry" to geometry,
                    "semantic_result" to (geometry["semantic_result"] ?: "UNVERIFIED")
                )
            } finally {
                registrationGray.release(); red.release(); redLow.release(); redHigh.release(); cyan.release(); yellow.release(); contentRegion.release()
            }
        } catch (t: Throwable) {
            resetTemporalRegistrationState()
            return mapOf(
                "status" to "analysis_error",
                "error" to t.javaClass.simpleName,
                "map_presence" to MinimapPresence.UNKNOWN.name,
                "map_presence_confidence" to 0.0
            )
        } finally {
            region?.release()
            rgba.release(); rgb.release(); hsv.release()
        }
    }

    private fun resetTemporalRegistrationState() {
        try {
            MinimapPairwiseRegistrar.reset()
            MinimapDisplayModeClassifier.reset()
            MinimapViewportContentClassifier.reset()
        } finally {
            MinimapGeometryOverlapDiagnostic.reset()
        }
    }

    internal fun computeContentRoi(width: Int, height: Int): List<Int> {
        require(width > 0 && height > 0) { "ROI dimensions must be positive" }
        val left = (CONTENT_LEFT_REFERENCE * width / REFERENCE_ROI_WIDTH).roundToInt()
        val top = (CONTENT_TOP_REFERENCE * height / REFERENCE_ROI_HEIGHT).roundToInt()
        val right = (CONTENT_RIGHT_REFERENCE * width / REFERENCE_ROI_WIDTH).roundToInt()
        val bottom = (CONTENT_BOTTOM_REFERENCE * height / REFERENCE_ROI_HEIGHT).roundToInt()
        val contentWidth = (width - left - right).coerceAtLeast(1)
        val contentHeight = (height - top - bottom).coerceAtLeast(1)
        return listOf(left, top, contentWidth, contentHeight)
    }

    private fun measureStructure(region: Mat, width: Int, height: Int): MinimapPresenceFeatures? {
        if (width < 160 || height < 160) return null
        val gold = Mat()
        try {
            Core.inRange(region, Scalar(10.0, 45.0, 45.0), Scalar(38.0, 255.0, 255.0), gold)
            fun fraction(left: Double, top: Double, right: Double, bottom: Double): Double {
                val x1 = (width * left).toInt().coerceIn(0, width - 1)
                val y1 = (height * top).toInt().coerceIn(0, height - 1)
                val x2 = (width * right).toInt().coerceIn(x1 + 1, width)
                val y2 = (height * bottom).toInt().coerceIn(y1 + 1, height)
                val sample = gold.submat(Rect(x1, y1, x2 - x1, y2 - y1))
                return try {
                    Core.countNonZero(sample).toDouble() / ((x2 - x1) * (y2 - y1)).toDouble()
                } finally {
                    sample.release()
                }
            }
            val railLeft = (width * 0.03).toInt().coerceIn(0, width - 1)
            val railRight = (width * 0.07).toInt().coerceIn(railLeft + 1, width)
            val railTop = (height * 0.08).toInt().coerceIn(0, height - 1)
            val railBottom = (height * 0.92).toInt().coerceIn(railTop + 1, height)
            val leftRail = gold.submat(Rect(railLeft, railTop, railRight - railLeft, railBottom - railTop))
            val strongRows = try {
                var count = 0
                for (row in 0 until leftRail.rows()) {
                    val rowMask = leftRail.row(row)
                    val rowFraction = try {
                        Core.countNonZero(rowMask).toDouble() / leftRail.cols().toDouble()
                    } finally {
                        rowMask.release()
                    }
                    if (rowFraction >= 0.35) count++
                }
                count.toDouble() / leftRail.rows().toDouble()
            } finally {
                leftRail.release()
            }
            return MinimapPresenceFeatures(
                compassGoldFraction = fraction(0.43, 0.0, 0.57, 0.07),
                leftRailGoldFraction = fraction(0.03, 0.08, 0.07, 0.92),
                rightRailGoldFraction = fraction(0.93, 0.08, 0.97, 0.92),
                leftRailStrongRowCoverage = strongRows
            )
        } finally {
            gold.release()
        }
    }

    private fun components(mask: Mat): List<Map<String, Any>> {
        val labels = Mat()
        val stats = Mat()
        val centroids = Mat()
        try {
            val count = Imgproc.connectedComponentsWithStats(mask, labels, stats, centroids, 8, CvType.CV_32S)
            val result = ArrayList<Map<String, Any>>()
            for (label in 1 until count) {
                val left = stats.get(label, Imgproc.CC_STAT_LEFT)?.get(0)?.toInt() ?: continue
                val top = stats.get(label, Imgproc.CC_STAT_TOP)?.get(0)?.toInt() ?: continue
                val w = stats.get(label, Imgproc.CC_STAT_WIDTH)?.get(0)?.toInt() ?: continue
                val h = stats.get(label, Imgproc.CC_STAT_HEIGHT)?.get(0)?.toInt() ?: continue
                val area = stats.get(label, Imgproc.CC_STAT_AREA)?.get(0) ?: continue
                if (area < MIN_COMPONENT_AREA) continue
                val cx = centroids.get(label, 0)?.get(0) ?: continue
                val cy = centroids.get(label, 1)?.get(0) ?: continue
                result.add(mapOf(
                    "x" to cx / mask.cols().toDouble(),
                    "y" to cy / mask.rows().toDouble(),
                    "left" to left, "top" to top, "width" to w, "height" to h,
                    "area" to area.toInt()
                ))
            }
            return result.sortedByDescending { it["area"] as Int }.take(MAX_COMPONENTS_PER_COLOR)
        } finally {
            labels.release(); stats.release(); centroids.release()
        }
    }
}
