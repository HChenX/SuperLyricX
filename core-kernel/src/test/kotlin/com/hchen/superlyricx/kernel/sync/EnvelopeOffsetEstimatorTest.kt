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
import com.hchen.superlyricx.kernel.model.LyricWord
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class EnvelopeOffsetEstimatorTest {

    @Test
    fun `recovers known timeline offset from vocal band bursts`() {
        val sampleRate = 16_000
        val durationSec = 10
        val pcm = FloatArray(sampleRate * durationSec)

        // Lyric document says vocals occur at [2500..4000] and [6500..8500]
        // True audio has vocal-band energy shifted by +1200ms earlier in playback:
        // i.e. playback t=1300..2800 corresponds to lyric t=2500..4000 -> offsetMs = +1200ms
        val doc = LyricDoc(
            lines = listOf(
                LyricLine(startMs = 2_500L, endMs = 4_000L, text = "Line 1"),
                LyricLine(startMs = 6_500L, endMs = 8_500L, text = "Line 2"),
            ),
            durationMs = 12_000L,
        )

        val trueOffsetMs = 1_200L
        for (i in pcm.indices) {
            val tMs = (i * 1000L) / sampleRate
            val lyricT = tMs + trueOffsetMs
            val inVocal = (lyricT in 2_500L until 4_000L) || (lyricT in 6_500L until 8_500L)
            pcm[i] = if (inVocal) {
                (0.7 * sin(2.0 * PI * 900.0 * i / sampleRate)).toFloat()
            } else {
                // Low-frequency bass (80Hz) outside vocal band should be filtered out
                (0.2 * sin(2.0 * PI * 80.0 * i / sampleRate)).toFloat()
            }
        }

        val estimate = EnvelopeOffsetEstimator.estimate(
            pcmMono = pcm,
            sampleRate = sampleRate,
            windowStartMs = 0L,
            doc = doc,
            maxShiftMs = 4_000L,
        )

        assertTrue(estimate.accepted, "Expected accepted estimate, got $estimate")
        assertTrue(
            abs(estimate.offsetMs - trueOffsetMs) <= 100L,
            "Expected offset near $trueOffsetMs, got ${estimate.offsetMs}",
        )
    }

    @Test
    fun `rejects silence or constant audio without false offset`() {
        val pcm = FloatArray(16_000 * 6)
        val doc = LyricDoc(
            lines = listOf(LyricLine(1_000L, 4_000L, "Hello")),
            durationMs = 10_000L,
        )
        val estimate = EnvelopeOffsetEstimator.estimate(pcm, 16_000, 0L, doc)
        assertFalse(estimate.accepted)
        assertEquals(0L, estimate.offsetMs)
    }

    @Test
    fun `rejects ambiguous periodic signal with multiple equal peaks`() {
        val sampleRate = 16_000
        val pcm = FloatArray(sampleRate * 8)
        // Repeating 1s on / 1s off periodic pattern matches identically at +0ms, +2000ms, -2000ms
        for (i in pcm.indices) {
            val tMs = (i * 1000L) / sampleRate
            if ((tMs / 1000L) % 2L == 0L) {
                pcm[i] = (0.6 * sin(2.0 * PI * 1000.0 * i / sampleRate)).toFloat()
            }
        }
        val lines = (0 until 10).map { k ->
            LyricLine(k * 2000L, k * 2000L + 1000L, "Beat $k")
        }
        val estimate = EnvelopeOffsetEstimator.estimate(pcm, sampleRate, 0L, LyricDoc(lines), maxShiftMs = 4_000L)
        assertFalse(estimate.accepted, "Periodic multi-peak correlation should be rejected: $estimate")
        assertEquals(0L, estimate.offsetMs)
    }

    @Test
    fun `rejects continuous back-to-back lyrics shifted into intro edge`() {
        val sampleRate = 16_000
        val pcm = FloatArray(sampleRate * 6) { i ->
            val tMs = (i * 1000L) / sampleRate
            // Ramp vocal energy partway through window (simulating singing louder in chorus)
            val amp = if (tMs < 2_000L) 0.1 else 0.7
            (amp * sin(2.0 * PI * 900.0 * i / sampleRate)).toFloat()
        }
        // Back-to-back normalized lines with zero gap between them (like QRC/KRC body)
        val doc = LyricDoc(
            lines = listOf(
                LyricLine(startMs = 16_523L, endMs = 23_627L, text = "Line A"),
                LyricLine(startMs = 23_627L, endMs = 30_763L, text = "Line B"),
                LyricLine(startMs = 30_763L, endMs = 38_000L, text = "Line C"),
            ),
            durationMs = 232_000L,
        )
        val estimate = EnvelopeOffsetEstimator.estimate(
            pcmMono = pcm,
            sampleRate = sampleRate,
            windowStartMs = 21_000L,
            doc = doc,
            maxShiftMs = 8_000L,
        )
        assertFalse(estimate.accepted, "Intro-edge shift on continuous lyrics must be rejected: $estimate")
        assertEquals(0L, estimate.offsetMs)
    }

    @Test
    fun `findCalibrationWindowStartMs skips credit intro and lands near vocal onset`() {
        val doc = LyricDoc(
            lines = listOf(
                LyricLine(0L, 9_569L, "One Last Kiss - 宇多田光"),
                LyricLine(9_570L, 14_675L, "词：宇多田ヒカル"),
                LyricLine(14_675L, 20_698L, "曲：宇多田ヒカル"),
                LyricLine(
                    startMs = 20_699L,
                    endMs = 23_011L,
                    text = "初めてのルーブルは",
                    words = listOf(LyricWord("初めてのルーブルは", 20_699L, 22_434L)),
                ),
                LyricLine(
                    startMs = 23_011L,
                    endMs = 25_100L,
                    text = "なんてことはなかったわ",
                    words = listOf(LyricWord("なんてことはなかったわ", 23_011L, 24_700L)),
                ),
            ),
            title = "One Last Kiss",
            artist = "宇多田光",
            durationMs = 252_027L,
        )

        val target = EnvelopeOffsetEstimator.findCalibrationWindowStartMs(doc, fromPosMs = 3_000L, windowMs = 6_000L)
        assertNotNull(target, "Should locate a vocal contrast window around vocal entry")
        assertTrue(target!! >= 16_000L && target <= 21_000L, "Expected target near vocal onset (~18s), got $target")
    }

    @Test
    fun `bluetooth aligner locks offset on two agreeing lines and ignores small ticker deadband`() {
        val doc = LyricDoc(
            lines = listOf(
                LyricLine(0L, 9_569L, "One Last Kiss - 宇多田光"),
                LyricLine(20_699L, 23_011L, "初めてのルーブルは"),
                LyricLine(23_011L, 25_100L, "なんてことはなかったわ"),
                LyricLine(25_100L, 26_942L, "私だけのモナリザ"),
                LyricLine(55_000L, 58_000L, "Oh oh oh oh oh"),
                LyricLine(63_000L, 66_000L, "Oh oh oh oh oh"),
            ),
            title = "One Last Kiss (最后一吻)",
            artist = "宇多田光",
        )

        val aligner = BluetoothLyricOffsetAligner()
        aligner.reset(doc)
        // Small 160ms Bluetooth ticker delay -> within 350ms deadband, should not emit jitter
        assertNull(aligner.onLyricFrame("初めてのルーブルは\n第一次参观卢浮宫", 20_859L))
        assertNull(aligner.onLyricFrame("なんてことはなかったわ\n却并不觉得震撼", 23_172L))

        // Real -1800ms offset (player sings 1.8s later than doc)
        aligner.reset(doc)
        assertNull(aligner.onLyricFrame("初めてのルーブルは", 22_500L))
        val locked = aligner.onLyricFrame("なんてことはなかったわ", 24_810L)
        assertNotNull(locked)
        assertTrue(abs(locked!! - (-1_800L)) <= 20L, "Expected ~-1800ms, got $locked")

        // Repeated chorus line within +/-15s must be ignored as ambiguous
        aligner.reset(doc)
        assertNull(aligner.onLyricFrame("Oh oh oh oh oh", 56_000L))
        assertNull(aligner.onLyricFrame("Oh oh oh oh oh", 64_000L))
    }
}
