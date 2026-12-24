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
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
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
    fun `generates valid CRC32 shazam signature and netease afp signature from 3s audio`() {
        val pcm = synthesizeRichTone(16_000, 3)

        val bundle = AudioFingerprintEngine.extract(pcm, 16_000)
        assertNotNull(bundle)
        assertTrue(bundle!!.hasAnySignature)
        assertEquals(3_000L, bundle.durationMs)
        assertTrue(bundle.rmsEnergy > 0.1f)

        val shazam = bundle.shazam
        assertNotNull(shazam)
        assertTrue(shazam!!.uri.startsWith("data:audio/vnd.shazam.sig;base64,"))
        assertTrue(shazam.peakCount > 0)
        assertTrue(shazam.rawBytes.size > 48)

        // Verify Shazam header magic and CRC32 integrity
        val buf = ByteBuffer.wrap(shazam.rawBytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0xcafe2580.toInt(), buf.getInt(0))
        val storedCrc = buf.getInt(4)
        val crc = CRC32()
        crc.update(shazam.rawBytes, 8, shazam.rawBytes.size - 8)
        assertEquals(crc.value.toInt(), storedCrc)

        val afp = bundle.neteaseAfp
        assertNotNull(afp)
        assertTrue(afp!!.encoded.isNotBlank())
        assertTrue(afp.landmarkCount > 0)
        assertEquals(3, afp.durationSec)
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
        assertTrue(sig!!.peakCount > 0)

        val wav = AudioPcmUtils.encodeWavMono16Bit(ShortArray(1600) { 100 }, 16_000)
        assertEquals(44 + 3200, wav.size)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
    }
}
