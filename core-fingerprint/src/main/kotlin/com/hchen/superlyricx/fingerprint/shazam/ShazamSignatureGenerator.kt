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

package com.hchen.superlyricx.fingerprint.shazam

import com.hchen.superlyricx.fingerprint.dsp.AudioPcmUtils
import com.hchen.superlyricx.fingerprint.dsp.Fft
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.zip.CRC32
import kotlin.math.ln
import kotlin.math.max

data class ShazamSignature(
    val uri: String,
    val sampleMs: Long,
    val peakCount: Int,
    val rawBytes: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ShazamSignature) return false
        return uri == other.uri && sampleMs == other.sampleMs && peakCount == other.peakCount &&
            rawBytes.contentEquals(other.rawBytes)
    }

    override fun hashCode(): Int {
        var result = uri.hashCode()
        result = 31 * result + sampleMs.hashCode()
        result = 31 * result + peakCount
        result = 31 * result + rawBytes.contentHashCode()
        return result
    }
}

/**
 * Pure Kotlin Shazam v2 audio signature generator (exact SongRec algorithm, zero native/ML code).
 *
 * Processes 16kHz mono PCM in 128-sample hops through a 2048-sample ring buffer with a symmetric
 * Hann window, performs 2D time-frequency peak spreading & local maximum extraction across four
 * Shazam frequency bands, and serializes into Shazam's 48-byte CRC32 header + TLV band payload
 * (`data:audio/vnd.shazam.sig;base64,...`).
 */
object ShazamSignatureGenerator {

    const val TARGET_SAMPLE_RATE = 16_000
    private const val FFT_SIZE = 2048
    private const val FFT_MASK = FFT_SIZE - 1
    private const val HOP_SIZE = 128
    private const val SPECTRUM_BINS = FFT_SIZE / 2 + 1 // 1025
    private const val RING_SIZE = 256
    private const val RING_MASK = RING_SIZE - 1
    private const val MIN_SAMPLES = FFT_SIZE + HOP_SIZE * 16

    private const val MAGIC_1 = 0xcafe2580.toInt()
    private const val MAGIC_2 = 0x94119c00.toInt()
    private const val SAMPLE_RATE_ID_16000 = 3
    private const val BAND_BASE_TAG = 0x60030040

    private val HANN_WINDOW = DoubleArray(FFT_SIZE) { i ->
        // Matches SongRec's numpy.hanning(2050)[1:-1] symmetric Hann window.
        0.5 * (1.0 - kotlin.math.cos(2.0 * kotlin.math.PI * (i + 1) / (FFT_SIZE + 1)))
    }
    private val TIME_SPREAD_OFFSETS = intArrayOf(1, 3, 6)
    private val FREQ_NEIGHBOR_OFFSETS = intArrayOf(-10, -7, -4, -3, 1, 2, 5, 8)
    private val TIME_NEIGHBOR_OFFSETS = intArrayOf(-53, -45, 165, 172, 179, 186, 193, 200, 214, 221, 228, 235, 242, 249)

    private data class FrequencyPeak(
        val fftPassNumber: Int,
        val peakMagnitude: Int,
        val correctedPeakFrequencyBin: Int,
    )

    fun generate(pcmMono: FloatArray, sampleRate: Int = TARGET_SAMPLE_RATE): ShazamSignature? {
        if (pcmMono.isEmpty() || sampleRate <= 0) return null
        val normalized = if (sampleRate == TARGET_SAMPLE_RATE) {
            pcmMono
        } else {
            AudioPcmUtils.resampleMono(pcmMono, sampleRate, TARGET_SAMPLE_RATE)
        }
        return generateFrom16kShorts(AudioPcmUtils.floatToShort(normalized))
    }

    fun generate(pcmMono: ShortArray, sampleRate: Int = TARGET_SAMPLE_RATE): ShazamSignature? {
        if (pcmMono.isEmpty() || sampleRate <= 0) return null
        if (sampleRate == TARGET_SAMPLE_RATE) {
            return generateFrom16kShorts(pcmMono)
        }
        val resampled = AudioPcmUtils.resampleMono(AudioPcmUtils.shortToFloat(pcmMono), sampleRate, TARGET_SAMPLE_RATE)
        return generateFrom16kShorts(AudioPcmUtils.floatToShort(resampled))
    }

