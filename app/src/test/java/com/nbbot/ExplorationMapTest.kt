package com.nbbot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExplorationMapTest {
    private fun confirmedFrame(rows: List<String>, visibleRows: List<String>? = null) = mapOf(
        "status" to "features_extracted",
        "map_presence" to MinimapPresence.PRESENT.name,
        "map_presence_confidence" to 0.95,
        "geometry" to mapOf(
            "status" to "geometry_candidate_extracted",
            "explored_mask_rows" to rows,
            "visible_mask_rows" to (visibleRows ?: List(rows.size) { "0".repeat(rows.first().length) })
        )
    )

    @Test fun latestConfirmedFrameReplacesPreviousViewportMask() {
        val map = ExplorationMap(4)
        assertEquals(4, map.observe(confirmedFrame(listOf("1100", "1100", "0000", "0000"))))
        assertEquals(4, map.observe(confirmedFrame(listOf("0011", "0011", "0000", "0000"))))
        val summary = map.summary()
        assertEquals(2, summary["observations"])
        assertEquals(4, summary["occupied_cells"])
        assertEquals("REPLACE_WITH_LATEST_CONFIRMED_FRAME", summary["merge_policy"])
        val rows = summary["mask_rows"] as List<*>
        assertEquals("0011", rows[0])
        assertEquals("0011", rows[1])
        assertEquals("0000", rows[2])
        assertEquals("0000", rows[3])
    }

    @Test fun repeatedFrameKeepsTheSameLatestSnapshot() {
        val map = ExplorationMap(4)
        val frame = confirmedFrame(listOf("1000", "0000", "0000", "0000"))
        assertEquals(1, map.observe(frame))
        assertEquals(1, map.observe(frame))
        assertEquals(1, map.summary()["occupied_cells"])
        assertEquals(2, map.summary()["observations"])
        assertEquals(1, map.summary()["candidate_cells"])
    }

    @Test fun ignoresFramesWithoutConfirmedMinimapOrGeometry() {
        val map = ExplorationMap(4)
        val frame = confirmedFrame(listOf("1000", "0000", "0000", "0000")).toMutableMap()
        frame["map_presence"] = MinimapPresence.ABSENT.name
        assertEquals(0, map.observe(frame))
        frame["map_presence"] = MinimapPresence.UNKNOWN.name
        assertEquals(0, map.observe(frame))
        frame["map_presence"] = MinimapPresence.PRESENT.name
        frame["map_presence_confidence"] = 0.79
        assertEquals(0, map.observe(frame))
        frame["map_presence_confidence"] = 0.95
        frame["geometry"] = emptyMap<String, Any>()
        assertEquals(0, map.observe(frame))
        assertEquals(0, map.observationCount)
        assertEquals(0, map.summary()["occupied_cells"])
    }

    @Test fun rejectsMalformedMaskRows() {
        val map = ExplorationMap(4)
        assertEquals(0, map.observe(confirmedFrame(listOf("1000", "010", "0000", "0000"))))
        assertEquals(0, map.observationCount)
        assertFalse(map.summary()["world_map_ready"] as Boolean)
        assertTrue((map.summary()["registration_status"] as String).contains("NO_CROSS_FRAME_REGISTRATION"))
    }

    @Test fun emptyGeometryDoesNotEraseLastNonEmptySnapshot() {
        val map = ExplorationMap(4)
        assertEquals(2, map.observe(confirmedFrame(
            listOf("1100", "0000", "0000", "0000")
        )))
        assertEquals(0, map.observe(confirmedFrame(
            listOf("0000", "0000", "0000", "0000")
        )))
        val summary = map.summary()
        assertEquals(1, summary["observations"])
        assertEquals(2, summary["occupied_cells"])
        assertEquals(listOf("1100", "0000", "0000", "0000"), summary["mask_rows"])
    }

    @Test fun latestConfirmedFrameReplacesBothCandidateAndVisibleLayers() {
        val map = ExplorationMap(4)
        assertEquals(2, map.observe(confirmedFrame(
            listOf("1100", "0000", "0000", "0000"),
            listOf("1000", "0000", "0000", "0000")
        )))
        assertEquals(2, map.observe(confirmedFrame(
            listOf("0011", "0000", "0000", "0000"),
            listOf("0010", "0000", "0000", "0000")
        )))
        val summary = map.summary()
        assertEquals(listOf("0011", "0000", "0000", "0000"), summary["mask_rows"])
        assertEquals(listOf("UUVE", "UUUU", "UUUU", "UUUU"), summary["state_rows"])
    }

    @Test fun rejectsVisibleCellsOutsideExploredGeometry() {
        val map = ExplorationMap(4)
        assertEquals(0, map.observe(confirmedFrame(
            listOf("1000", "0000", "0000", "0000"),
            listOf("0100", "0000", "0000", "0000")
        )))
        assertEquals(0, map.observationCount)
        assertEquals(listOf("UUUU", "UUUU", "UUUU", "UUUU"), map.summary()["state_rows"])
    }

    @Test fun unconfirmedFramesDoNotEraseLatestVisibleLayer() {
        val map = ExplorationMap(4)
        map.observe(confirmedFrame(
            listOf("1100", "0000", "0000", "0000"),
            listOf("1000", "0000", "0000", "0000")
        ))
        val absent = confirmedFrame(
            listOf("0000", "0000", "0000", "0000"),
            listOf("0000", "0000", "0000", "0000")
        ).toMutableMap()
        absent["map_presence"] = MinimapPresence.ABSENT.name
        assertEquals(0, map.observe(absent))
        assertEquals(listOf("VEUU", "UUUU", "UUUU", "UUUU"), map.summary()["state_rows"])
    }

}
