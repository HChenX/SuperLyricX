/*
 * This file is part of SuperLyricX.
 *
 * Copyright (C) 2026 HChenX
 *
 * SuperLyricX is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * SuperLyricX is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with SuperLyricX. If not, see <https://www.gnu.org/licenses/>.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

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