    private fun generateFrom16kShorts(samples: ShortArray): ShazamSignature? {
        if (samples.size < MIN_SAMPLES) return null

        val sampleRing = ShortArray(FFT_SIZE)
        var sampleRingIdx = 0

        val fftRing = Array(RING_SIZE) { DoubleArray(SPECTRUM_BINS) }
        val spreadRing = Array(RING_SIZE) { DoubleArray(SPECTRUM_BINS) }
        val real = DoubleArray(FFT_SIZE)
        val imag = DoubleArray(FFT_SIZE)

        val bandPeaks = Array(4) { ArrayList<FrequencyPeak>() }

        var numSpreads = 0
        var ringPos = 0
        var offset = 0

        while (offset + HOP_SIZE <= samples.size) {
            // 1. Append next 128-sample hop into the 2048-sample ring buffer (exact SongRec do_fft)
            System.arraycopy(samples, offset, sampleRing, sampleRingIdx, HOP_SIZE)
            sampleRingIdx = (sampleRingIdx + HOP_SIZE) and FFT_MASK

            for (i in 0 until FFT_SIZE) {
                real[i] = sampleRing[(i + sampleRingIdx) and FFT_MASK].toDouble() * HANN_WINDOW[i]
                imag[i] = 0.0
            }
            Fft.forward(real, imag)

            val spec = fftRing[ringPos]
            for (bin in 0 until SPECTRUM_BINS) {
                val re = real[bin]
                val im = imag[bin]
                val magSq = (re * re + im * im) / (1 shl 17)
                spec[bin] = max(magSq, 1e-10)
            }

            // 2. Frequency spreading (max over bin..bin+2)
            val spread = spreadRing[ringPos]
            for (bin in 0 until SPECTRUM_BINS - 2) {
                spread[bin] = max(spec[bin], max(spec[bin + 1], spec[bin + 2]))
            }
            spread[SPECTRUM_BINS - 2] = spec[SPECTRUM_BINS - 2]
            spread[SPECTRUM_BINS - 1] = spec[SPECTRUM_BINS - 1]

            // 3. Time spreading backward across offsets 1, 3, 6 (exact SongRec do_peak_spreading)
            for (back in TIME_SPREAD_OFFSETS) {
                val targetSlot = (ringPos - back) and RING_MASK
                val targetArr = spreadRing[targetSlot]
                for (bin in 0 until SPECTRUM_BINS) {
                    if (spread[bin] > targetArr[bin]) {
                        targetArr[bin] = spread[bin]
                    }
                }
            }

            ringPos = (ringPos + 1) and RING_MASK
            numSpreads++

            // 4. Peak recognition once history reaches 46 frames (exact SongRec do_peak_recognition)
            if (numSpreads >= 46) {
                val candidatePass = numSpreads - 46
                val candidateSpec = fftRing[(ringPos - 46) and RING_MASK]
                val spreadMinus49 = spreadRing[(ringPos - 49) and RING_MASK]

                for (bin in 10 until 1015) {
                    val value = candidateSpec[bin]
                    if (value < 1.0 / 64.0 || value < spreadMinus49[bin - 1]) continue

                    // Frequency neighborhood check in spread[-49]
                    var maxFreqNeighbor = 0.0
                    for (df in FREQ_NEIGHBOR_OFFSETS) {
                        val n = spreadMinus49[bin + df]
                        if (n > maxFreqNeighbor) maxFreqNeighbor = n
                    }
                    if (value <= maxFreqNeighbor) continue

                    // Time neighborhood check across surrounding spread frames at bin - 1
                    var maxTimeNeighbor = maxFreqNeighbor
                    for (dt in TIME_NEIGHBOR_OFFSETS) {
                        val slot = (ringPos + dt) and RING_MASK
                        val n = spreadRing[slot][bin - 1]
                        if (n > maxTimeNeighbor) maxTimeNeighbor = n
                    }
                    if (value <= maxTimeNeighbor) continue

                    // Parabolic frequency interpolation & log magnitude (exact SongRec formula)
                    val peakMagD = max(ln(value), 1.0 / 64.0) * 1477.3 + 6144.0
                    val peakMagBefore = max(ln(candidateSpec[bin - 1]), 1.0 / 64.0) * 1477.3 + 6144.0
                    val peakMagAfter = max(ln(candidateSpec[bin + 1]), 1.0 / 64.0) * 1477.3 + 6144.0

                    val peakVariation1 = peakMagD * 2.0 - peakMagBefore - peakMagAfter
                    val peakVariation2 = if (peakVariation1 > 1e-6) {
                        (peakMagAfter - peakMagBefore) * 32.0 / peakVariation1
                    } else {
                        0.0
                    }

                    val peakMag = peakMagD.toInt().coerceIn(0, 65535)
                    val correctedBin = (bin * 64 + peakVariation2.toInt()).coerceIn(0, 65535)
                    val freqHz = correctedBin.toDouble() * (TARGET_SAMPLE_RATE.toDouble() / 2.0 / (FFT_SIZE / 2.0) / 64.0)
                    val bandIdx = bandForFreqHz(freqHz)
                    if (bandIdx < 0) continue

                    bandPeaks[bandIdx].add(FrequencyPeak(candidatePass, peakMag, correctedBin))
                }
            }

            offset += HOP_SIZE
        }

        val totalPeaks = bandPeaks.sumOf { it.size }
        if (totalPeaks == 0) return null

        val rawBytes = serializeSignature(samples.size, bandPeaks)
        val base64 = Base64.getEncoder().encodeToString(rawBytes)
        val sampleMs = (samples.size.toLong() * 1000L) / TARGET_SAMPLE_RATE
        return ShazamSignature(
            uri = "data:audio/vnd.shazam.sig;base64,$base64",
            sampleMs = sampleMs,
            peakCount = totalPeaks,
            rawBytes = rawBytes,
        )
    }

