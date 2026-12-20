package com.nbbot

import org.junit.Assert.assertEquals
import org.junit.Test

class MinimapAnalyzerTest {
    @Test
    fun keepsReferenceContentCropAtCalibratedResolution() {
        assertEquals(listOf(38, 96, 239, 206), MinimapAnalyzer.computeContentRoi(315, 330))
    }

    @Test
    fun scalesContentCropProportionallyWhenRoiDoubles() {
        assertEquals(listOf(76, 192, 478, 412), MinimapAnalyzer.computeContentRoi(630, 660))
    }

    @Test
    fun scalesAxesIndependentlyForNonUniformRoiResize() {
        assertEquals(listOf(19, 48, 120, 103), MinimapAnalyzer.computeContentRoi(157, 165))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsEmptyRoiDimensions() {
        MinimapAnalyzer.computeContentRoi(0, 330)
    }
}
