package com.hchen.superlyricx.kernel.sync

import com.hchen.superlyricx.kernel.model.LyricDoc
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class OffsetEstimate(
    val offsetMs: Long,
    val peakCorrelation: Double,
    val prominenceRatio: Double,
    val accepted: Boolean,
)

/**
 * Pure DSP fallback lyric offset estimator (zero ML models).
 *
 * Extracts the vocal-band (300Hz–3400Hz) energy envelope from short mono PCM audio
 * and computes a 1D normalized cross-correlation against the binary 0/1 lyric activity
 * curve constructed from [LyricDoc] line timestamps.
 *
 * Only accepts an offset when the primary correlation peak exceeds [minCorrelation] and
 * stands significantly above the strongest secondary peak outside the exclusion zone
 * ([minProminenceRatio]); otherwise returns `offsetMs = 0L, accepted = false`.
 */
object EnvelopeOffsetEstimator {

    const val DEFAULT_SAMPLE_RATE = 16_000
    const val FRAME_MS = 50
    const val DEFAULT_MAX_SHIFT_MS = 4_000L
    const val MIN_CORRELATION = 0.50
    const val MIN_PROMINENCE_RATIO = 1.50
    private const val MIN_DUTY_CYCLE = 0.20
    private const val MAX_DUTY_CYCLE = 0.80
    private const val MIN_TRANSITIONS = 2
    private const val MIN_GAIN_OVER_ZERO = 0.15
    private const val PEAK_EXCLUSION_FRAMES = 15 // +/- 750ms around primary peak
    private const val WORD_BRIDGE_GAP_MS = 180L
    private const val CALIBRATION_SCAN_STEP_MS = 500L
    private const val CALIBRATION_SCAN_HORIZON_MS = 60_000L

