package com.nbbot

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Test

class DiagnosticExporterTest {
    @Test fun reportsThePersistentFixedViewportCandidateMap() {
        val session = Files.createTempDirectory("nnbbot-map-report").toFile()
        try {
            val image = File(session, "frames/bot_map/map_state.png")
            image.parentFile?.mkdirs()
            image.writeBytes(byteArrayOf(1, 2, 3))

            val fields = DiagnosticExporter.mapStateReportFields(session)

            assertEquals(true, fields["bot_map_state_image_present"])
            assertEquals("frames/bot_map/map_state.png", fields["bot_map_state_image"])
            assertEquals(
                "FIXED_VIEWPORT_ONLY_AUTO_ZOOM_NOT_REGISTERED",
                fields["map_registration_status"]
            )
        } finally {
            session.deleteRecursively()
        }
    }

    @Test fun reportsWhenTheMapSnapshotHasNotBeenCreated() {
        val session = Files.createTempDirectory("nnbbot-map-report-empty").toFile()
        try {
            val fields = DiagnosticExporter.mapStateReportFields(session)
            assertEquals(false, fields["bot_map_state_image_present"])
            assertEquals("", fields["bot_map_state_image"])
        } finally {
            session.deleteRecursively()
        }
    }
}
