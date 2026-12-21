package com.nbbot

import java.util.concurrent.CountDownLatch
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureWorkerSessionGateTest {
    @Test fun rejectsNewSessionUntilPreviousWorkerHasActuallyExited() {
        val gate = CaptureWorkerSessionGate()
        val releaseWorker = CountDownLatch(1)
        assertTrue(gate.reserveStart())

        val worker = Thread {
            try {
                releaseWorker.await()
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        gate.attachAndStart(worker)

        try {
            assertTrue(gate.hasLiveWorker())
            assertFalse(gate.reserveStart())
        } finally {
            releaseWorker.countDown()
        }
        worker.join(2_000L)
        assertFalse(worker.isAlive)
        assertFalse(gate.hasLiveWorker())
        assertTrue(gate.reserveStart())
    }

    @Test fun rejectsConcurrentStartReservations() {
        val gate = CaptureWorkerSessionGate()

        assertTrue(gate.reserveStart())
        assertFalse(gate.reserveStart())
        gate.releaseStartReservation()
        assertTrue(gate.reserveStart())
    }

    @Test fun releasesReservationWhenWorkerStartFails() {
        val gate = CaptureWorkerSessionGate()
        assertTrue(gate.reserveStart())

        val worker = object : Thread() {
            override fun start() {
                throw IllegalStateException("synthetic start failure")
            }
        }
        try {
            gate.attachAndStart(worker)
        } catch (_: IllegalStateException) {
            // Expected: the reservation must still be released by finally.
        }

        assertTrue(gate.reserveStart())
    }
}
