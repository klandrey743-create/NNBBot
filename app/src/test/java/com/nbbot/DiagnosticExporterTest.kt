package com.nbbot

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticExporterTest {
    @Test fun reportsTheLatestConfirmedSingleFrameCandidateMap() {
        val session = Files.createTempDirectory("nnbbot-map-report").toFile()
        try {
            val image = File(session, "frames/bot_map/map_state.png")
            image.parentFile?.mkdirs()
            image.writeBytes(byteArrayOf(1, 2, 3))

            val fields = DiagnosticExporter.mapStateReportFields(session)

            assertEquals(true, fields["bot_map_state_image_present"])
            assertEquals("frames/bot_map/map_state.png", fields["bot_map_state_image"])
            assertEquals(
                "SINGLE_FRAME_ONLY_PAN_ZOOM_NOT_REGISTERED",
                fields["map_registration_status"]
            )
        } finally {
            session.deleteRecursively()
        }
    }

    @Test fun exportsPairwiseRegistrationAuditFromFrameJson() {
        val session = Files.createTempDirectory("nnbbot-registration-audit").toFile()
        try {
            val directory = File(session, "frames/bot_map")
            directory.mkdirs()
            File(directory, "frame_01_100_map.json").writeText(
                """{"source_frame":"frames/original/frame_01_100.jpg","pairwise_registration":{"status":"registration_candidate","reason":"QUALITY_GATE_PASSED","accepted_for_diagnostics":true,"source_frame":"frame_00_000.jpg","target_frame":"frame_01_100.jpg","transform_2x3":[[1.0,0.0,4.0],[0.0,1.0,2.0]],"pairwise_correspondences_sample":[[1,2,3,4,1,12.5]],"inlier_count":32,"inlier_ratio":0.8,"scale":1.0,"inlier_grid_cell_count":5,"anchor_chain_audit":{"status":"chain_continues","anchor_frame":"frame_00_000.jpg","last_frame":"frame_01_100.jpg","edge_count":1,"direct_comparison":{"status":"comparison_available","rms_disagreement_px":2.5,"max_disagreement_px":4.0,"scale_delta":0.01,"rotation_delta_degrees":0.5}}},"geometry_overlap_audit":{"status":"geometry_overlap_computed","reason":"DIRECT_UNALIGNED_GRID_OVERLAP","source_frame":"frame_00_000.jpg","target_frame":"frame_01_100.jpg","iou":0.9703,"smaller_mask_containment":1.0,"diagnostic_only":true,"registration_decision":"NONE","world_map_ready":false,"world_map_merge_allowed":false}}"""
            )
            File(directory, "frame_02_200_map.json").writeText(
                """{"source_frame":"frames/original/frame_02_200.jpg","pairwise_registration":{"status":"registration_candidate","reason":"QUALITY_GATE_PASSED","accepted_for_diagnostics":true,"source_frame":"frame_01_100.jpg","target_frame":"frame_02_200.jpg","transform_2x3":[[1.0,0.0,3.0],[0.0,1.0,1.0]],"inlier_count":28,"inlier_ratio":0.7,"scale":1.0,"inlier_grid_cell_count":6}}"""
            )
            File(directory, "frame_03_300_map.json").writeText(
                """{"source_frame":"frames/original/frame_03_300.jpg","pairwise_registration":{"status":"registration_rejected","reason":"TOO_FEW_INLIERS","accepted_for_diagnostics":false,"inlier_count":2}}"""
            )

            val audit = DiagnosticExporter.createRegistrationAudit(session)
            val summary = audit.getJSONObject("summary")
            assertEquals(3, summary.getInt("frame_registration_count"))
            assertEquals(2, summary.getInt("candidate_count"))
            assertEquals(1, summary.getInt("rejected_count"))
            assertEquals(3, audit.getJSONArray("frames").length())
            val firstFrame = audit.getJSONArray("frames").getJSONObject(0)
            assertEquals("frame_00_000.jpg", firstFrame.getString("source_frame"))
            assertEquals(1, firstFrame.getJSONArray("pairwise_correspondences_sample").length())
            val anchorAudit = firstFrame.getJSONObject("anchor_chain_audit")
            assertEquals("chain_continues", anchorAudit.getString("status"))
            assertEquals("comparison_available", anchorAudit.getJSONObject("direct_comparison").getString("status"))
            val geometryAudit = firstFrame.getJSONObject("geometry_overlap_audit")
            assertEquals("geometry_overlap_computed", geometryAudit.getString("status"))
            assertEquals(0.9703, geometryAudit.getDouble("iou"), 0.0)
            assertEquals(true, geometryAudit.getBoolean("diagnostic_only"))
            assertEquals("NONE", geometryAudit.getString("registration_decision"))
            val anchorSummary = summary.getJSONObject("anchor_chain_comparison_summary")
            assertEquals(1, anchorSummary.getInt("comparison_available_count"))
            assertEquals(true, anchorSummary.getBoolean("independent_anchor_comparison_available"))
            assertEquals(2.5, anchorSummary.getJSONObject("comparison_metric_summary")
                .getJSONObject("rms_disagreement_px").getDouble("median"), 0.0)
            val exportedTransform = firstFrame.getJSONArray("transform_2x3")
            assertEquals(2, exportedTransform.length())
            assertEquals(3, exportedTransform.getJSONArray(0).length())
            val persistedAudit = org.json.JSONObject(File(session, "registration_audit.json").readText())
            assertEquals(
                3,
                persistedAudit.getJSONArray("frames").getJSONObject(0)
                    .getJSONArray("transform_2x3").getJSONArray(1).length()
            )
            assertEquals(
                "comparison_available",
                persistedAudit.getJSONArray("frames").getJSONObject(0)
                    .getJSONObject("anchor_chain_audit").getJSONObject("direct_comparison").getString("status")
            )
            val chain = summary.getJSONObject("transform_chain_audit")
            assertEquals(1, chain.getInt("segment_count"))
            assertEquals(2, chain.getJSONArray("segments").getJSONObject(0).getInt("edge_count"))
            assertEquals(false, audit.getBoolean("world_map_merge_allowed"))
            assertEquals(false, audit.getBoolean("world_map_ready"))
            assertTrue(File(session, "registration_audit.json").isFile)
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
