package com.nbbot

import org.junit.Assert.assertEquals
import org.junit.Test

class MinimapSemanticClassifierTest {
    @Test fun visibleCellsMustBeExploredAndMeetBrightnessRatio() {
        val visible = MinimapSemanticClassifier.visibleMaskRows(
            exploredMaskRows = listOf("1110", "0101"),
            brightRatios = listOf(
                listOf(0.50, 0.49, 0.90, 1.0),
                listOf(0.0, 0.75, 0.8, 0.99)
            )
        )
        assertEquals(listOf("1010", "0101"), visible)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsBrightnessGridWithDifferentDimensions() {
        MinimapSemanticClassifier.visibleMaskRows(
            exploredMaskRows = listOf("11", "00"),
            brightRatios = listOf(listOf(0.8, 0.9))
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsRatiosOutsideZeroToOne() {
        MinimapSemanticClassifier.visibleMaskRows(
            exploredMaskRows = listOf("1"),
            brightRatios = listOf(listOf(1.1))
        )
    }
}