    internal val CREDIT_LINE_REGEX = Regex(
        """^\s*(?:词|曲|作词|作曲|编曲|混音|制作|母带|和音|录音|监制|原唱|翻唱|演唱|演奏|合声|吉他|贝斯|鼓|弦乐|钢琴|OP|SP|Lyrics?|Composed?|Arranged?|Mixed?|Produced?)(?:\s*/\s*\S+)?\s*[:：]""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * Estimates `offsetMs` such that `effectiveLyricPos = playbackPos + offsetMs`.
     *
     * @param pcmMono normalized mono PCM samples in `[-1, 1]`
     * @param sampleRate sample rate in Hz (typically 16000)
     * @param windowStartMs MediaSession playback position corresponding to `pcmMono[0]`
     * @param doc parsed lyric document
     * @param maxShiftMs maximum absolute shift to search (ms)
     */
    fun estimate(
        pcmMono: FloatArray,
        sampleRate: Int = DEFAULT_SAMPLE_RATE,
        windowStartMs: Long,
        doc: LyricDoc,
        maxShiftMs: Long = DEFAULT_MAX_SHIFT_MS,
        minCorrelation: Double = MIN_CORRELATION,
        minProminenceRatio: Double = MIN_PROMINENCE_RATIO,
    ): OffsetEstimate {
        val rejected = OffsetEstimate(0L, 0.0, 0.0, false)
        if (doc.isEmpty || sampleRate <= 0 || pcmMono.isEmpty()) return rejected

        val samplesPerFrame = (sampleRate * FRAME_MS) / 1000
        if (samplesPerFrame <= 0) return rejected
        val frameCount = pcmMono.size / samplesPerFrame
        if (frameCount < 20) return rejected // Need at least 1s of audio

        val audioEnvelope = extractVocalBandEnvelope(pcmMono, sampleRate, samplesPerFrame, frameCount)
        val audioMean = audioEnvelope.average()
        val audioCentered = DoubleArray(frameCount) { audioEnvelope[it] - audioMean }
        var audioEnergy = 0.0
        for (v in audioCentered) audioEnergy += v * v
        if (audioEnergy < 1e-9) return rejected

        val maxLagFrames = (maxShiftMs / FRAME_MS).toInt().coerceAtLeast(1)
        val lagCount = 2 * maxLagFrames + 1
        val correlations = DoubleArray(lagCount)
        val validCurve = BooleanArray(lagCount)

        for (lagIdx in 0 until lagCount) {
            val lagFrames = lagIdx - maxLagFrames
            val shiftMs = lagFrames.toLong() * FRAME_MS
            val lyricCurve = buildLyricActivityCurve(doc, windowStartMs + shiftMs, frameCount)

            var activeFrames = 0
            var transitions = 0
            for (i in 0 until frameCount) {
                if (lyricCurve[i] > 0.5) activeFrames++
                if (i > 0 && (lyricCurve[i] > 0.5) != (lyricCurve[i - 1] > 0.5)) {
                    transitions++
                }
            }
            val dutyCycle = activeFrames.toDouble() / frameCount
            // Require genuine vocal/silence contrast (>= 2 edges & balanced duty cycle) so shifting
            // continuous back-to-back lyric lines into an intro boundary can never fabricate a peak.
            if (transitions < MIN_TRANSITIONS || dutyCycle < MIN_DUTY_CYCLE || dutyCycle > MAX_DUTY_CYCLE) {
                correlations[lagIdx] = 0.0
                validCurve[lagIdx] = false
                continue
            }
            validCurve[lagIdx] = true

            val lyricMean = lyricCurve.average()
            var num = 0.0
            var lyricEnergy = 0.0
            for (i in 0 until frameCount) {
                val lv = lyricCurve[i] - lyricMean
                num += audioCentered[i] * lv
                lyricEnergy += lv * lv
            }
            correlations[lagIdx] = if (lyricEnergy < 1e-9) {
                0.0
            } else {
                num / sqrt(audioEnergy * lyricEnergy)
            }
        }

        var bestIdx = -1
        var bestVal = Double.NEGATIVE_INFINITY
        for (i in correlations.indices) {
            if (!validCurve[i]) continue
            if (correlations[i] > bestVal) {
                bestVal = correlations[i]
                bestIdx = i
            }
        }
        if (bestIdx < 0 || bestVal < minCorrelation) {
            return OffsetEstimate(0L, bestVal.coerceAtLeast(0.0), 0.0, false)
        }

        var secondBest = 0.0
        for (i in correlations.indices) {
            if (!validCurve[i] || abs(i - bestIdx) <= PEAK_EXCLUSION_FRAMES) continue
            if (correlations[i] > secondBest) {
                secondBest = correlations[i]
            }
        }

        val prominence = if (secondBest <= 1e-6) {
            Double.POSITIVE_INFINITY
        } else {
            bestVal / secondBest
        }

        val lagFrames = bestIdx - maxLagFrames
        val estimatedOffsetMs = lagFrames.toLong() * FRAME_MS
        val zeroShiftCorr = if (validCurve[maxLagFrames]) correlations[maxLagFrames] else 0.0
        val clearlyBeatsZero = estimatedOffsetMs == 0L || bestVal >= zeroShiftCorr + MIN_GAIN_OVER_ZERO
        val accepted = bestVal >= minCorrelation && prominence >= minProminenceRatio && clearlyBeatsZero

        return OffsetEstimate(
            offsetMs = if (accepted) estimatedOffsetMs else 0L,
            peakCorrelation = bestVal,
            prominenceRatio = if (prominence.isFinite()) prominence else 10.0,
            accepted = accepted,
        )
    }

    /**
     * Computes a vocal-band (300Hz–3400Hz) energy envelope via a lightweight 2nd-order
     * cascaded high-pass (300Hz) + low-pass (3400Hz) biquad filter followed by frame RMS.
     */
    internal fun extractVocalBandEnvelope(
        pcmMono: FloatArray,
        sampleRate: Int,
        samplesPerFrame: Int,
        frameCount: Int,
    ): DoubleArray {
        val totalSamples = frameCount * samplesPerFrame
        val hp = biquadHighPass(300.0, sampleRate.toDouble())
        val lp = biquadLowPass(3400.0, sampleRate.toDouble())

        var hx1 = 0.0
        var hx2 = 0.0
        var hy1 = 0.0
        var hy2 = 0.0
        var lx1 = 0.0
        var lx2 = 0.0
        var ly1 = 0.0
        var ly2 = 0.0

        val envelope = DoubleArray(frameCount)
        var frameIdx = 0
        var inFrame = 0
        var sumSq = 0.0

        for (i in 0 until totalSamples) {
            val x = pcmMono[i].toDouble()
            val hOut = hp.b0 * x + hp.b1 * hx1 + hp.b2 * hx2 - hp.a1 * hy1 - hp.a2 * hy2
            hx2 = hx1
            hx1 = x
            hy2 = hy1
            hy1 = hOut

            val lOut = lp.b0 * hOut + lp.b1 * lx1 + lp.b2 * lx2 - lp.a1 * ly1 - lp.a2 * ly2
            lx2 = lx1
            lx1 = hOut
            ly2 = ly1
            ly1 = lOut

            sumSq += lOut * lOut
            inFrame++
            if (inFrame == samplesPerFrame) {
                envelope[frameIdx++] = sqrt(sumSq / samplesPerFrame)
                sumSq = 0.0
                inFrame = 0
            }
        }

        // Convert to soft binary/compressed vocal activity envelope via adaptive threshold
        // to align cleanly with the 0/1 lyric activity curve.
        val sorted = envelope.copyOf().also { it.sort() }
        val floor = sorted[(frameCount * 0.25).toInt().coerceIn(0, frameCount - 1)]
        val peak = sorted[(frameCount * 0.90).toInt().coerceIn(0, frameCount - 1)]
        val range = (peak - floor).coerceAtLeast(1e-6)
        for (i in 0 until frameCount) {
            envelope[i] = ((envelope[i] - floor) / range).coerceIn(0.0, 1.0)
        }
        return envelope
    }

    /**
     * Scans forward from [fromPosMs] to locate the earliest [windowMs] window where the
     * lyric activity curve exhibits genuine vocal/silence contrast (such as vocal entry
     * after an instrumental intro or inter-line breath pauses).
     *
     * Returns `null` if no suitable window exists within [CALIBRATION_SCAN_HORIZON_MS].
     */
    fun findCalibrationWindowStartMs(
        doc: LyricDoc,
        fromPosMs: Long,
        windowMs: Long = 6_000L,
    ): Long? {
        if (doc.isEmpty || windowMs < 1_000L) return null
        val frameCount = (windowMs / FRAME_MS).toInt().coerceAtLeast(20)
        val start = fromPosMs.coerceAtLeast(0L)
        val lastLineEnd = doc.lines.lastOrNull()?.endMs ?: 0L
        val maxEnd = minOf(start + CALIBRATION_SCAN_HORIZON_MS, (lastLineEnd - windowMs).coerceAtLeast(start))

        var candidate = start
        while (candidate <= maxEnd) {
            val curve = buildLyricActivityCurve(doc, candidate, frameCount)
            var activeFrames = 0
            var transitions = 0
            for (i in 0 until frameCount) {
                if (curve[i] > 0.5) activeFrames++
                if (i > 0 && (curve[i] > 0.5) != (curve[i - 1] > 0.5)) {
                    transitions++
                }
            }
            val dutyCycle = activeFrames.toDouble() / frameCount
            if (transitions >= MIN_TRANSITIONS && dutyCycle in MIN_DUTY_CYCLE..MAX_DUTY_CYCLE) {
                return candidate
            }
            candidate += CALIBRATION_SCAN_STEP_MS
        }
        return null
    }

    internal fun isNonVocalCreditLine(line: com.hchen.superlyricx.kernel.model.LyricLine, doc: LyricDoc): Boolean {
        val text = line.text.trim()
        if (text.isEmpty()) return true
        if (CREDIT_LINE_REGEX.containsMatchIn(text)) return true
        // Opening "Title - Artist" header placed at 0ms on KRC/QRC files is not sung vocals.
        if (line.startMs <= 1_000L && doc.lines.size >= 4 && text.contains(" - ")) {
            val titleNorm = doc.title.trim().lowercase()
            if (titleNorm.isEmpty() || text.lowercase().contains(titleNorm.take(6))) {
                return true
            }
        }
        return false
    }

    internal fun buildLyricActivityCurve(
        doc: LyricDoc,
        startMs: Long,
        frameCount: Int,
    ): DoubleArray {
        val curve = DoubleArray(frameCount)
        val windowEndMs = startMs + frameCount.toLong() * FRAME_MS

        // Pre-collect active vocal intervals [segStart, segEnd) overlapping the window.
        val intervals = ArrayList<Pair<Long, Long>>()
        for (line in doc.lines) {
            if (line.endMs <= startMs || line.startMs >= windowEndMs) continue
            if (isNonVocalCreditLine(line, doc)) continue

            if (line.words.isNotEmpty()) {
                var segStart = -1L
                var segEnd = -1L
                for (w in line.words) {
                    if (w.text.isBlank() || w.endMs <= w.startMs) continue
                    if (segStart < 0L) {
                        segStart = w.startMs
                        segEnd = w.endMs
                    } else if (w.startMs - segEnd <= WORD_BRIDGE_GAP_MS) {
                        segEnd = maxOf(segEnd, w.endMs)
                    } else {
                        intervals += segStart to segEnd
                        segStart = w.startMs
                        segEnd = w.endMs
                    }
                }
                if (segStart >= 0L) {
                    intervals += segStart to segEnd
                }
            } else {
                intervals += line.startMs to line.endMs
            }
        }

        if (intervals.isEmpty()) return curve

        for (i in 0 until frameCount) {
            val t = startMs + i.toLong() * FRAME_MS + FRAME_MS / 2
            if (t < 0L) continue
            for ((segStart, segEnd) in intervals) {
                if (t in segStart until segEnd) {
                    curve[i] = 1.0
                    break
                }
            }
        }
        return curve
    }

    private data class Biquad(val b0: Double, val b1: Double, val b2: Double, val a1: Double, val a2: Double)

    private fun biquadHighPass(freqHz: Double, sampleRate: Double): Biquad {
        val w0 = 2.0 * PI * (freqHz / sampleRate).coerceIn(0.001, 0.45)
        val cosW0 = cos(w0)
        val alpha = sin(w0) / sqrt(2.0)
        val a0 = 1.0 + alpha
        return Biquad(
            b0 = ((1.0 + cosW0) / 2.0) / a0,
            b1 = (-(1.0 + cosW0)) / a0,
            b2 = ((1.0 + cosW0) / 2.0) / a0,
            a1 = (-2.0 * cosW0) / a0,
            a2 = (1.0 - alpha) / a0,
        )
    }

    private fun biquadLowPass(freqHz: Double, sampleRate: Double): Biquad {
        val w0 = 2.0 * PI * (freqHz / sampleRate).coerceIn(0.001, 0.45)
        val cosW0 = cos(w0)
        val alpha = sin(w0) / sqrt(2.0)
        val a0 = 1.0 + alpha
        return Biquad(
            b0 = ((1.0 - cosW0) / 2.0) / a0,
            b1 = (1.0 - cosW0) / a0,
            b2 = ((1.0 - cosW0) / 2.0) / a0,
            a1 = (-2.0 * cosW0) / a0,
            a2 = (1.0 - alpha) / a0,
        )
    }
}
