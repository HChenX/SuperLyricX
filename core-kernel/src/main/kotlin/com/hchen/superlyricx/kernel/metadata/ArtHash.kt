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

package com.hchen.superlyricx.kernel.metadata

/**
 * Perceptual 64-bit difference hash (dHash) for album artwork comparison.
 *
 * Operates on a downsampled 9x8 grayscale luma grid (`72` values in `[0, 255]`)
 * so the kernel remains completely independent of Android `Bitmap`.
 */
object ArtHash {

    const val GRID_WIDTH = 9
    const val GRID_HEIGHT = 8
    const val REQUIRED_LUMA_SIZE = GRID_WIDTH * GRID_HEIGHT

    /** Hamming distance at or below this threshold indicates the same cover image. */
    const val SAME_ART_MAX_HAMMING = 10

    /**
     * Computes a 64-bit dHash from a 9x8 row-major grayscale grid.
     * Returns `0L` if the grid is invalid or completely uniform (blank image).
     */
    @JvmStatic
    fun computeDHash(luma9x8: IntArray): Long {
        if (luma9x8.size < REQUIRED_LUMA_SIZE) return 0L
        var minVal = Int.MAX_VALUE
        var maxVal = Int.MIN_VALUE
        for (i in 0 until REQUIRED_LUMA_SIZE) {
            val v = luma9x8[i]
            if (v < minVal) minVal = v
            if (v > maxVal) maxVal = v
        }
        if (maxVal - minVal < 4) return 0L

        var hash = 0L
        var bit = 0
        for (y in 0 until GRID_HEIGHT) {
            val rowOffset = y * GRID_WIDTH
            for (x in 0 until GRID_WIDTH - 1) {
                if (luma9x8[rowOffset + x] > luma9x8[rowOffset + x + 1]) {
                    hash = hash or (1L shl bit)
                }
                bit++
            }
        }
        return if (hash == 0L) 1L else hash
    }

    /**
     * Computes a 64-bit dHash directly from ARGB pixels of arbitrary dimensions via
     * bilinear/nearest box downsampling to 9x8 luma.
     */
    @JvmStatic
    fun computeDHashFromArgb(pixels: IntArray, width: Int, height: Int): Long {
        if (width <= 0 || height <= 0 || pixels.size < width * height) return 0L
        val luma = IntArray(REQUIRED_LUMA_SIZE)
        for (gy in 0 until GRID_HEIGHT) {
            val y0 = gy * height / GRID_HEIGHT
            val y1 = ((gy + 1) * height / GRID_HEIGHT).coerceAtLeast(y0 + 1).coerceAtMost(height)
            for (gx in 0 until GRID_WIDTH) {
                val x0 = gx * width / GRID_WIDTH
                val x1 = ((gx + 1) * width / GRID_WIDTH).coerceAtLeast(x0 + 1).coerceAtMost(width)
                var sum = 0L
                var count = 0
                for (y in y0 until y1) {
                    val row = y * width
                    for (x in x0 until x1) {
                        val argb = pixels[row + x]
                        val r = (argb ushr 16) and 0xFF
                        val g = (argb ushr 8) and 0xFF
                        val b = argb and 0xFF
                        sum += (77 * r + 150 * g + 29 * b) ushr 8
                        count++
                    }
                }
                luma[gy * GRID_WIDTH + gx] = if (count > 0) (sum / count).toInt() else 0
            }
        }
        return computeDHash(luma)
    }

    @JvmStatic
    fun hammingDistance(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)

    @JvmStatic
    fun isSameArtwork(a: Long, b: Long): Boolean {
        if (a == 0L || b == 0L) return false
        return hammingDistance(a, b) <= SAME_ART_MAX_HAMMING
    }

    @JvmStatic
    fun isDifferentArtwork(a: Long, b: Long): Boolean {
        if (a == 0L || b == 0L) return false
        return hammingDistance(a, b) > SAME_ART_MAX_HAMMING
    }
}
