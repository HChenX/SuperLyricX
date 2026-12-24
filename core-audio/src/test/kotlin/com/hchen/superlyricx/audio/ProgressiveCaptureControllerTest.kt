package com.hchen.superlyricx.audio

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ProgressiveCaptureControllerTest {

    private class FakePcmSource(
        private val data: FloatArray,
        override val sampleRate: Int = 16_000,
    ) : AudioPcmSource {
        var cursor = 0
        var closed = false
        override fun start(): Boolean = true
        override fun read(dst: FloatArray, offset: Int, length: Int): Int {
            if (cursor >= data.size) return 0
            val n = length.coerceAtMost(data.size - cursor)
            System.arraycopy(data, cursor, dst, offset, n)
            cursor += n
            return n
        }

        override fun close() {
            closed = true
        }
    }

    @Test
    fun `ring buffer overwrites oldest samples cleanly and computes rms`() {
        val ring = PcmRingBuffer(capacitySamples = 4)
        ring.append(floatArrayOf(1f, 2f, 3f))
        assertEquals(3, ring.availableSamples())
        ring.append(floatArrayOf(4f, 5f, 6f))
        assertEquals(4, ring.availableSamples())
        val snap = ring.snapshotLatest()
        assertEquals(listOf(3f, 4f, 5f, 6f), snap.toList())
        ring.clear()
        assertEquals(0, ring.availableSamples())
    }

    @Test
    fun `skips silent intro, stops immediately on 3s hit, and closes source`() {
        val sr = 16_000
        // 2s silence followed by 8s loud signal
        val pcm = FloatArray(sr * 10) { i -> if (i < sr * 2) 0f else 0.5f }
        val source = FakePcmSource(pcm, sr)
        val controller = ProgressiveCaptureController(sampleRate = sr)

        val stages = ArrayList<Int>()
        val hit = controller.capture(
            epoch = 7L,
            source = source,
            playbackPositionProvider = { 12_000L },
        ) { window ->
            stages += window.stageIndex
            assertEquals(7L, window.epoch)
            assertEquals(12_000L, window.windowStartPlaybackPosMs)
            assertEquals(sr * 3, window.pcmMono.size)
            true // Match found at 3s -> stop immediately
        }

        assertTrue(hit)
        assertEquals(listOf(0), stages)
        assertTrue(source.closed)
        assertFalse(controller.isCapturing)
        // Stopped shortly after 2s silence + 3s signal = 5s (well before reading all 10s)
        assertTrue(source.cursor <= sr * 6)
    }

    @Test
    fun `progresses 3s, 5s, 8s when earlier windows miss and stops at 8s`() {
        val sr = 16_000
        val pcm = FloatArray(sr * 12) { 0.4f }
        val source = FakePcmSource(pcm, sr)
        val controller = ProgressiveCaptureController(sampleRate = sr)

        val lengths = ArrayList<Int>()
        val hit = controller.capture(
            epoch = 1L,
            source = source,
            playbackPositionProvider = { 0L },
        ) { window ->
            lengths += window.pcmMono.size
            false
        }

        assertFalse(hit)
        assertEquals(listOf(sr * 3, sr * 5, sr * 8), lengths)
        assertTrue(source.closed)
    }

    @Test
    fun `aborts cleanly when audio stays silent past maxSilentWaitMs`() {
        val sr = 16_000
        val pcm = FloatArray(sr * 10) // all zeros
        val source = FakePcmSource(pcm, sr)
        val controller = ProgressiveCaptureController(sampleRate = sr, maxSilentWaitMs = 2_000L)

        var invoked = 0
        val hit = controller.capture(
            epoch = 2L,
            source = source,
            playbackPositionProvider = { 0L },
        ) {
            invoked++
            false
        }

        assertFalse(hit)
        assertEquals(0, invoked)
        assertTrue(source.closed)
        assertTrue(source.cursor <= sr * 3)
    }
}
