package com.nbbot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureHealthMonitorTest {
    @Test
    fun detectsMissingFramesOnlyAfterGracePeriodAndRecovers() {
        val monitor = CaptureHealthMonitor(stallTimeoutMs = 8_000L)
        monitor.start(1_000L)

        assertFalse(monitor.markStalledIfNeeded(8_999L))
        assertTrue(monitor.markStalledIfNeeded(9_000L))
        assertFalse(monitor.markStalledIfNeeded(9_100L))
        assertTrue(monitor.onFrameSaved(9_200L))
        assertFalse(monitor.snapshot(9_200L).stalled)
        assertFalse(monitor.markStalledIfNeeded(17_199L))
    }

    @Test
    fun intentionalPauseDoesNotTriggerStallAndResumeRestartsGracePeriod() {
        val monitor = CaptureHealthMonitor(stallTimeoutMs = 8_000L)
        monitor.start(0L)
        monitor.pause(2_000L)

        assertFalse(monitor.markStalledIfNeeded(50_000L))
        monitor.resume(50_000L)
        assertFalse(monitor.markStalledIfNeeded(57_999L))
        assertTrue(monitor.markStalledIfNeeded(58_000L))
    }

    @Test
    fun activeAndPausedDurationsAreTrackedSeparately() {
        val monitor = CaptureHealthMonitor(stallTimeoutMs = 8_000L)
        monitor.start(1_000L)
        monitor.pause(3_000L)
        monitor.resume(8_000L)

        val snapshot = monitor.snapshot(10_000L)
        assertEquals(9_000L, snapshot.totalDurationMs)
        assertEquals(4_000L, snapshot.activeDurationMs)
        assertEquals(5_000L, snapshot.pausedDurationMs)
    }

    @Test
    fun stopFinalizesAnActiveOrPausedSegment() {
        val monitor = CaptureHealthMonitor(stallTimeoutMs = 8_000L)
        monitor.start(1_000L)
        monitor.pause(3_000L)
        monitor.resume(8_000L)
        val stopped = monitor.stop(10_000L)

        assertFalse(stopped.active)
        assertEquals(4_000L, stopped.activeDurationMs)
        assertEquals(5_000L, stopped.pausedDurationMs)
    }

    @Test
    fun repeatedPauseAndResumeCallsDoNotDoubleCountTime() {
        val monitor = CaptureHealthMonitor(stallTimeoutMs = 8_000L)
        monitor.start(0L)
        monitor.pause(1_000L)
        monitor.pause(2_000L)
        monitor.resume(5_000L)
        monitor.resume(6_000L)

        val snapshot = monitor.stop(7_000L)
        assertEquals(3_000L, snapshot.activeDurationMs)
        assertEquals(4_000L, snapshot.pausedDurationMs)
    }
}
