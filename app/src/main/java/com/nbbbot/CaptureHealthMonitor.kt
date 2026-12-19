package com.nbbot

/** Tracks whether screen frames are still being saved while excluding intentional pauses. */
internal class CaptureHealthMonitor(private val stallTimeoutMs: Long) {
    data class Snapshot(
        val active: Boolean,
        val paused: Boolean,
        val stalled: Boolean,
        val totalDurationMs: Long,
        val activeDurationMs: Long,
        val pausedDurationMs: Long,
        val lastFrameAgeMs: Long
    )

    private var startedAtMs: Long? = null
    private var activeSegmentStartedAtMs: Long? = null
    private var pauseStartedAtMs: Long? = null
    private var lastFrameAtMs: Long? = null
    private var accumulatedActiveMs = 0L
    private var accumulatedPausedMs = 0L
    private var active = false
    private var paused = false
    private var stalled = false

    @Synchronized
    fun start(nowMs: Long) {
        startedAtMs = nowMs
        activeSegmentStartedAtMs = nowMs
        pauseStartedAtMs = null
        lastFrameAtMs = nowMs
        accumulatedActiveMs = 0L
        accumulatedPausedMs = 0L
        active = true
        paused = false
        stalled = false
    }

    @Synchronized
    fun pause(nowMs: Long) {
        if (!active || paused) return
        activeSegmentStartedAtMs?.let { accumulatedActiveMs += (nowMs - it).coerceAtLeast(0L) }
        activeSegmentStartedAtMs = null
        pauseStartedAtMs = nowMs
        paused = true
        stalled = false
    }

    @Synchronized
    fun resume(nowMs: Long) {
        if (!active || !paused) return
        pauseStartedAtMs?.let { accumulatedPausedMs += (nowMs - it).coerceAtLeast(0L) }
        pauseStartedAtMs = null
        activeSegmentStartedAtMs = nowMs
        lastFrameAtMs = nowMs
        paused = false
        stalled = false
    }

    /** Returns true only when this saved frame recovers a previously stalled stream. */
    @Synchronized
    fun onFrameSaved(nowMs: Long): Boolean {
        if (!active || paused) return false
        val recovered = stalled
        lastFrameAtMs = nowMs
        stalled = false
        return recovered
    }

    /** Returns true once when the saved-frame stream crosses the stall threshold. */
    @Synchronized
    fun markStalledIfNeeded(nowMs: Long): Boolean {
        if (!active || paused || stalled) return false
        val lastFrame = lastFrameAtMs ?: activeSegmentStartedAtMs ?: startedAtMs ?: return false
        if (nowMs - lastFrame < stallTimeoutMs) return false
        stalled = true
        return true
    }

    @Synchronized
    fun snapshot(nowMs: Long): Snapshot {
        val start = startedAtMs ?: nowMs
        val activeMs = accumulatedActiveMs + if (active && !paused) {
            (nowMs - (activeSegmentStartedAtMs ?: nowMs)).coerceAtLeast(0L)
        } else 0L
        val pausedMs = accumulatedPausedMs + if (active && paused) {
            (nowMs - (pauseStartedAtMs ?: nowMs)).coerceAtLeast(0L)
        } else 0L
        val lastFrame = lastFrameAtMs ?: nowMs
        return Snapshot(
            active = active,
            paused = paused,
            stalled = stalled,
            totalDurationMs = (nowMs - start).coerceAtLeast(0L),
            activeDurationMs = activeMs,
            pausedDurationMs = pausedMs,
            lastFrameAgeMs = (nowMs - lastFrame).coerceAtLeast(0L)
        )
    }

    @Synchronized
    fun stop(nowMs: Long): Snapshot {
        if (active) {
            if (paused) {
                pauseStartedAtMs?.let { accumulatedPausedMs += (nowMs - it).coerceAtLeast(0L) }
            } else {
                activeSegmentStartedAtMs?.let { accumulatedActiveMs += (nowMs - it).coerceAtLeast(0L) }
            }
        }
        active = false
        paused = false
        activeSegmentStartedAtMs = null
        pauseStartedAtMs = null
        return snapshot(nowMs)
    }
}
