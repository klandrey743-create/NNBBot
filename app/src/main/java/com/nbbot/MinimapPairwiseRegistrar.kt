package com.nbbot

import org.opencv.calib3d.Calib3d
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.MatOfDMatch
import org.opencv.core.MatOfKeyPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.features2d.BFMatcher
import org.opencv.features2d.ORB
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * Estimates a diagnostic-only similarity transform between consecutive confirmed
 * minimap content frames. It never merges map cells or returns navigation coordinates.
 */
object MinimapPairwiseRegistrar {
    private const val MAX_FEATURES = 1200
    private const val LOWE_RATIO = 0.75
    private const val RANSAC_REPROJECTION_THRESHOLD_PX = 3.0
    private const val RANSAC_MAX_ITERATIONS = 2500L
    private const val RANSAC_CONFIDENCE = 0.995
    private const val RANSAC_REFINE_ITERATIONS = 10L

    private val lock = Any()
    private val orb by lazy { ORB.create(MAX_FEATURES) }
    private val matcher by lazy { BFMatcher.create(Core.NORM_HAMMING, false) }
    private val anchorChainState = MinimapAnchorChainState()
    private var anchorKeypoints: Array<org.opencv.core.KeyPoint>? = null
    private var anchorDescriptors: Mat? = null
    private var anchorFrameName: String? = null
    private var previousKeypoints: Array<org.opencv.core.KeyPoint>? = null
    private var previousDescriptors: Mat? = null
    private var previousWidth = 0
    private var previousHeight = 0
    private var previousFrameName: String? = null

    fun reset() = synchronized(lock) {
        previousDescriptors?.release()
        previousDescriptors = null
        previousKeypoints = null
        previousWidth = 0
        previousHeight = 0
        previousFrameName = null
        anchorDescriptors?.release()
        anchorDescriptors = null
        anchorKeypoints = null
        anchorFrameName = null
        anchorChainState.reset()
    }

