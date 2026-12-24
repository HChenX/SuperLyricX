package com.hchen.superlyricx.kernel.sync

import com.hchen.superlyricx.kernel.model.LyricDoc
import com.hchen.superlyricx.kernel.model.LyricLine
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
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
}
