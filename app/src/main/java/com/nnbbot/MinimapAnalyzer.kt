package com.nbbbot

import android.graphics.Bitmap
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.imgproc.Imgproc

object MinimapAnalyzer {
    // Approximate normalized region from the supplied gameplay recording; calibration is intentionally provisional.
    private const val ROI_LEFT = 0.0
    private const val ROI_TOP = 0.715
    private const val ROI_RIGHT = 0.19
    private const val ROI_BOTTOM = 0.845

    fun analyze(bitmap: Bitmap): Map<String, Any?> {
        if (!OpenCVLoader.initLocal()) return mapOf("status" to "opencv_unavailable")
        val rgba = Mat()
        val rgb = Mat()
        val hsv = Mat()
        val redLow = Mat()
        val redHigh = Mat()
        val red = Mat()
        val cyan = Mat()
        val yellow = Mat()
        var roi: Mat? = null
        try {
            Utils.bitmapToMat(bitmap, rgba)
            Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB)
            Imgproc.cvtColor(rgb, hsv, Imgproc.COLOR_RGB2HSV)
            val x = (bitmap.width * ROI_LEFT).toInt().coerceIn(0, bitmap.width - 1)
            val y = (bitmap.height * ROI_TOP).toInt().coerceIn(0, bitmap.height - 1)
            val width = ((bitmap.width * (ROI_RIGHT - ROI_LEFT)).toInt()).coerceAtLeast(1).coerceAtMost(bitmap.width - x)
            val height = ((bitmap.height * (ROI_BOTTOM - ROI_TOP)).toInt()).coerceAtLeast(1).coerceAtMost(bitmap.height - y)
            val region = hsv.submat(Rect(x, y, width, height))
            roi = region
            Core.inRange(region, Scalar(0.0, 100.0, 100.0), Scalar(10.0, 255.0, 255.0), redLow)
            Core.inRange(region, Scalar(170.0, 100.0, 100.0), Scalar(179.0, 255.0, 255.0), redHigh)
            Core.bitwise_or(redLow, redHigh, red)
            Core.inRange(region, Scalar(80.0, 70.0, 90.0), Scalar(105.0, 255.0, 255.0), cyan)
            Core.inRange(region, Scalar(18.0, 90.0, 100.0), Scalar(38.0, 255.0, 255.0), yellow)
            val area = (width * height).toDouble().coerceAtLeast(1.0)
            return mapOf(
                "status" to "candidate_masks_created",
                "roi" to listOf(x, y, width, height),
                "red_fraction" to Core.countNonZero(red) / area,
                "cyan_fraction" to Core.countNonZero(cyan) / area,
                "yellow_fraction" to Core.countNonZero(yellow) / area,
                "semantic_result" to "UNVERIFIED"
            )
        } catch (t: Throwable) {
            return mapOf("status" to "analysis_error", "error" to t.javaClass.simpleName)
        } finally {
            roi?.release()
            rgba.release(); rgb.release(); hsv.release()
            redLow.release(); redHigh.release(); red.release(); cyan.release(); yellow.release()
        }
    }
}