    fun observe(gray: Mat, currentFrameName: String? = null): Map<String, Any?> = synchronized(lock) {
        if (gray.empty() || gray.channels() != 1) {
            reset()
            return@synchronized mapOf(
                "status" to "registration_unavailable",
                "reason" to "INVALID_GRAYSCALE_INPUT",
                "world_map_merge_allowed" to false
            )
        }

        val keypoints = MatOfKeyPoint()
        val descriptors = Mat()
        val emptyMask = Mat()
        try {
            orb.detectAndCompute(gray, emptyMask, keypoints, descriptors)
            val currentPoints = keypoints.toArray()
            if (descriptors.empty() || currentPoints.isEmpty()) {
                replacePrevious(currentPoints, descriptors, gray.cols(), gray.rows(), currentFrameName)
                anchorChainState.reset()
                resetAnchor()
                return@synchronized mapOf(
                    "status" to "registration_unavailable",
                    "reason" to "NO_FEATURE_DESCRIPTORS",
                    "keypoint_count" to currentPoints.size,
                    "world_map_merge_allowed" to false
                )
            }

            val oldDescriptors = previousDescriptors
            val oldPoints = previousKeypoints
            val sourceFrameName = previousFrameName
            if (oldDescriptors == null || oldPoints == null) {
                replacePrevious(currentPoints, descriptors, gray.cols(), gray.rows(), currentFrameName)
                setAnchor(currentPoints, descriptors, currentFrameName)
                anchorChainState.begin(currentFrameName, gray.cols(), gray.rows())
                return@synchronized mapOf(
                    "status" to "registration_warmup",
                    "reason" to "FIRST_CONFIRMED_FRAME",
                    "keypoint_count" to currentPoints.size,
                    "world_map_merge_allowed" to false
                )
            }
            if (previousWidth != gray.cols() || previousHeight != gray.rows()) {
                val oldWidth = previousWidth
                val oldHeight = previousHeight
                replacePrevious(currentPoints, descriptors, gray.cols(), gray.rows(), currentFrameName)
                anchorChainState.reset()
                setAnchor(currentPoints, descriptors, currentFrameName)
                anchorChainState.begin(currentFrameName, gray.cols(), gray.rows())
                return@synchronized mapOf(
                    "status" to "registration_rejected",
                    "reason" to "VIEWPORT_DIMENSIONS_CHANGED",
                    "previous_viewport" to listOf(oldWidth, oldHeight),
                    "current_viewport" to listOf(gray.cols(), gray.rows()),
                    "world_map_merge_allowed" to false
                )
            }

            val pairs = ArrayList<MatOfDMatch>()
            val reversePairs = ArrayList<MatOfDMatch>()
            val fromPoints = ArrayList<org.opencv.core.Point>()
            val toPoints = ArrayList<org.opencv.core.Point>()
            val correspondenceRecords = ArrayList<MutableList<Double>>()
            val from = MatOfPoint2f()
            val to = MatOfPoint2f()
            val inlierMask = Mat()
            val transform = Mat()
            var estimatedTransform: Mat? = null
            try {
                matcher.knnMatch(oldDescriptors, descriptors, pairs, 2)
                matcher.knnMatch(descriptors, oldDescriptors, reversePairs, 2)
                val reverseBestByCurrent = HashMap<Int, Int>()
                reversePairs.forEach { pair ->
                    val candidates = pair.toArray()
                    if (candidates.size >= 2 &&
                        candidates[0].distance < LOWE_RATIO * candidates[1].distance
                    ) {
                        reverseBestByCurrent[candidates[0].queryIdx] = candidates[0].trainIdx
                    }
                }
                var ratioTestMatches = 0
                var mutualMatches = 0
                pairs.forEach { pair ->
                    val candidates = pair.toArray()
                    if (candidates.size >= 2 &&
                        candidates[0].distance < LOWE_RATIO * candidates[1].distance
                    ) {
                        ratioTestMatches++
                        val match = candidates[0]
                        if (match.queryIdx in oldPoints.indices &&
                            match.trainIdx in currentPoints.indices &&
                            isMutualBestMatch(match.queryIdx, match.trainIdx, reverseBestByCurrent)
                        ) {
                            fromPoints.add(oldPoints[match.queryIdx].pt)
                            toPoints.add(currentPoints[match.trainIdx].pt)
                            correspondenceRecords.add(mutableListOf(
                                oldPoints[match.queryIdx].pt.x,
                                oldPoints[match.queryIdx].pt.y,
                                currentPoints[match.trainIdx].pt.x,
                                currentPoints[match.trainIdx].pt.y,
                                0.0,
                                match.distance.toDouble()
                            ))
                            mutualMatches++
                        }
                    }
                }
                val goodMatches = mutualMatches

                if (goodMatches < 3) {
                    replacePrevious(currentPoints, descriptors, gray.cols(), gray.rows(), currentFrameName)
                    anchorChainState.reset()
                    setAnchor(currentPoints, descriptors, currentFrameName)
                    anchorChainState.begin(currentFrameName, gray.cols(), gray.rows())
                    return@synchronized rejected("TOO_FEW_MUTUAL_MATCHES", currentPoints.size, ratioTestMatches, goodMatches, sourceFrameName, currentFrameName)
                }

                from.fromList(fromPoints)
                to.fromList(toPoints)
                val estimated = Calib3d.estimateAffinePartial2D(
                    from, to, inlierMask, Calib3d.RANSAC,
                    RANSAC_REPROJECTION_THRESHOLD_PX,
                    RANSAC_MAX_ITERATIONS, RANSAC_CONFIDENCE,
                    RANSAC_REFINE_ITERATIONS
                )
                estimatedTransform = estimated
                estimated.copyTo(transform)
                if (transform.empty() || transform.rows() != 2 || transform.cols() != 3) {
                    replacePrevious(currentPoints, descriptors, gray.cols(), gray.rows(), currentFrameName)
                    anchorChainState.reset()
                    setAnchor(currentPoints, descriptors, currentFrameName)
                    anchorChainState.begin(currentFrameName, gray.cols(), gray.rows())
                    return@synchronized rejected("RANSAC_TRANSFORM_UNAVAILABLE", currentPoints.size, ratioTestMatches, goodMatches, sourceFrameName, currentFrameName)
                }

                val a = transform.get(0, 0)?.firstOrNull()
                val b = transform.get(1, 0)?.firstOrNull()
                val tx = transform.get(0, 2)?.firstOrNull()
                val ty = transform.get(1, 2)?.firstOrNull()
                if (a == null || b == null || tx == null || ty == null) {
                    replacePrevious(currentPoints, descriptors, gray.cols(), gray.rows(), currentFrameName)
                    anchorChainState.reset()
                    setAnchor(currentPoints, descriptors, currentFrameName)
                    anchorChainState.begin(currentFrameName, gray.cols(), gray.rows())
                    return@synchronized rejected("INVALID_TRANSFORM_MATRIX", currentPoints.size, ratioTestMatches, goodMatches, sourceFrameName, currentFrameName)
                }
                val scale = sqrt(a * a + b * b)
                val rotation = Math.toDegrees(atan2(b, a))

                val residuals = ArrayList<Double>()
                val inlierCorrespondences = ArrayList<List<Double>>()
                var inlierCount = 0
                for (index in fromPoints.indices) {
                    val isInlier = inlierMask.get(index, 0)?.firstOrNull()?.toInt() == 1
                    if (!isInlier) continue
                    inlierCount++
                    val point = fromPoints[index]
                    val target = toPoints[index]
                    val projectedX = a * point.x - b * point.y + tx
                    val projectedY = b * point.x + a * point.y + ty
                    residuals.add(kotlin.math.hypot(projectedX - target.x, projectedY - target.y))
                    if (inlierCorrespondences.size < 120) {
                        inlierCorrespondences.add(listOf(point.x, point.y, target.x, target.y))
                    }
                }
                for (index in correspondenceRecords.indices) {
                    correspondenceRecords[index][4] = if (inlierMask.get(index, 0)?.firstOrNull()?.toInt() == 1) 1.0 else 0.0
                }
                val medianError = median(residuals)
                val ratio = if (goodMatches == 0) 0.0 else inlierCount.toDouble() / goodMatches
                val inlierGridCells = HashSet<Int>()
                val inlierGridColumns = HashSet<Int>()
                val inlierGridRows = HashSet<Int>()
                for (point in fromPoints.indices) {
                    if (inlierMask.get(point, 0)?.firstOrNull()?.toInt() != 1) continue
                    val source = fromPoints[point]
                    val column = (source.x / gray.cols() * 4.0).toInt().coerceIn(0, 3)
                    val row = (source.y / gray.rows() * 4.0).toInt().coerceIn(0, 3)
                    inlierGridCells.add(row * 4 + column)
                    inlierGridColumns.add(column)
                    inlierGridRows.add(row)
                }
                val evidence = MinimapRegistrationEvidence(
                    viewportWidth = gray.cols(),
                    viewportHeight = gray.rows(),
                    inlierCount = inlierCount,
                    inlierRatio = ratio,
                    medianReprojectionErrorPx = medianError,
                    scale = scale,
                    rotationDegrees = rotation,
                    translationXpx = tx,
                    translationYpx = ty,
                    sameDisplayMode = false,
                    displayModeEvidenceAvailable = false,
                    inlierGridCellCount = inlierGridCells.size,
                    inlierGridColumnCount = inlierGridColumns.size,
                    inlierGridRowCount = inlierGridRows.size
                )
                val decision = MinimapRegistrationQualityGate.evaluate(evidence)
                val directTransform = if (decision.acceptedForDiagnostics) {
                    estimateDirectAnchorTransform(
                        anchorDescriptors,
                        anchorKeypoints,
                        descriptors,
                        currentPoints,
                        gray.cols(),
                        gray.rows()
                    )
                } else null
                val chainAudit = if (decision.acceptedForDiagnostics &&
                    !currentFrameName.isNullOrBlank()
                ) {
                    val audit = anchorChainState.acceptEdge(
                        sourceFrameName,
                        currentFrameName,
                        MinimapTransformChainAudit.Affine2x3(a, -b, tx, b, a, ty),
                        gray.cols(),
                        gray.rows(),
                        directTransform
                    )
                    if (audit["status"] == "chain_reanchored") {
                        // Keep the descriptor anchor synchronized with the transform-chain anchor.
                        setAnchor(currentPoints, descriptors, currentFrameName)
                    }
                    audit
                } else {
                    anchorChainState.reset()
                    setAnchor(currentPoints, descriptors, currentFrameName)
                    anchorChainState.begin(currentFrameName, gray.cols(), gray.rows())
                }
                val result = mapOf(
                    "anchor_chain_audit" to chainAudit,
                    "status" to if (decision.acceptedForDiagnostics) "registration_candidate" else "registration_rejected",
                    "reason" to decision.reason,
                    "estimator" to "ORB_BF_HAMMING_MUTUAL_RATIO_RANSAC_PARTIAL_AFFINE",
                    "reference_frame_relation" to "IMMEDIATELY_PREVIOUS_CONFIRMED_MINIMAP_FRAME",
                    "source_frame" to (sourceFrameName ?: ""),
                    "target_frame" to (currentFrameName ?: ""),
                    "transform_direction" to "PREVIOUS_VIEWPORT_TO_CURRENT_VIEWPORT",
                    "previous_keypoints" to oldPoints.size,
                    "current_keypoints" to currentPoints.size,
                    "ratio_test_matches" to ratioTestMatches,
                    "mutual_matches" to mutualMatches,
                    "inlier_count" to inlierCount,
                    "inlier_ratio" to ratio,
                    "inlier_grid_cell_count" to inlierGridCells.size,
                    "inlier_grid_column_count" to inlierGridColumns.size,
                    "inlier_grid_row_count" to inlierGridRows.size,
                    "inlier_grid_size" to "4x4",
                    "median_reprojection_error_px" to medianError,
                    "inlier_correspondences_sample" to inlierCorrespondences,
                    "inlier_correspondences_sample_limit" to 120,
                    "pairwise_correspondences_sample" to sampleCorrespondences(correspondenceRecords, 200),
                    "pairwise_correspondences_sample_columns" to listOf("source_x", "source_y", "target_x", "target_y", "ransac_inlier", "descriptor_distance"),
                    "pairwise_correspondences_sample_limit" to 200,
                    "scale" to scale,
                    "rotation_degrees" to rotation,
                    "translation_x_px" to tx,
                    "translation_y_px" to ty,
                    "transform_2x3" to listOf(
                        listOf(a, -b, tx),
                        listOf(b, a, ty)
                    ),
                    "accepted_for_diagnostics" to decision.acceptedForDiagnostics,
                    "display_mode_evidence_available" to false,
                    "same_display_mode_basis" to "UNVERIFIED_NO_INDEPENDENT_MODE_CLASSIFIER",
                    "world_map_merge_allowed" to false
                )
                if (!decision.acceptedForDiagnostics) {
                    anchorChainState.reset()
                    setAnchor(currentPoints, descriptors, currentFrameName)
                    anchorChainState.begin(currentFrameName, gray.cols(), gray.rows())
                }
                replacePrevious(currentPoints, descriptors, gray.cols(), gray.rows(), currentFrameName)
                return@synchronized result
            } finally {
                pairs.forEach { it.release() }
                reversePairs.forEach { it.release() }
                from.release()
                to.release()
                inlierMask.release()
                transform.release()
                estimatedTransform?.release()
            }
        } catch (t: Throwable) {
            reset()
            mapOf(
                "status" to "registration_error",
                "reason" to t.javaClass.simpleName,
                "world_map_merge_allowed" to false
            )
        } finally {
            keypoints.release()
            descriptors.release()
            emptyMask.release()
        }
    }


