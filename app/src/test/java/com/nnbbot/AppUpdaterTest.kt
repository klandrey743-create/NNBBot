package com.nbbot

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterTest {
    @Test
    fun acceptsSha256HexDigest() {
        assertTrue(isSha256Hex("0123456789abcdef".repeat(4)))
        assertTrue(isSha256Hex("ABCDEF0123456789".repeat(4)))
    }

    @Test
    fun rejectsMalformedSha256Digest() {
        assertFalse(isSha256Hex(""))
        assertFalse(isSha256Hex("0123456789abcdef"))
        assertFalse(isSha256Hex("g".repeat(64)))
        assertFalse(isSha256Hex("0".repeat(65)))
    }
}