    private fun bandForFreqHz(freqHz: Double): Int = when (freqHz.toInt()) {
        in 250..519 -> 0
        in 520..1449 -> 1
        in 1450..3499 -> 2
        in 3500..5500 -> 3
        else -> -1
    }

    private fun serializeSignature(numSamples: Int, bandPeaks: Array<ArrayList<FrequencyPeak>>): ByteArray {
        val contentsBuf = ByteArrayOutputStream()
        for (bandId in bandPeaks.indices) {
            val peaks = bandPeaks[bandId]
            if (peaks.isEmpty()) continue

            val bandData = ByteArrayOutputStream()
            var lastPass = 0
            for (peak in peaks) {
                var diff = peak.fftPassNumber - lastPass
                if (diff >= 255) {
                    bandData.write(0xFF)
                    writeIntLE(bandData, peak.fftPassNumber)
                    lastPass = peak.fftPassNumber
                    diff = 0
                }
                bandData.write(diff and 0xFF)
                writeShortLE(bandData, peak.peakMagnitude)
                writeShortLE(bandData, peak.correctedPeakFrequencyBin)
                lastPass = peak.fftPassNumber
            }

            val bandBytes = bandData.toByteArray()
            writeIntLE(contentsBuf, BAND_BASE_TAG + bandId)
            writeIntLE(contentsBuf, bandBytes.size)
            contentsBuf.write(bandBytes)
            // 4-byte alignment padding
            val pad = (4 - (bandBytes.size % 4)) % 4
            repeat(pad) { contentsBuf.write(0) }
        }

        val contents = contentsBuf.toByteArray()
        val bodySize = 8 + contents.size
        val fullSize = 48 + bodySize

        val buffer = ByteBuffer.allocate(fullSize).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putInt(MAGIC_1)
        buffer.putInt(0) // placeholder for CRC32
        buffer.putInt(bodySize) // size_minus_header (= data.len - 48)
        buffer.putInt(MAGIC_2)
        buffer.putInt(0)
        buffer.putInt(0)
        buffer.putInt(0)
        buffer.putInt(SAMPLE_RATE_ID_16000 shl 27)
        buffer.putInt(0)
        buffer.putInt(0)
        buffer.putInt(numSamples + (TARGET_SAMPLE_RATE * 0.24).toInt())
        buffer.putInt((15 shl 19) + 0x40000)

        // Top-level TLV container (0x40000000): size MUST repeat size_minus_header (bodySize)
        buffer.putInt(0x40000000)
        buffer.putInt(bodySize)
        buffer.put(contents)

        val result = buffer.array()
        val crc = CRC32()
        crc.update(result, 8, result.size - 8)
        ByteBuffer.wrap(result, 4, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(crc.value.toInt())
        return result
    }

    private fun writeIntLE(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 24) and 0xFF)
    }

    private fun writeShortLE(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
    }
}