    private fun resetAnchor() {
        anchorDescriptors?.release()
        anchorDescriptors = null
        anchorKeypoints = null
        anchorFrameName = null
    }

    private fun setAnchor(
        keypoints: Array<org.opencv.core.KeyPoint>,
        descriptors: Mat,
        frameName: String?
    ) {
        resetAnchor()
        if (descriptors.empty() || keypoints.isEmpty() || frameName.isNullOrBlank()) return
        anchorDescriptors = descriptors.clone()
        anchorKeypoints = keypoints
        anchorFrameName = frameName
    }

    /**
     * Independent anchor -> current ORB registration. It does not use the
     * sequential transform or its inlier correspondences.
     */
    private fun estimateDirectAnchorTransform(
        sourceDescriptors: Mat?,
        sourceKeypoints: Array<org.opencv.core.KeyPoint>?,
        targetDescriptors: Mat,
        targetKeypoints: Array<org.opencv.core.KeyPoint>,
        width: Int,
        height: Int
    ): MinimapTransformChainAudit.Affine2x3? {
        if (sourceDescriptors == null || sourceKeypoints == null ||
            sourceDescriptors.empty() || sourceKeypoints.isEmpty() ||
            targetDescriptors.empty() || targetKeypoints.isEmpty()
        ) return null

        val forward = ArrayList<MatOfDMatch>()
        val reverse = ArrayList<MatOfDMatch>()
        val sourcePoints = ArrayList<org.opencv.core.Point>()
        val targetPoints = ArrayList<org.opencv.core.Point>()
        val from = MatOfPoint2f()
        val to = MatOfPoint2f()
        val mask = Mat()
        var estimated: Mat? = null
        try {
            matcher.knnMatch(sourceDescriptors, targetDescriptors, forward, 2)
            matcher.knnMatch(targetDescriptors, sourceDescriptors, reverse, 2)
            val reverseBest = HashMap<Int, Int>()
            reverse.forEach { row ->
                val pair = row.toArray()
                if (pair.size >= 2 && pair[0].distance < LOWE_RATIO * pair[1].distance) {
                    reverseBest[pair[0].queryIdx] = pair[0].trainIdx
                }
            }
            forward.forEach { row ->
                val pair = row.toArray()
                if (pair.size < 2 || pair[0].distance >= LOWE_RATIO * pair[1].distance) return@forEach
                val match = pair[0]
                if (match.queryIdx !in sourceKeypoints.indices ||
                    match.trainIdx !in targetKeypoints.indices ||
                    reverseBest[match.trainIdx] != match.queryIdx
                ) return@forEach
                sourcePoints.add(sourceKeypoints[match.queryIdx].pt)
                targetPoints.add(targetKeypoints[match.trainIdx].pt)
            }
            if (sourcePoints.size < MinimapRegistrationQualityGate.MIN_INLIERS) return null
            from.fromList(sourcePoints)
            to.fromList(targetPoints)
            estimated = Calib3d.estimateAffinePartial2D(
                from, to, mask, Calib3d.RANSAC,
                RANSAC_REPROJECTION_THRESHOLD_PX,
                RANSAC_MAX_ITERATIONS, RANSAC_CONFIDENCE,
                RANSAC_REFINE_ITERATIONS
            )
            val matrix = estimated ?: return null
            if (matrix.empty() || matrix.rows() != 2 || matrix.cols() != 3) return null
            val a = matrix.get(0, 0)?.firstOrNull() ?: return null
            val b = matrix.get(1, 0)?.firstOrNull() ?: return null
            val tx = matrix.get(0, 2)?.firstOrNull() ?: return null
            val ty = matrix.get(1, 2)?.firstOrNull() ?: return null
            val residuals = ArrayList<Double>()
            val cells = HashSet<Int>()
            val columns = HashSet<Int>()
            val rows = HashSet<Int>()
            var inliers = 0
            for (i in sourcePoints.indices) {
                if (mask.get(i, 0)?.firstOrNull()?.toInt() != 1) continue
                inliers++
                val p = sourcePoints[i]
                val q = targetPoints[i]
                residuals.add(kotlin.math.hypot(a * p.x - b * p.y + tx - q.x, b * p.x + a * p.y + ty - q.y))
                val col = (p.x / width * 4.0).toInt().coerceIn(0, 3)
                val row = (p.y / height * 4.0).toInt().coerceIn(0, 3)
                cells.add(row * 4 + col)
                columns.add(col)
                rows.add(row)
            }
            val scale = sqrt(a * a + b * b)
            val rotation = Math.toDegrees(atan2(b, a))
            val evidence = MinimapRegistrationEvidence(
                viewportWidth = width,
                viewportHeight = height,
                inlierCount = inliers,
                inlierRatio = inliers.toDouble() / sourcePoints.size,
                medianReprojectionErrorPx = median(residuals),
                scale = scale,
                rotationDegrees = rotation,
                translationXpx = tx,
                translationYpx = ty,
                sameDisplayMode = false,
                displayModeEvidenceAvailable = false,
                inlierGridCellCount = cells.size,
                inlierGridColumnCount = columns.size,
                inlierGridRowCount = rows.size
            )
            if (!MinimapRegistrationQualityGate.evaluate(evidence).acceptedForDiagnostics) return null
            return MinimapTransformChainAudit.Affine2x3(a, -b, tx, b, a, ty)
                .takeIf { it.isFinite() }
        } catch (_: Throwable) {
            return null
        } finally {
            forward.forEach { it.release() }
            reverse.forEach { it.release() }
            from.release()
            to.release()
            mask.release()
            estimated?.release()
        }
    }

