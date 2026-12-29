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

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Abstract mono PCM frame reader decoupled from Android `AudioRecord` so capture logic
 * can be unit-tested deterministically.
 */
interface AudioPcmSource : AutoCloseable {
    val sampleRate: Int
    fun start(): Boolean
    fun read(dst: FloatArray, offset: Int, length: Int): Int
    override fun close()
}

data class CaptureWindow(
    val epoch: Long,
    val stageIndex: Int,
    val pcmMono: FloatArray,
    val sampleRate: Int,
    val windowStartPlaybackPosMs: Long,
    val captureWallMs: Long,
    val windowEndPlaybackPosMs: Long = windowStartPlaybackPosMs,
    val windowElapsedWallMs: Long = 0L,
    val stalledMs: Long = 0L,
) {
    val pcmDurationMs: Long
        get() = if (sampleRate > 0) (pcmMono.size.toLong() * 1_000L) / sampleRate else 0L

    /**
     * Validates that player position, wall clock, and captured PCM length advanced continuously
     * without buffering stalls, pauses, or user seeks that would fabricate a 1–3s offset glitch.
     */
    fun isTimingReliable(playbackSpeed: Float = 1f, trackDurationMs: Long = 0L): Boolean {
        val pcmDur = pcmDurationMs
        if (pcmDur < 1_000L) return false
        if (stalledMs > MAX_ALLOWED_STALL_MS) return false
        if (trackDurationMs >= 25_000L && windowStartPlaybackPosMs < MIN_RELIABLE_START_POS_MS) {
            return false
        }
        if (windowElapsedWallMs > 0L) {
            val wallDrift = kotlin.math.abs(windowElapsedWallMs - pcmDur)
            if (wallDrift > MAX_WALL_DRIFT_MS) return false
        }
        val posDelta = windowEndPlaybackPosMs - windowStartPlaybackPosMs
        if (windowEndPlaybackPosMs > windowStartPlaybackPosMs) {
            val speed = if (playbackSpeed.isFinite() && playbackSpeed > 0.25f) playbackSpeed else 1f
            val expectedPosDelta = (pcmDur * speed).toLong()
            if (kotlin.math.abs(posDelta - expectedPosDelta) > MAX_POS_DRIFT_MS) return false
        }
        return true
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CaptureWindow) return false
        return epoch == other.epoch &&
            stageIndex == other.stageIndex &&
            sampleRate == other.sampleRate &&
            windowStartPlaybackPosMs == other.windowStartPlaybackPosMs &&
            captureWallMs == other.captureWallMs &&
            windowEndPlaybackPosMs == other.windowEndPlaybackPosMs &&
            windowElapsedWallMs == other.windowElapsedWallMs &&
            stalledMs == other.stalledMs &&
            pcmMono.contentEquals(other.pcmMono)
    }

    override fun hashCode(): Int {
        var result = epoch.hashCode()
        result = 31 * result + stageIndex
        result = 31 * result + pcmMono.contentHashCode()
        result = 31 * result + sampleRate
        result = 31 * result + windowStartPlaybackPosMs.hashCode()
        result = 31 * result + captureWallMs.hashCode()
        result = 31 * result + windowEndPlaybackPosMs.hashCode()
        result = 31 * result + windowElapsedWallMs.hashCode()
        result = 31 * result + stalledMs.hashCode()
        return result
    }

    companion object {
        const val MAX_POS_DRIFT_MS = 350L
        const val MAX_WALL_DRIFT_MS = 450L
        const val MAX_ALLOWED_STALL_MS = 300L
        const val MIN_RELIABLE_START_POS_MS = 5_000L
    }
}

/**
 * On-demand short-window progressive audio capture controller.
 *
 * Guarantees:
 * - Never records continuously; stops immediately once [onWindowReady] returns `true` (match found),
 *   once the final 8s window completes, once silence times out, or when [cancel] advances the epoch.
 * - Pure in-memory ring buffer; zero disk writes.
 * - RMS silence gate skips silent intros before accumulating the 3s -> 5s -> 8s progressive windows.
 */
