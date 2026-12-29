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

package com.hchen.superlyricx.fingerprint

import com.hchen.superlyricx.fingerprint.dsp.AudioPcmUtils
import com.hchen.superlyricx.fingerprint.dsp.Fft
import com.hchen.superlyricx.fingerprint.netease.NeteaseAfpSignatureGenerator
import com.hchen.superlyricx.fingerprint.shazam.ShazamSignatureGenerator
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.zip.CRC32
import java.util.zip.InflaterInputStream
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import kotlin.math.PI
import kotlin.math.sin

class AudioFingerprintEngineTest {

    private fun synthesizeRichTone(sampleRate: Int, durationSec: Int): FloatArray {
        val n = sampleRate * durationSec
        val freqs = doubleArrayOf(330.0, 440.0, 880.0, 1760.0, 2640.0, 4100.0)
        return FloatArray(n) { i ->
            val t = i.toDouble() / sampleRate
            var v = 0.0
            for ((idx, f) in freqs.withIndex()) {
                // Modulate tones in time so peaks appear distinctly across frames
                val env = 0.5 + 0.5 * sin(2.0 * PI * (1.2 + idx * 0.4) * t)
                v += env * sin(2.0 * PI * (f + 40.0 * sin(2.0 * PI * 0.5 * t)) * t)
            }
            (v / freqs.size * 0.85).toFloat()
        }
    }

    @Test
    fun `fft identifies dominant sine frequency bin`() {
        val n = 1024
        val sampleRate = 16_000.0
        val targetFreq = 1_000.0
        val real = DoubleArray(n) { i -> sin(2.0 * PI * targetFreq * i / sampleRate) }
        val imag = DoubleArray(n)

        Fft.forward(real, imag)

        var maxBin = 0
        var maxMag = -1.0
        for (b in 0 until n / 2) {
            val mag = real[b] * real[b] + imag[b] * imag[b]
            if (mag > maxMag) {
                maxMag = mag
                maxBin = b
            }
        }
        val expectedBin = (targetFreq * n / sampleRate).toInt()
        assertEquals(expectedBin, maxBin)
    }

    @Test
    fun `generates valid SongRec shazam signature and hyai netease afp signature from 3s audio`() {
        val pcm = synthesizeRichTone(16_000, 3)

        val bundle = AudioFingerprintEngine.extract(pcm, 16_000)
        assertNotNull(bundle)
        assertTrue(bundle!!.hasAnySignature)
        assertEquals(3_000L, bundle.durationMs)
        assertTrue(bundle.rmsEnergy > 0.1f)

        val shazam = bundle.shazam
        assertNotNull(shazam)
        assertTrue(shazam!!.uri.startsWith("data:audio/vnd.shazam.sig;base64,"))
        // Must emit plentiful peaks across the entire 3s clip (guards against [2,4,7] self-suppression)
        assertTrue(shazam.peakCount >= 10, "Expected >=10 Shazam peaks, got ${shazam.peakCount}")
        assertTrue(shazam.rawBytes.size > 56)

        // Verify Shazam header magic, CRC32, and top-level 0x40000000 TLV length == data.len - 48
        val buf = ByteBuffer.wrap(shazam.rawBytes).order(ByteOrder.LITTLE_ENDIAN)
        val expectedBodySize = shazam.rawBytes.size - 48
        assertEquals(0xcafe2580.toInt(), buf.getInt(0))
        assertEquals(expectedBodySize, buf.getInt(8))
        assertEquals(0x94119c00.toInt(), buf.getInt(12))
        assertEquals(0x40000000, buf.getInt(48))
        assertEquals(expectedBodySize, buf.getInt(52))
        val storedCrc = buf.getInt(4)
        val crc = CRC32()
        crc.update(shazam.rawBytes, 8, shazam.rawBytes.size - 8)
        assertEquals(crc.value.toInt(), storedCrc)

        // Verify NetEase hyai_1.2.0 encrypted payload round-trips cleanly
        val afp = bundle.neteaseAfp
        assertNotNull(afp)
        assertTrue(afp!!.encoded.isNotBlank())
        assertTrue(afp.landmarkCount > 0)
        assertEquals(3, afp.durationSec)

        val ct = Base64.getDecoder().decode(afp.encoded)
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec("4B97221F27F02907".toByteArray(Charsets.US_ASCII), "AES"))
        val compressed = cipher.doFinal(ct)
        val plain = InflaterInputStream(ByteArrayInputStream(compressed)).use { it.readBytes() }
        val pBuf = ByteBuffer.wrap(plain).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(23, pBuf.getInt(0))
        assertEquals("hyai_1.2.0_client_1.0.0", String(plain, 4, 23, Charsets.US_ASCII))
        assertEquals(3.0f, pBuf.getFloat(35), 0.05f)
        assertEquals("FPVER", String(plain, 39, 5, Charsets.US_ASCII))
        assertEquals("Peak", String(plain, 71, 4, Charsets.US_ASCII))
        assertEquals(afp.landmarkCount, pBuf.getInt(75))
    }

    @Test
    fun `netease afp maps progressive clip lengths to valid server duration buckets`() {
        assertEquals(NeteaseAfpSignatureGenerator.AdaptivePlan(3.0, 3), NeteaseAfpSignatureGenerator.chooseAdaptivePlan(3.0))
        assertEquals(NeteaseAfpSignatureGenerator.AdaptivePlan(5.0, 6), NeteaseAfpSignatureGenerator.chooseAdaptivePlan(5.0))
        assertEquals(NeteaseAfpSignatureGenerator.AdaptivePlan(8.0, 9), NeteaseAfpSignatureGenerator.chooseAdaptivePlan(8.0))
        assertEquals(NeteaseAfpSignatureGenerator.AdaptivePlan(8.0, 9), NeteaseAfpSignatureGenerator.chooseAdaptivePlan(7.5))
        assertEquals(NeteaseAfpSignatureGenerator.AdaptivePlan(16.0, 15), NeteaseAfpSignatureGenerator.chooseAdaptivePlan(20.0))
        assertNull(NeteaseAfpSignatureGenerator.chooseAdaptivePlan(0.5))
    }

    @Test
    fun `rejects empty, silence, and too-short inputs gracefully`() {
        assertNull(AudioFingerprintEngine.extract(FloatArray(0), 16_000))
        assertNull(AudioFingerprintEngine.extract(FloatArray(16_000 * 3), 16_000)) // silence
        assertNull(ShazamSignatureGenerator.generate(FloatArray(500), 16_000))
        assertNull(NeteaseAfpSignatureGenerator.generate(FloatArray(500), 16_000))
    }

    @Test
    fun `resamples 48kHz audio and encodes valid RIFF WAV`() {
        val pcm48k = synthesizeRichTone(48_000, 3)
        val sig = ShazamSignatureGenerator.generate(pcm48k, 48_000)
        assertNotNull(sig)
        assertTrue(sig!!.peakCount >= 10)

        val wav = AudioPcmUtils.encodeWavMono16Bit(ShortArray(1600) { 100 }, 16_000)
        assertEquals(44 + 3200, wav.size)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
    }
}
