package com.nbbot

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DiagnosticVisualizerTest {
    @Test
    fun resolvesSessionDirectoryFromOriginalFramePath() {
        val session = File("/tmp/diagnostics/session-1")
        val sourceFrame = File(session, "frames/original/frame_1_100.jpg")

        assertEquals(session, DiagnosticVisualizer.resolveSessionDirectory(sourceFrame))
    }

    @Test
    fun rejectsFrameOutsideExpectedOriginalDirectory() {
        val sourceFrame = File("/tmp/diagnostics/session-1/frames/minimap/frame_1_100.jpg")

        assertNull(DiagnosticVisualizer.resolveSessionDirectory(sourceFrame))
    }
}
