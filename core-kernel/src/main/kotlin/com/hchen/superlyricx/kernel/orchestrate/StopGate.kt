package com.hchen.superlyricx.kernel.orchestrate

enum class PlaybackSignal {
    PLAYING,
    PAUSED,
    ACTIVE,
    STOPPED,
    ERROR,
    UNKNOWN,
    SESSION_GONE,
}

/**
 * Unified stop confirmation state machine.
 *
 * Terminal signals arm a delayed confirmation window; still-playing evidence
 * cancels pending confirmation; [PlaybackSignal.UNKNOWN] (`STATE_NONE`) is neutral
 * and [PlaybackSignal.PAUSED] never arms stop.
 */
class StopGate(
    private val scheduler: Scheduler,
    private val onConfirmed: Runnable,
    private val confirmWindowMs: Long = DEFAULT_CONFIRM_WINDOW_MS,
) {
    fun interface Scheduler {
        fun schedule(delayMs: Long, task: Runnable)
    }

    enum class Decision {
        ARMED,
        CANCELLED,
        IGNORED,
    }

    private val lock = Any()
    private var token = 0L
    private var armed = false

    val isPending: Boolean
        get() = synchronized(lock) { armed }

    fun onSignal(signal: PlaybackSignal): Decision = when (signal) {
        PlaybackSignal.STOPPED,
        PlaybackSignal.ERROR,
        PlaybackSignal.SESSION_GONE -> arm()

        PlaybackSignal.UNKNOWN -> Decision.IGNORED

        PlaybackSignal.PLAYING,
        PlaybackSignal.PAUSED,
        PlaybackSignal.ACTIVE -> cancel()
    }

    fun onEvidence(): Decision = cancel()

    private fun arm(): Decision {
        val current = synchronized(lock) {
            if (armed) return Decision.IGNORED
            armed = true
            ++token
        }
        scheduler.schedule(confirmWindowMs) {
            if (takeConfirmation(current)) onConfirmed.run()
        }
        return Decision.ARMED
    }

    private fun cancel(): Decision = synchronized(lock) {
        if (!armed) return@synchronized Decision.IGNORED
        armed = false
        token++
        Decision.CANCELLED
    }

    private fun takeConfirmation(current: Long): Boolean = synchronized(lock) {
        if (current != token) return@synchronized false
        armed = false
        true
    }

    companion object {
        const val DEFAULT_CONFIRM_WINDOW_MS = 400L
    }
}
