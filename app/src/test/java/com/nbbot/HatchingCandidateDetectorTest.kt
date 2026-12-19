package com.nbbot

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HatchingCandidateDetectorTest {
    @Test
    fun acceptsBothDiagonalOrientations() {
        assertTrue(HatchingCandidateDetector.isDiagonalGradient(42, 40))
        assertTrue(HatchingCandidateDetector.isDiagonalGradient(40, 42))
    }

    @Test
    fun rejectsHorizontalVerticalAndWeakEdges() {
        assertFalse(HatchingCandidateDetector.isDiagonalGradient(80, 4))
        assertFalse(HatchingCandidateDetector.isDiagonalGradient(3, 90))
        assertFalse(HatchingCandidateDetector.isDiagonalGradient(20, 20))
    }

    @Test
    fun requiresRepeatedEdgesInsideCandidateCell() {
        assertTrue(HatchingCandidateDetector.isHatchingCell(3, 20))
        assertFalse(HatchingCandidateDetector.isHatchingCell(1, 20))
        assertFalse(HatchingCandidateDetector.isHatchingCell(2, 40))
        assertFalse(HatchingCandidateDetector.isHatchingCell(2, 0))
    }
}
