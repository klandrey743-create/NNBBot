package com.nbbot

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MinimapPairwiseRegistrarTest {
    @Test fun acceptsOnlyReverseConfirmedCorrespondence() {
        val reverseBestByTarget = mapOf(10 to 2, 11 to 4)

        assertTrue(MinimapPairwiseRegistrar.isMutualBestMatch(2, 10, reverseBestByTarget))
        assertTrue(MinimapPairwiseRegistrar.isMutualBestMatch(4, 11, reverseBestByTarget))
        assertFalse(MinimapPairwiseRegistrar.isMutualBestMatch(3, 10, reverseBestByTarget))
        assertFalse(MinimapPairwiseRegistrar.isMutualBestMatch(2, 11, reverseBestByTarget))
        assertFalse(MinimapPairwiseRegistrar.isMutualBestMatch(2, 12, reverseBestByTarget))
    }

    @Test fun duplicateForwardClaimsCannotBothBeMutual() {
        val reverseBestByTarget = mapOf(7 to 1)

        assertTrue(MinimapPairwiseRegistrar.isMutualBestMatch(1, 7, reverseBestByTarget))
        assertFalse(MinimapPairwiseRegistrar.isMutualBestMatch(2, 7, reverseBestByTarget))
    }
}
