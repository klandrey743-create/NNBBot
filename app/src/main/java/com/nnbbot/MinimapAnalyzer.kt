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

/**
 * Extracts candidate coloured objects from the minimap.
 *
 * The colours are deliberately NOT assigned game semantics yet: the player/exit/quest
 * marker identities must be confirmed against multiple recordings before navigation.
 */
object MinimapAnalyzer {
    // Calibrated against the 1220x2712 recording: x≈0..315, y≈1930..2260.
    private const val ROI_LEFT = 0.0
    private const val ROI_TOP = 1930.0 / 2712.0
    private const val ROI_RIGHT = 315.0 / 1220.0
    private const val ROI_BOTTOM = 2260.0 / 2712.0
    private const val MIN_COMPONENT_AREA = 3.0
    private const val MAX_COMPONENTS_PER_COLOR = 24

    fun analyze(bitmap: Bitmap): Map<String, Any?> {
        if (!OpenCVLoader.initLocal()) return mapOf("status" to "opencv_unavailable")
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

            val red = Mat()
            val redLow = Mat()
            val redHigh = Mat()
            val cyan = Mat()
            val yellow = Mat()
            try {
                Core.inRange(region, Scalar(0.0, 100.0, 100.0), Scalar(10.0, 255.0, 255.0), redLow)
                Core.inRange(region, Scalar(170.0, 100.0, 100.0), Scalar(179.0, 255.0, 255.0), redHigh)
                Core.bitwise_or(redLow, redHigh, red)
                Core.inRange(region, Scalar(80.0, 70.0, 90.0), Scalar(105.0, 255.0, 255.0), cyan)
                Core.inRange(region, Scalar(18.0, 90.0, 100.0), Scalar(38.0, 255.0, 255.0), yellow)
                val area = (width * height).toDouble().coerceAtLeast(1.0)
                return mapOf(
                    "status" to "features_extracted",
                    "roi" to listOf(x, y, width, height),
                    "roi_normalized" to listOf(ROI_LEFT, ROI_TOP, ROI_RIGHT, ROI_BOTTOM),
                    "roi_reference" to mapOf(
                        "screen_width_px" to 1220, "screen_height_px" to 2712,
                        "left_px" to 0, "top_px" to 1930, "width_px" to 315, "height_px" to 330,
                        "calibration" to "reviewed_video_2026-12-18"
                    ),
                    "source_resolution" to listOf(bitmap.width, bitmap.height),
                    "red_fraction" to Core.countNonZero(red) / area,
                    "cyan_fraction" to Core.countNonZero(cyan) / area,
                    "yellow_fraction" to Core.countNonZero(yellow) / area,
                    "red_components" to components(red),
                    "cyan_components" to components(cyan),
                    "yellow_components" to components(yellow),
                    "semantic_result" to "UNVERIFIED"
                )
            } finally {
                red.release(); redLow.release(); redHigh.release(); cyan.release(); yellow.release()
            }
        } catch (t: Throwable) {
            return mapOf("status" to "analysis_error", "error" to t.javaClass.simpleName)
        } finally {
            region?.release()
            rgba.release(); rgb.release(); hsv.release()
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
