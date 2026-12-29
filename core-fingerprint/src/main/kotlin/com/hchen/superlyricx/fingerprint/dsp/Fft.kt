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

package com.hchen.superlyricx.fingerprint.dsp

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure Kotlin Radix-2 Cooley-Tukey FFT and PCM DSP utilities (zero native/ML dependencies).
 */
object Fft {

    /**
     * In-place forward Radix-2 FFT. [real] and [imag] must share the same power-of-two length.
     */
    fun forward(real: DoubleArray, imag: DoubleArray) {
        val n = real.size
        require(n == imag.size && n > 0 && (n and (n - 1)) == 0) {
            "FFT size must be a positive power of two (got $n)"
        }

        // Bit-reversal permutation
        var j = 0
        for (i in 1 until n) {
            var bit = n ushr 1
            while ((j and bit) != 0) {
                j = j xor bit
                bit = bit ushr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = real[i]
                real[i] = real[j]
                real[j] = tr
                val ti = imag[i]
                imag[i] = imag[j]
                imag[j] = ti
            }
        }

        // Butterfly stages
        var len = 2
        while (len <= n) {
            val half = len ushr 1
            val angle = -2.0 * PI / len
            val wLenReal = cos(angle)
            val wLenImag = sin(angle)
            var i = 0
            while (i < n) {
                var wReal = 1.0
                var wImag = 0.0
                for (k in 0 until half) {
                    val uReal = real[i + k]
                    val uImag = imag[i + k]
                    val vReal = real[i + k + half] * wReal - imag[i + k + half] * wImag
                    val vImag = real[i + k + half] * wImag + imag[i + k + half] * wReal

                    real[i + k] = uReal + vReal
                    imag[i + k] = uImag + vImag
                    real[i + k + half] = uReal - vReal
                    imag[i + k + half] = uImag - vImag

                    val nextWReal = wReal * wLenReal - wImag * wLenImag
                    wImag = wReal * wLenImag + wImag * wLenReal
                    wReal = nextWReal
                }
                i += len
            }
            len = len shl 1
        }
    }

    fun hannWindow(size: Int): DoubleArray {
        require(size > 1) { "Window size must be > 1" }
        return DoubleArray(size) { i ->
            0.5 * (1.0 - cos(2.0 * PI * i / (size - 1)))
        }
    }
}

object AudioPcmUtils {

    fun shortToFloat(pcm: ShortArray, count: Int = pcm.size): FloatArray {
        val len = count.coerceIn(0, pcm.size)
        return FloatArray(len) { i -> pcm[i] / 32768f }
    }

    fun floatToShort(pcm: FloatArray, count: Int = pcm.size): ShortArray {
        val len = count.coerceIn(0, pcm.size)
        return ShortArray(len) { i ->
            (pcm[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
        }
    }

    fun stereoToMono(interleavedStereo: ShortArray, sampleCount: Int = interleavedStereo.size): ShortArray {
        val frames = (sampleCount.coerceIn(0, interleavedStereo.size)) / 2
        return ShortArray(frames) { i ->
            ((interleavedStereo[i * 2].toInt() + interleavedStereo[i * 2 + 1].toInt()) / 2).toShort()
        }
    }

    fun rmsEnergy(pcm: FloatArray, offset: Int = 0, length: Int = pcm.size - offset): Float {
        if (length <= 0 || offset < 0 || offset >= pcm.size) return 0f
        val end = (offset + length).coerceAtMost(pcm.size)
        val count = end - offset
        if (count <= 0) return 0f
        var sumSq = 0.0
        for (i in offset until end) {
            val v = pcm[i].toDouble()
            sumSq += v * v
        }
        return sqrt(sumSq / count).toFloat()
    }

    fun rmsEnergy(pcm: ShortArray, offset: Int = 0, length: Int = pcm.size - offset): Float {
        if (length <= 0 || offset < 0 || offset >= pcm.size) return 0f
        val end = (offset + length).coerceAtMost(pcm.size)
        val count = end - offset
        if (count <= 0) return 0f
        var sumSq = 0.0
        for (i in offset until end) {
            val v = pcm[i] / 32768.0
            sumSq += v * v
        }
        return sqrt(sumSq / count).toFloat()
    }

    /**
     * Resamples mono PCM from [srcRate] to [dstRate] using linear interpolation.
     */
    fun resampleMono(pcm: FloatArray, srcRate: Int, dstRate: Int): FloatArray {
        if (pcm.isEmpty() || srcRate <= 0 || dstRate <= 0) return FloatArray(0)
        if (srcRate == dstRate) return pcm.copyOf()

        val ratio = srcRate.toDouble() / dstRate.toDouble()
        val outLen = ((pcm.size - 1) / ratio).toInt() + 1
        if (outLen <= 0) return FloatArray(0)
        val out = FloatArray(outLen)
        for (i in 0 until outLen) {
            val srcPos = i * ratio
            val idx = srcPos.toInt()
            val frac = (srcPos - idx).toFloat()
            val s0 = pcm[idx.coerceAtMost(pcm.lastIndex)]
            val s1 = pcm[(idx + 1).coerceAtMost(pcm.lastIndex)]
            out[i] = s0 + (s1 - s0) * frac
        }
        return out
    }

    /**
     * Encodes 16-bit mono PCM samples into an in-memory RIFF WAV byte array (zero disk I/O).
     */
    fun encodeWavMono16Bit(pcm: ShortArray, sampleRate: Int): ByteArray {
        val dataSize = pcm.size * 2
        val totalSize = 44 + dataSize
        val out = ByteArrayOutputStream(totalSize)
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt(36 + dataSize)
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16) // PCM chunk size
        header.putShort(1) // PCM format
        header.putShort(1) // Mono
        header.putInt(sampleRate)
        header.putInt(sampleRate * 2) // Byte rate
        header.putShort(2) // Block align
        header.putShort(16) // Bits per sample
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(dataSize)
        out.write(header.array())

        val sampleBuf = ByteBuffer.allocate(dataSize).order(ByteOrder.LITTLE_ENDIAN)
        for (s in pcm) sampleBuf.putShort(s)
        out.write(sampleBuf.array())
        return out.toByteArray()
    }
}
