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

package com.hchen.superlyricx.kernel.clock

import com.hchen.superlyricx.kernel.orchestrate.PlaybackSignal
import com.hchen.superlyricx.kernel.orchestrate.StopEvidence
import com.hchen.superlyricx.kernel.orchestrate.StopGate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PlaybackClockAndStopGateTest {

    @Test
    fun `playback clock extrapolates with speed and applies calibrated offset`() {
        var now = 1_000L
        val clock = PlaybackClock(durationMs = 200_000L) { now }
        clock.sync(PlaybackStatus.PLAYING, positionMs = 10_000L, speed = 1.5f, positionUpdateTimeMs = 1_000L)

        now = 3_000L
        assertEquals(13_000L, clock.rawPositionAt())
        assertEquals(13_000L, clock.positionAt())

        clock.setOffsetMs(500L)
        assertEquals(13_500L, clock.positionAt())

        clock.setOffsetMs(-2_000L)
        assertEquals(11_000L, clock.positionAt())

        // Frozen on PAUSED
        clock.sync(PlaybackStatus.PAUSED, positionMs = 13_000L, speed = 1.0f, positionUpdateTimeMs = 3_000L)
        now = 10_000L
        assertEquals(11_000L, clock.positionAt())
    }

    @Test
    fun `offset smoother rejects outliers and converges smoothly`() {
        val smoother = OffsetSmoother()
        assertNull(smoother.update(60_000L, highConfidence = true))
        assertEquals(0L, smoother.current())

        val first = smoother.update(1_200L, highConfidence = true)
        assertEquals(1_200L, first)

        // Small jitter ignored
        assertEquals(1_200L, smoother.update(1_240L, highConfidence = true))

        // Low-confidence large jump is clamped
        val next = smoother.update(5_000L, highConfidence = false)!!
        assertTrue(next in 1_201L..2_500L)
    }

    @Test
    fun `stop gate keeps UNKNOWN neutral, never arms on PAUSED, and cancels on evidence`() {
        val tasks = ArrayList<Runnable>()
        var confirmed = 0
        val gate = StopGate(
            scheduler = { _, task -> tasks += task },
            onConfirmed = { confirmed++ },
        )

        assertEquals(StopGate.Decision.IGNORED, gate.onSignal(PlaybackSignal.UNKNOWN))
        assertEquals(StopGate.Decision.IGNORED, gate.onSignal(PlaybackSignal.PAUSED))
        assertFalse(gate.isPending)

        assertEquals(StopGate.Decision.ARMED, gate.onSignal(PlaybackSignal.STOPPED))
        assertTrue(gate.isPending)
        assertEquals(1, tasks.size)

        // Duplicate terminal signal ignored without re-arming
        assertEquals(StopGate.Decision.IGNORED, gate.onSignal(PlaybackSignal.STOPPED))
        assertEquals(1, tasks.size)

        // UNKNOWN during pending stays neutral
        assertEquals(StopGate.Decision.IGNORED, gate.onSignal(PlaybackSignal.UNKNOWN))
        assertTrue(gate.isPending)

        // Playing cancels confirmation
        assertEquals(StopGate.Decision.CANCELLED, gate.onSignal(PlaybackSignal.PLAYING))
        assertFalse(gate.isPending)

        // Executing stale scheduled task does nothing
        tasks.removeAt(0).run()
        assertEquals(0, confirmed)

        // New terminal signal confirms when no cancelling evidence arrives
        assertEquals(StopGate.Decision.ARMED, gate.onSignal(PlaybackSignal.SESSION_GONE))
        tasks.removeAt(0).run()
        assertEquals(1, confirmed)
    }

    @Test
    fun `stop evidence blocks confirmation when new lyric arrives in window`() {
        val evidence = StopEvidence()
        evidence.record()
        evidence.snapshot()
        assertTrue(evidence.isStillValid())

        evidence.record()
        assertFalse(evidence.isStillValid())

        var ran = false
        assertFalse(evidence.confirmIfStillValid { ran = true })
        assertFalse(ran)
    }
}