    internal fun isMutualBestMatch(
        sourceIndex: Int,
        targetIndex: Int,
        reverseBestByTarget: Map<Int, Int>
    ): Boolean = reverseBestByTarget[targetIndex] == sourceIndex

    private fun replacePrevious(
        keypoints: Array<org.opencv.core.KeyPoint>,
        descriptors: Mat,
        width: Int,
        height: Int,
        frameName: String?
    ) {
        previousDescriptors?.release()
        if (descriptors.empty() || keypoints.isEmpty()) {
            previousDescriptors = null
            previousKeypoints = null
        } else {
            previousDescriptors = descriptors.clone()
            previousKeypoints = keypoints
        }
        previousWidth = width
        previousHeight = height
        previousFrameName = frameName
    }

    private fun rejected(reason: String, keypoints: Int, ratioMatches: Int, mutualMatches: Int, sourceFrame: String?, targetFrame: String?) = mapOf(
        "source_frame" to (sourceFrame ?: ""),
        "target_frame" to (targetFrame ?: ""),
        "status" to "registration_rejected",
        "reason" to reason,
        "current_keypoints" to keypoints,
        "ratio_test_matches" to ratioMatches,
        "mutual_matches" to mutualMatches,
        "world_map_merge_allowed" to false
    )

    private fun sampleCorrespondences(records: List<List<Double>>, limit: Int): List<List<Double>> {
        if (records.size <= limit) return records
        return (0 until limit).map { index -> records[(index.toLong() * (records.size - 1) / (limit - 1)).toInt()] }
    }

    private fun median(values: List<Double>): Double {
        if (values.isEmpty()) return Double.POSITIVE_INFINITY
        val sorted = values.sorted()
        val middle = sorted.size / 2
        return if (sorted.size % 2 == 0) {
            (sorted[middle - 1] + sorted[middle]) / 2.0
        } else {
            sorted[middle]
        }
    }
}
