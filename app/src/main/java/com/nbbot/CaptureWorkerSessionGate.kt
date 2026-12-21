package com.nbbot

/**
 * Process-wide gate that prevents a new capture session from starting while a
 * previous HandlerThread is still draining an in-flight frame.
 */
internal class CaptureWorkerSessionGate {
    private val lock = Any()
    private var activeWorker: Thread? = null
    private var startInProgress = false

    fun hasLiveWorker(): Boolean = synchronized(lock) {
        startInProgress || activeWorker?.isAlive == true
    }

    fun reserveStart(): Boolean = synchronized(lock) {
        if (startInProgress || activeWorker?.isAlive == true) {
            false
        } else {
            activeWorker = null
            startInProgress = true
            true
        }
    }

    fun attachAndStart(worker: Thread) = synchronized(lock) {
        check(startInProgress) { "Capture start was not reserved" }
        activeWorker = worker
        try {
            worker.start()
        } finally {
            startInProgress = false
        }
    }

    fun releaseStartReservation() = synchronized(lock) {
        startInProgress = false
    }
}
