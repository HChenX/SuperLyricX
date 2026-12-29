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

package com.hchen.superlyricx.audio

import kotlin.math.sqrt

/**
 * Pure in-memory circular PCM buffer (zero disk writes).
 *
 * Capacity is bounded (default 8 seconds at 16kHz = 128,000 samples) and cleared immediately
 * on track change, pause, stop, or capture completion.
 */
class PcmRingBuffer(
    val capacitySamples: Int = DEFAULT_CAPACITY_SAMPLES,
) {
    init {
        require(capacitySamples > 0) { "capacitySamples must be positive" }
    }

    private val buffer = FloatArray(capacitySamples)
    private var writePos = 0
    private var size = 0

    @Synchronized
    fun clear() {
        buffer.fill(0f)
        writePos = 0
        size = 0
    }

    @Synchronized
    fun availableSamples(): Int = size

    @Synchronized
    fun append(samples: FloatArray, offset: Int = 0, length: Int = samples.size - offset) {
        if (length <= 0 || offset < 0 || offset >= samples.size) return
        val count = length.coerceAtMost(samples.size - offset)
        var srcPos = offset
        var remaining = count

        // If incoming chunk exceeds ring capacity, keep only the newest capacitySamples.
        if (remaining >= capacitySamples) {
            srcPos += remaining - capacitySamples
            remaining = capacitySamples
            System.arraycopy(samples, srcPos, buffer, 0, capacitySamples)
            writePos = 0
            size = capacitySamples
            return
        }

        while (remaining > 0) {
            val spaceToEnd = capacitySamples - writePos
            val chunk = remaining.coerceAtMost(spaceToEnd)
            System.arraycopy(samples, srcPos, buffer, writePos, chunk)
            writePos = (writePos + chunk) % capacitySamples
            srcPos += chunk
            remaining -= chunk
        }
        size = (size + count).coerceAtMost(capacitySamples)
    }

    @Synchronized
    fun appendShorts(samples: ShortArray, offset: Int = 0, length: Int = samples.size - offset) {
        if (length <= 0 || offset < 0 || offset >= samples.size) return
        val count = length.coerceAtMost(samples.size - offset)
        val floats = FloatArray(count) { i -> samples[offset + i] / 32768f }
        append(floats, 0, count)
    }

    /**
     * Copies up to [requestedSamples] of the most recent samples in chronological order.
     */
    @Synchronized
    fun snapshotLatest(requestedSamples: Int = size): FloatArray {
        val count = requestedSamples.coerceIn(0, size)
        if (count == 0) return FloatArray(0)
        val out = FloatArray(count)
        val startPos = (writePos - count + capacitySamples) % capacitySamples
        val firstChunk = (capacitySamples - startPos).coerceAtMost(count)
        System.arraycopy(buffer, startPos, out, 0, firstChunk)
        val secondChunk = count - firstChunk
        if (secondChunk > 0) {
            System.arraycopy(buffer, 0, out, firstChunk, secondChunk)
        }
        return out
    }

    companion object {
        const val DEFAULT_SAMPLE_RATE = 16_000
        const val DEFAULT_MAX_SECONDS = 8
        const val DEFAULT_CAPACITY_SAMPLES = DEFAULT_SAMPLE_RATE * DEFAULT_MAX_SECONDS

        @JvmStatic
        fun rms(samples: FloatArray, offset: Int = 0, length: Int = samples.size - offset): Float {
            if (length <= 0 || offset < 0 || offset >= samples.size) return 0f
            val end = (offset + length).coerceAtMost(samples.size)
            val n = end - offset
            if (n <= 0) return 0f
            var sumSq = 0.0
            for (i in offset until end) {
                val v = samples[i].toDouble()
                sumSq += v * v
            }
            return sqrt(sumSq / n).toFloat()
        }
    }
}