class ProgressiveCaptureController(
    private val sampleRate: Int = PcmRingBuffer.DEFAULT_SAMPLE_RATE,
    private val windowMilestonesMs: LongArray = longArrayOf(3_000L, 5_000L, 8_000L),
    private val rmsSilenceThreshold: Float = DEFAULT_RMS_THRESHOLD,
    private val maxSilentWaitMs: Long = DEFAULT_MAX_SILENT_WAIT_MS,
    private val wallClockMs: () -> Long = System::currentTimeMillis,
) {
    private val activeEpoch = AtomicLong(0L)
    private val active = AtomicBoolean(false)

    @Volatile
    private var activeSource: AudioPcmSource? = null

    val isCapturing: Boolean get() = active.get()

    fun cancel(newEpoch: Long) {
        activeEpoch.set(newEpoch)
        active.set(false)
        val current = activeSource
        activeSource = null
        if (current != null) {
            try {
                current.close()
            } catch (_: Throwable) {
            }
        }
    }

    /**
     * Runs a bounded synchronous capture session on a background worker thread.
     *
     * @param epoch generation token; any mismatch aborts immediately
     * @param source opened PCM source (closed unconditionally in `finally`)
     * @param playbackPositionProvider returns current MediaSession playback position in ms
     * @param onWindowReady invoked at each milestone (3s, 5s, 8s); return `true` to stop immediately (hit)
     * @return `true` if a milestone handler reported a hit, `false` if timed out / cancelled / unavailable
     */
    fun capture(
        epoch: Long,
        source: AudioPcmSource,
        playbackPositionProvider: () -> Long,
        onWindowReady: (CaptureWindow) -> Boolean,
    ): Boolean {
        activeEpoch.set(epoch)
        if (!active.compareAndSet(false, true)) {
            source.close()
            return false
        }
        activeSource = source

        val maxWindowMs = windowMilestonesMs.maxOrNull() ?: 8_000L
        val ring = PcmRingBuffer(((maxWindowMs * sampleRate) / 1000L).toInt().coerceAtLeast(sampleRate))
        val chunk = FloatArray((sampleRate / 10).coerceAtLeast(320)) // 100ms chunks
        var hit = false

        try {
            if (activeEpoch.get() != epoch || !source.start()) {
                return false
            }

            var speechGatePassed = false
            var silentSamples = 0L
            val maxSilentSamples = (maxSilentWaitMs * sampleRate) / 1000L
            var accumulatedAfterGate = 0L
            var windowStartPosMs = -1L
            var gateOpenWallMs = 0L
            var callbackOverheadWallMs = 0L
            var stalledMs = 0L
            var nextStage = 0

            while (active.get() && activeEpoch.get() == epoch && nextStage < windowMilestonesMs.size) {
                val readStartWall = wallClockMs()
                val read = source.read(chunk, 0, chunk.size)
                val readWallCost = (wallClockMs() - readStartWall).coerceAtLeast(0L)
                if (read <= 0) break

                if (activeEpoch.get() != epoch || !active.get()) break

                if (!speechGatePassed) {
                    val rms = PcmRingBuffer.rms(chunk, 0, read)
                    if (rms < rmsSilenceThreshold) {
                        silentSamples += read
                        if (silentSamples >= maxSilentSamples) {
                            break
                        }
                        continue
                    }
                    speechGatePassed = true
                    windowStartPosMs = playbackPositionProvider().coerceAtLeast(0L)
                    gateOpenWallMs = wallClockMs()
                } else {
                    val expectedChunkMs = (read.toLong() * 1_000L) / sampleRate
                    if (readWallCost > expectedChunkMs + 80L) {
                        stalledMs += (readWallCost - expectedChunkMs)
                    }
                }

                ring.append(chunk, 0, read)
                accumulatedAfterGate += read

                val targetSamples = (windowMilestonesMs[nextStage] * sampleRate) / 1000L
                if (accumulatedAfterGate >= targetSamples) {
                    val pcmSnapshot = ring.snapshotLatest(targetSamples.toInt())
                    val actualWindowMs = (pcmSnapshot.size.toLong() * 1000L) / sampleRate
                    val liveEndPosMs = playbackPositionProvider().coerceAtLeast(0L)
                    val nowWall = wallClockMs()
                    val elapsedWall = if (gateOpenWallMs > 0L) {
                        (nowWall - gateOpenWallMs - callbackOverheadWallMs).coerceAtLeast(0L)
                    } else {
                        0L
                    }
                    val refinedStartPosMs = if (liveEndPosMs >= actualWindowMs && liveEndPosMs > windowStartPosMs) {
                        (liveEndPosMs - actualWindowMs).coerceAtLeast(0L)
                    } else {
                        windowStartPosMs.coerceAtLeast(0L)
                    }
                    val window = CaptureWindow(
                        epoch = epoch,
                        stageIndex = nextStage,
                        pcmMono = pcmSnapshot,
                        sampleRate = sampleRate,
                        windowStartPlaybackPosMs = refinedStartPosMs,
                        captureWallMs = nowWall,
                        windowEndPlaybackPosMs = liveEndPosMs,
                        windowElapsedWallMs = elapsedWall,
                        stalledMs = stalledMs,
                    )
                    nextStage++
                    if (activeEpoch.get() != epoch || !active.get()) break
                    val cbStartWall = wallClockMs()
                    val matched = onWindowReady(window)
                    callbackOverheadWallMs += (wallClockMs() - cbStartWall).coerceAtLeast(0L)
                    if (matched) {
                        hit = true
                        break
                    }
                }
            }
        } finally {
            ring.clear()
            activeSource = null
            active.set(false)
            try {
                source.close()
            } catch (_: Throwable) {
            }
        }
        return hit
    }

    companion object {
        const val DEFAULT_RMS_THRESHOLD = 0.008f
        const val DEFAULT_MAX_SILENT_WAIT_MS = 6_000L
    }
}
