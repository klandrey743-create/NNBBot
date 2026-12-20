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
    fun translatesComponentBoundsFromContentRoiIntoMinimapCrop() {
        assertEquals(
            listOf(43f, 101f, 55f, 119f),
            DiagnosticVisualizer.componentBoundsInCrop(5f, 5f, 12f, 18f, 38f, 96f)
        )
    }

    @Test
    fun rejectsFrameOutsideExpectedOriginalDirectory() {
        val sourceFrame = File("/tmp/diagnostics/session-1/frames/minimap/frame_1_100.jpg")

        assertNull(DiagnosticVisualizer.resolveSessionDirectory(sourceFrame))
    }
}
