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

package com.hchen.superlyricx.kernel.sync

import com.hchen.superlyricx.kernel.model.LyricDoc
import com.hchen.superlyricx.kernel.model.LyricLine
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.PI
import kotlin.math.sin

class OffsetConsensusTrackerTest {

    @Test
    fun singleThreeSecondGlitchContradictedByZeroLocksSafelyToZero() {
        val tracker = OffsetConsensusTracker()

        // Checkpoint 1: bogus +3000ms spike from intro / repeated riff
        val d1 = tracker.record(
            OffsetObservation(
                windowStartMs = 10_000L,
                offsetMs = 3_000L,
                source = OffsetEvidenceSource.FINGERPRINT,
            )
        )
        assertTrue(d1 is ConsensusDecision.NeedConfirmation, "Single non-zero shot must never lock immediately: $d1")

        // Checkpoint 2 (12s later): confirms true alignment is 0ms
        val d2 = tracker.record(
            OffsetObservation(
                windowStartMs = 22_000L,
                offsetMs = 80L,
                source = OffsetEvidenceSource.FINGERPRINT,
            )
        )
        assertTrue(d2 is ConsensusDecision.Locked)
        assertEquals(0L, (d2 as ConsensusDecision.Locked).offsetMs)
    }

    @Test
    fun twoTimeSeparatedAgreeingWindowsLockMedianOffset() {
        val tracker = OffsetConsensusTracker()

        val d1 = tracker.record(
            OffsetObservation(windowStartMs = 12_000L, offsetMs = 1_850L, source = OffsetEvidenceSource.FINGERPRINT)
        )
        assertTrue(d1 is ConsensusDecision.NeedConfirmation)

        // Too close (< 8s separation) cannot confirm independently
        val dTooClose = tracker.record(
            OffsetObservation(windowStartMs = 14_000L, offsetMs = 1_900L, source = OffsetEvidenceSource.FINGERPRINT)
        )
        assertTrue(dTooClose is ConsensusDecision.NeedConfirmation)

        // Independent window 12s later agrees within +/-400ms
        val d2 = tracker.record(
            OffsetObservation(windowStartMs = 24_000L, offsetMs = 1_950L, source = OffsetEvidenceSource.ENVELOPE, confidence = 0.72)
        )
        assertTrue(d2 is ConsensusDecision.Locked)
        val locked = (d2 as ConsensusDecision.Locked).offsetMs
        assertTrue(locked in 1_850L..1_950L, "Expected median in [1850..1950], got $locked")
    }

    @Test
    fun confidentZeroOnFirstCheckpointLocksImmediately() {
        val tracker = OffsetConsensusTracker()
        val d1 = tracker.record(
            OffsetObservation(windowStartMs = 12_000L, offsetMs = 120L, source = OffsetEvidenceSource.FINGERPRINT)
        )
        assertTrue(d1 is ConsensusDecision.Locked)
        assertEquals(0L, (d1 as ConsensusDecision.Locked).offsetMs)
    }

    @Test
    fun threeDisagreeingNonZeroWindowsFallBackSafelyToZero() {
        val tracker = OffsetConsensusTracker()
        assertTrue(tracker.record(OffsetObservation(10_000L, 3_000L, OffsetEvidenceSource.ENVELOPE, 0.6)) is ConsensusDecision.NeedConfirmation)
        assertTrue(tracker.record(OffsetObservation(22_000L, -2_500L, OffsetEvidenceSource.ENVELOPE, 0.6)) is ConsensusDecision.NeedConfirmation)
        val d3 = tracker.record(OffsetObservation(35_000L, 1_100L, OffsetEvidenceSource.ENVELOPE, 0.6))
        assertTrue(d3 is ConsensusDecision.Locked)
        assertEquals(0L, (d3 as ConsensusDecision.Locked).offsetMs)
    }

    @Test
    fun findBestCalibrationWindowsSkipsHeadGuardAndSpacesCheckpoints() {
        val lines = (0 until 12).map { i ->
            val start = 2_000L + i * 6_000L
            LyricLine(startMs = start, endMs = start + 3_000L, text = "Phrase $i")
        }
        val doc = LyricDoc(lines = lines, durationMs = 80_000L)
        val windows = EnvelopeOffsetEstimator.findBestCalibrationWindows(
            doc = doc,
            fromPosMs = 0L,
            windowMs = 8_000L,
            maxCount = 3,
            minGapMs = 10_000L,
            headGuardMs = 8_000L,
        )
        assertTrue(windows.size >= 2, "Expected >=2 spaced checkpoints, got $windows")
        assertTrue(windows.first() >= 8_000L, "First checkpoint must respect 8s head guard: $windows")
        for (i in 1 until windows.size) {
            assertTrue(windows[i] - windows[i - 1] >= 10_000L, "Checkpoints must be >=10s apart: $windows")
        }
    }

    @Test
    fun verifyOffsetConsistencyRejectsInvertedVocalCandidate() {
        val sr = 16_000
        val pcm = FloatArray(sr * 8) { i ->
            val tMs = (i * 1000L) / sr
            val singing = (tMs in 0L until 2_000L) || (tMs in 4_000L until 6_000L)
            if (singing) (0.7 * sin(2.0 * PI * 900.0 * i / sr)).toFloat() else 0f
        }
        val doc = LyricDoc(
            lines = listOf(
                LyricLine(10_000L, 12_000L, "Line 1"),
                LyricLine(14_000L, 16_000L, "Line 2"),
                LyricLine(18_000L, 20_000L, "Line 3"),
            ),
            durationMs = 30_000L,
        )
        // True alignment is 0ms at windowStart=10_000ms; shifting by +2000ms inverts singing vs silence!
        assertTrue(EnvelopeOffsetEstimator.verifyOffsetConsistency(pcm, sr, 10_000L, doc, 0L))
        assertFalse(EnvelopeOffsetEstimator.verifyOffsetConsistency(pcm, sr, 10_000L, doc, 2_000L))
    }
}
