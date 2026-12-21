package com.nbbot

import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MinimapGeometryOverlapDiagnosticTest {
    @Test fun firstValidFrameWarmsUpAndSecondFrameReportsRecordedMarkerLightingPair() {
        MinimapGeometryOverlapDiagnostic.reset()

        val first = MinimapGeometryOverlapDiagnostic.observe(
            "frame_81_000.jpg", "geometry_candidate_extracted", mask81()
        )
        val second = MinimapGeometryOverlapDiagnostic.observe(
            "frame_82_800.jpg", "geometry_candidate_extracted", mask82()
        )

        assertEquals("geometry_overlap_warmup", first["status"])
        assertEquals("FIRST_CONFIRMED_GEOMETRY_FRAME", first["reason"])
        assertEquals("geometry_overlap_computed", second["status"])
        assertEquals("frame_81_000.jpg", second["source_frame"])
        assertEquals("frame_82_800.jpg", second["target_frame"])
        assertEquals(491, second["source_candidate_cells"])
        assertEquals(506, second["target_candidate_cells"])
        assertEquals(491, second["intersection_cells"])
        assertEquals(506, second["union_cells"])
        assertEquals(0.9703557312252964, second.double("iou"), 1e-12)
        assertEquals(1.0, second.double("smaller_mask_containment"), 1e-12)
        assertEquals(0.9849548645937813, second.double("dice_coefficient"), 1e-12)
        assertSafetyContract(second)
    }

    @Test fun differentLayoutPairProducesLowOverlapMetricsWithoutARegistrationDecision() {
        MinimapGeometryOverlapDiagnostic.reset()
        MinimapGeometryOverlapDiagnostic.observe(
            "frame_82_800.jpg", "geometry_candidate_extracted", mask82()
        )

        val result = MinimapGeometryOverlapDiagnostic.observe(
            "frame_84_600.jpg", "geometry_candidate_extracted", mask84()
        )

        assertEquals("geometry_overlap_computed", result["status"])
        assertEquals(506, result["source_candidate_cells"])
        assertEquals(550, result["target_candidate_cells"])
        assertEquals(249, result["intersection_cells"])
        assertEquals(807, result["union_cells"])
        assertEquals(0.30855018587360594, result.double("iou"), 1e-12)
        assertEquals(0.49209486166007904, result.double("smaller_mask_containment"), 1e-12)
        assertEquals(0.92, result.double("area_ratio"), 1e-12)
        assertSafetyContract(result)
    }

    @Test fun partialVisibilityPairReportsOverlapEvenWhenOrbMayHaveTooFewMatches() {
        MinimapGeometryOverlapDiagnostic.reset()
        MinimapGeometryOverlapDiagnostic.observe(
            "frame_84_600.jpg", "geometry_candidate_extracted", mask84()
        )

        val result = MinimapGeometryOverlapDiagnostic.observe(
            "frame_86_400.jpg", "geometry_candidate_extracted", mask86()
        )

        assertEquals("geometry_overlap_computed", result["status"])
        assertEquals(550, result["source_candidate_cells"])
        assertEquals(696, result["target_candidate_cells"])
        assertEquals(471, result["intersection_cells"])
        assertEquals(775, result["union_cells"])
        assertEquals(0.607741935483871, result.double("iou"), 1e-12)
        assertEquals(0.8563636363636363, result.double("smaller_mask_containment"), 1e-12)
        assertEquals(0.7902298850574713, result.double("area_ratio"), 1e-12)
        assertSafetyContract(result)
    }

    @Test fun missingOrUnconfirmedGeometryBreaksTheComparisonSequence() {
        MinimapGeometryOverlapDiagnostic.reset()
        MinimapGeometryOverlapDiagnostic.observe(
            "frame_81_000.jpg", "geometry_candidate_extracted", mask81()
        )

        val unavailable = MinimapGeometryOverlapDiagnostic.observe(
            "frame_82_800.jpg", "geometry_unavailable", mask82()
        )
        val next = MinimapGeometryOverlapDiagnostic.observe(
            "frame_84_600.jpg", "geometry_candidate_extracted", mask84()
        )

        assertEquals("geometry_overlap_unavailable", unavailable["status"])
        assertEquals("GEOMETRY_NOT_CONFIRMED", unavailable["reason"])
        assertEquals("geometry_overlap_warmup", next["status"])
        assertEquals("FIRST_CONFIRMED_GEOMETRY_FRAME", next["reason"])
    }

    @Test fun malformedAndEmptyMasksClearTheTemporalBaseline() {
        MinimapGeometryOverlapDiagnostic.reset()
        MinimapGeometryOverlapDiagnostic.observe(
            "frame_81_000.jpg", "geometry_candidate_extracted", listOf("10", "01")
        )

        val ragged = MinimapGeometryOverlapDiagnostic.observe(
            "frame_82_800.jpg", "geometry_candidate_extracted", listOf("10", "0")
        )
        assertEquals("geometry_overlap_unavailable", ragged["status"])
        assertEquals("MASK_ROWS_RAGGED", ragged["reason"])

        val nonBinary = MinimapGeometryOverlapDiagnostic.observe(
            "frame_84_600.jpg", "geometry_candidate_extracted", listOf("10", "0x")
        )
        assertEquals("geometry_overlap_unavailable", nonBinary["status"])
        assertEquals("MASK_ROWS_NON_BINARY", nonBinary["reason"])

        val empty = MinimapGeometryOverlapDiagnostic.observe(
            "frame_86_400.jpg", "geometry_candidate_extracted", listOf("00", "00")
        )
        assertEquals("geometry_overlap_unavailable", empty["status"])
        assertEquals("EMPTY_CANDIDATE_MASK", empty["reason"])

        val next = MinimapGeometryOverlapDiagnostic.observe(
            "frame_87_000.jpg", "geometry_candidate_extracted", listOf("10", "01")
        )
        assertEquals("geometry_overlap_warmup", next["status"])
    }

    @Test fun dimensionChangeReanchorsInsteadOfComparingIncompatibleGrids() {
        MinimapGeometryOverlapDiagnostic.reset()
        MinimapGeometryOverlapDiagnostic.observe(
            "frame_a.jpg", "geometry_candidate_extracted", listOf("10", "01")
        )

        val changed = MinimapGeometryOverlapDiagnostic.observe(
            "frame_b.jpg", "geometry_candidate_extracted", listOf("101")
        )
        val following = MinimapGeometryOverlapDiagnostic.observe(
            "frame_c.jpg", "geometry_candidate_extracted", listOf("110")
        )

        assertEquals("geometry_overlap_reanchored", changed["status"])
        assertEquals("MASK_GRID_DIMENSIONS_CHANGED", changed["reason"])
        assertEquals("geometry_overlap_computed", following["status"])
        assertEquals("frame_b.jpg", following["source_frame"])
        assertEquals(2, following["intersection_cells"])
        assertEquals(3, following["union_cells"])
    }

    @Test fun missingFrameNameCannotCreateAnUntraceableComparison() {
        MinimapGeometryOverlapDiagnostic.reset()
        val result = MinimapGeometryOverlapDiagnostic.observe(
            null, "geometry_candidate_extracted", listOf("10", "01")
        )
        assertEquals("geometry_overlap_unavailable", result["status"])
        assertEquals("INVALID_FRAME_NAME", result["reason"])
    }

    @Test fun resetStartsANewIndependentSequence() {
        MinimapGeometryOverlapDiagnostic.reset()
        MinimapGeometryOverlapDiagnostic.observe(
            "frame_81_000.jpg", "geometry_candidate_extracted", mask81()
        )
        MinimapGeometryOverlapDiagnostic.reset()

        val result = MinimapGeometryOverlapDiagnostic.observe(
            "frame_82_800.jpg", "geometry_candidate_extracted", mask82()
        )

        assertEquals("geometry_overlap_warmup", result["status"])
    }

    private fun assertSafetyContract(result: Map<String, Any?>) {
        assertEquals("NORMALIZED_MINIMAP_VIEWPORT_GRID", result["coordinate_space"])
        assertEquals("DIRECT_GRID_NO_WARP", result["alignment"])
        assertEquals(true, result["diagnostic_only"])
        assertEquals("NONE", result["registration_decision"])
        assertEquals(false, result["world_map_ready"])
        assertEquals(false, result["world_map_merge_allowed"])
    }

    private fun Map<String, Any?>.double(key: String): Double =
        (this[key] as Number).toDouble()

    private fun decodeMask(encoded: String): List<String> {
        val bytes = Base64.getDecoder().decode(encoded)
        assertEquals(48 * 48 / 8, bytes.size)
        val bits = buildString(48 * 48) {
            for (byte in bytes) {
                for (bit in 7 downTo 0) append(if ((byte.toInt() ushr bit) and 1 == 1) '1' else '0')
            }
        }
        return (0 until 48).map { row -> bits.substring(row * 48, (row + 1) * 48) }
    }

    private fun mask81() = decodeMask(
        "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAACAAAAAAAWAAAAAAAeAAAAAAA+AAAAAAA+AAAAAAB+AAAAAAH+AAAAAAH+AAAAAAP/AAAAAAf/gAAAAA//wAAAAA//wAAAAB//4AAAAD//8AAAAH//+AAAAP///AAAAP///gAAAP///8AAAP///4AAAP///4AAAP///4AAAP///8AAAP///gAAAP///AAAAP///AAAAP///AAAAP///AAAAP///AAAAP///AAAAH//+AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"
    )

    private fun mask82() = decodeMask(
        "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAACAAAAAAAWAAAAAAAeAAAAAAF+AAAAAAb+AAAAAAf+AAAAAAP+AAAAAAv+AAAAAAf/AAAAAA//gAAAAA//wAAAAA//wAAAAB//4AAAAD//8AAAAH//+AAAAP///AAAAP///gAAAP///8AAAP///4AAAP///4AAAP///4AAAP///8AAAP///gAAAP///AAAAP///AAAAP///AAAAP///AAAAP///AAAAP///AAAAH//+AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"
    )

    private fun mask84() = decodeMask(
        "CD/8AAAACB///AAACA///AAACA///AAACAv//AAACAH/+AAACAD/+AAACAD/5AAACAA/8AAACAA/+AAADAA/8AAAB///+AAAAAAH/AAAAAAH6AAAAAAD4AAAAAAB4AAAAAAB4AAAAAAB4AAAAAAB4AAAAAAB4AAAAAAD4AAAAAAH4AAAAAAP4AAAAAAP8AAAAAA/+AAAAAA//AAAAAB//gAAAAD//wAAAAH//4AAAAH//4AAAAH///AAAAH//+AAAAH//+AAAAH///AAAAH//4AAAAH//4AAAAH//4AAAAH//4AAAAH//4AAAAH//wAAAAD//gAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"
    )

    private fun mask86() = decodeMask(
        "H//4A8/4H//8B8/4H//////IH//////IH/////+IH////wAIH///wgAIH///wAAIH///wAAIH///wAAIH///wQAYD///wZ/wAAADwAAAAAADwAAAAAADwAAAAAADwAAAAAADwAAAAAADwAAAAAADwAAAAAAHwAAAAAAPwAAAAAAfwAAAAAAf4AAAAAA/8AAAAAB/+AAAAAD//AAAAAH//gAAAAP//gAAAAP//wAAAAP//8AAAAP//8AAAAP//8AAAAP//8AAAAP//wAAAAP//gAAAAP//gAAAAP//gAAAAH//gAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"
    )
}
