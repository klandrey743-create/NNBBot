package com.nbbot

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticStoreFileCommitTest {
    @Test fun commitsOnlyCompletedTemporaryFrameFile() {
        val directory = File(System.getProperty("java.io.tmpdir"), "nnbot-frame-commit-${System.nanoTime()}")
        assertTrue(directory.mkdirs())
        try {
            val temporary = File(directory, "frame_1_100.jpg.tmp").apply { writeText("complete-frame") }
            val target = File(directory, "frame_1_100.jpg")

            assertTrue(DiagnosticStore.commitFrameTempFile(temporary, target))
            assertFalse(temporary.exists())
            assertEquals("complete-frame", target.readText())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun doesNotOverwriteExistingFrameFile() {
        val directory = File(System.getProperty("java.io.tmpdir"), "nnbot-frame-commit-${System.nanoTime()}")
        assertTrue(directory.mkdirs())
        try {
            val temporary = File(directory, "frame_1_100.jpg.tmp").apply { writeText("new-frame") }
            val target = File(directory, "frame_1_100.jpg").apply { writeText("old-frame") }

            assertFalse(DiagnosticStore.commitFrameTempFile(temporary, target))
            assertEquals("old-frame", target.readText())
            assertTrue(temporary.exists())
        } finally {
            directory.deleteRecursively()
        }
    }
}
