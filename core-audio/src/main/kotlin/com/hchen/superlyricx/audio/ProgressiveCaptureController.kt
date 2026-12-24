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
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CaptureWindow) return false
        return epoch == other.epoch &&
            stageIndex == other.stageIndex &&
            sampleRate == other.sampleRate &&
            windowStartPlaybackPosMs == other.windowStartPlaybackPosMs &&
            captureWallMs == other.captureWallMs &&
            pcmMono.contentEquals(other.pcmMono)
    }

    override fun hashCode(): Int {
        var result = epoch.hashCode()
        result = 31 * result + stageIndex
        result = 31 * result + pcmMono.contentHashCode()
        result = 31 * result + sampleRate
        result = 31 * result + windowStartPlaybackPosMs.hashCode()
        result = 31 * result + captureWallMs.hashCode()
        return result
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
            var nextStage = 0

            while (active.get() && activeEpoch.get() == epoch && nextStage < windowMilestonesMs.size) {
                val read = source.read(chunk, 0, chunk.size)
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
                }

                ring.append(chunk, 0, read)
                accumulatedAfterGate += read

                val targetSamples = (windowMilestonesMs[nextStage] * sampleRate) / 1000L
                if (accumulatedAfterGate >= targetSamples) {
                    val pcmSnapshot = ring.snapshotLatest(targetSamples.toInt())
                    val actualWindowMs = (pcmSnapshot.size.toLong() * 1000L) / sampleRate
                    val liveEndPosMs = playbackPositionProvider()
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
                        captureWallMs = wallClockMs(),
                    )
                    nextStage++
                    if (activeEpoch.get() != epoch || !active.get()) break
                    if (onWindowReady(window)) {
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
