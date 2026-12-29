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

package com.hchen.superlyricx.kernel.clock

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToLong

/**
 * Pure JVM playback status decoupled from Android PlaybackState.
 */
enum class PlaybackStatus {
    STOPPED,
    PAUSED,
    BUFFERING,
    PLAYING,
}

/**
 * Sole progress clock combining MediaSession anchor + playbackSpeed linear extrapolation
 * with a calibrated lyric timeline offset (`effectivePos = clamp(rawPos + offsetMs)`).
 */
class PlaybackClock(
    durationMs: Long = 0L,
    private val timeSource: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    @Volatile
    var durationMs: Long = durationMs

    @Volatile
    var lyricsEndMs: Long = 0L

    private var status: PlaybackStatus = PlaybackStatus.STOPPED
    private var anchorPosition: Long = 0L
    private var anchorTime: Long = 0L
    private var speed: Float = 1f
    private var calibratedOffsetMs: Long = 0L

    val currentStatus: PlaybackStatus
        @Synchronized get() = status

    val currentSpeed: Float
        @Synchronized get() = speed

    val offsetMs: Long
        @Synchronized get() = calibratedOffsetMs

    @Synchronized
    fun sync(
        status: PlaybackStatus,
        positionMs: Long,
        speed: Float = 1f,
        positionUpdateTimeMs: Long = timeSource(),
    ) {
        this.status = status
        this.anchorPosition = max(0L, positionMs)
        val now = timeSource()
        this.anchorTime = when {
            positionUpdateTimeMs <= 0L -> now
            positionUpdateTimeMs > now -> now
            else -> positionUpdateTimeMs
        }
        this.speed = if (speed.isFinite()) speed else 1f
    }

    @Synchronized
    fun seekTo(positionMs: Long, now: Long = timeSource()) {
        anchorPosition = max(0L, positionMs)
        anchorTime = now
    }

    /**
     * Applies a calibrated offset (`effectivePos = rawPos + offsetMs`), bounded to avoid
     * impossible jumps from corrupted recognition responses.
     */
    @Synchronized
    fun setOffsetMs(offsetMs: Long) {
        calibratedOffsetMs = offsetMs.coerceIn(-MAX_OFFSET_MS, MAX_OFFSET_MS)
    }

    @Synchronized
    fun reset() {
        status = PlaybackStatus.STOPPED
        anchorPosition = 0L
        anchorTime = timeSource()
        speed = 1f
        calibratedOffsetMs = 0L
    }

    /**
     * Raw playback position without lyric offset compensation.
     */
    @Synchronized
    fun rawPositionAt(now: Long = timeSource()): Long {
        val base = max(0L, anchorPosition)
        if (status != PlaybackStatus.PLAYING) return clamp(base)
        if (speed <= 0f) return clamp(base)

        val elapsed = now - anchorTime
        if (elapsed <= 0L) return clamp(base)

        val delta = elapsed.toDouble() * speed
        if (!delta.isFinite() || delta >= Long.MAX_VALUE.toDouble()) return clamp(Long.MAX_VALUE)

        return clamp(base + delta.toLong())
    }

    /**
     * Effective lyric timeline position: `clamp(rawPositionAt(now) + offsetMs)`.
     */
    @Synchronized
    fun positionAt(now: Long = timeSource()): Long {
        val raw = rawPositionAt(now)
        val shifted = raw + calibratedOffsetMs
        return clamp(shifted)
    }

    private fun clamp(position: Long): Long {
        if (position < 0L) return 0L
        val upperBound = max(durationMs, lyricsEndMs)
        if (upperBound > 0L && position > upperBound) return upperBound
        return position
    }

    companion object {
        const val MAX_OFFSET_MS = 30_000L
    }
}

/**
 * Guards against single-shot outlier jumps and smoothly converges offset updates
 * so displayed lyrics do not whip back and forth mid-track.
 */
class OffsetSmoother(
    private val maxAbsOffsetMs: Long = PlaybackClock.MAX_OFFSET_MS,
    private val maxStepDeltaMs: Long = 1_500L,
    private val alpha: Double = 0.65,
) {
    private var initialized = false
    private var currentOffsetMs: Long = 0L

    @Synchronized
    fun current(): Long = currentOffsetMs

    @Synchronized
    fun reset() {
        initialized = false
        currentOffsetMs = 0L
    }

    /**
     * Incorporates a newly estimated offset.
     *
     * @param estimatedMs raw offset estimate (`matchOffsetMs - capturedPlaybackPositionMs`)
     * @param highConfidence true for audio fingerprint matches; false for heuristic envelope estimates
     * @return updated smoothed offset, or null if rejected as out of range
     */
    @Synchronized
    fun update(estimatedMs: Long, highConfidence: Boolean): Long? {
        if (abs(estimatedMs) > maxAbsOffsetMs) return null

        if (!initialized) {
            initialized = true
            currentOffsetMs = estimatedMs
            return currentOffsetMs
        }

        val delta = estimatedMs - currentOffsetMs
        // Ignore sub-80ms jitter once locked.
        if (abs(delta) < 80L) return currentOffsetMs

        val applied = if (highConfidence && abs(delta) <= 4_000L) {
            currentOffsetMs + (delta * alpha).roundToLong()
        } else {
            val clampedDelta = delta.coerceIn(-maxStepDeltaMs, maxStepDeltaMs)
            currentOffsetMs + (clampedDelta * alpha).roundToLong()
        }
        currentOffsetMs = applied.coerceIn(-maxAbsOffsetMs, maxAbsOffsetMs)
        return currentOffsetMs
    }
}
