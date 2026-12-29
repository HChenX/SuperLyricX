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

package com.hchen.superlyricx.fingerprint.netease

import com.hchen.superlyricx.fingerprint.dsp.Fft
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class NeteaseAfpSignature(
    val encoded: String,
    val durationSec: Int,
    val landmarkCount: Int,
)

/**
 * Pure Kotlin implementation of NetEase Cloud Music's `hyai_1.2.0_client_1.0.0` AFP audio
 * fingerprint algorithm (zero WASM runtime, zero native libs, zero ML models).
 *
 * Pipeline:
 * 1. Adaptive clip-length bucketing matching NetEase's server constraints (`2, 3, 4, 6, 9, 12, 15` s
 *    with ±1.0 s tolerance, padding gaps with trailing silence rather than truncating).
 * 2. Resample mono PCM to 8 kHz (exact point-sampling for 48 kHz, linear interpolation otherwise).
 * 3. Compute 2048-point symmetric Hamming-windowed power spectrogram (160-sample hop, 1025 bins).
 * 4. Extract peaks on bins 25..1023 (100–4000 Hz): `ln(max(sqrt(pow), eps))` -> global mean
 *    subtraction -> 3×3 local max (with +2 time advance after a peak) -> ±10 bin / ±5 frame
 *    interference filter -> ±30 bin / ±8 frame rival suppression -> sort by `(frame, bin)`.
 * 5. Serialize `hyai_1.2.0_client_1.0.0` plaintext -> zlib level 6 -> AES-128-ECB/PKCS5Padding
 *    with key `"4B97221F27F02907"` -> Base64.
 */
object NeteaseAfpSignatureGenerator {

    const val TARGET_SAMPLE_RATE = 8_000
    private const val FFT_SIZE = 2048
    private const val HOP_SIZE = 160
    private const val SPEC_BINS = FFT_SIZE / 2 + 1 // 1025
    private const val FREQ_LO_BIN = 25 // ~100 Hz
    private const val FREQ_HI_BIN = 1024 // ~4000 Hz (exclusive)
    private const val BAND_BINS = FREQ_HI_BIN - FREQ_LO_BIN // 999
    private const val FILTER_FREQ_RAD = 10
    private const val FILTER_TIME_RAD = 5
    private const val NMS_FREQ_RAD = 30
    private const val NMS_TIME_RAD = 8
    private const val LOG_EPS = 1.119209287026024e-6f

    private const val VERSION_STRING = "hyai_1.2.0_client_1.0.0"
    private const val AES_KEY_ASCII = "4B97221F27F02907"

    // Server-validated form duration buckets (floor(duration) must be in this set, within ±1s of embedded duration).
    private val ADAPTIVE_BUCKETS = intArrayOf(2, 3, 4, 6, 9, 12, 15)
    private const val ADAPTIVE_TOLERANCE_SEC = 1.0
    private const val ADAPTIVE_MIN_SEC = 1.0
    private const val ADAPTIVE_MAX_SEC = 16.0

    private val HAMMING_WINDOW = FloatArray(FFT_SIZE) { i ->
        (0.54 - 0.46 * cos(2.0 * PI * i / (FFT_SIZE - 1))).toFloat()
    }

    private data class AfpPeak(val bin: Int, val frame: Int, val level: Float)

    internal data class AdaptivePlan(
        val usedSec: Double,
        val formDurationSec: Int,
    )

    internal fun chooseAdaptivePlan(availableSec: Double): AdaptivePlan? {
        if (!availableSec.isFinite() || availableSec < ADAPTIVE_MIN_SEC) return null

        var bestBucket = 0
        var bestDiff = Double.POSITIVE_INFINITY
        for (bucket in ADAPTIVE_BUCKETS) {
            val diff = abs(bucket.toDouble() - availableSec)
            if (diff <= ADAPTIVE_TOLERANCE_SEC && diff <= bestDiff) {
                bestBucket = bucket
                bestDiff = diff
            }
        }
        if (bestBucket != 0) {
            return AdaptivePlan(usedSec = availableSec, formDurationSec = bestBucket)
        }
        if (availableSec > ADAPTIVE_MAX_SEC) {
            return AdaptivePlan(usedSec = ADAPTIVE_MAX_SEC, formDurationSec = ADAPTIVE_BUCKETS.last())
        }

        // Gap between two bucket tolerance ranges (e.g. 7.0..8.0s): move by minimum delta, prefer padding on ties.
        var lowerBucket = 0
        var lowerTarget = 0.0
        var upperBucket = 0
        var upperTarget = 0.0
        for (bucket in ADAPTIVE_BUCKETS) {
            if (bucket + ADAPTIVE_TOLERANCE_SEC < availableSec) {
                lowerBucket = bucket
                lowerTarget = bucket + ADAPTIVE_TOLERANCE_SEC
            }
            if (bucket - ADAPTIVE_TOLERANCE_SEC > availableSec && upperBucket == 0) {
                upperBucket = bucket
                upperTarget = bucket - ADAPTIVE_TOLERANCE_SEC
            }
        }
        if (lowerBucket == 0 || upperBucket == 0) {
            return AdaptivePlan(usedSec = ADAPTIVE_MAX_SEC, formDurationSec = ADAPTIVE_BUCKETS.last())
        }
        return if (upperTarget - availableSec <= availableSec - lowerTarget) {
            AdaptivePlan(usedSec = upperTarget, formDurationSec = upperBucket)
        } else {
            AdaptivePlan(usedSec = lowerTarget, formDurationSec = lowerBucket)
        }
    }

    fun generate(pcmMono: FloatArray, sampleRate: Int): NeteaseAfpSignature? {
        if (pcmMono.isEmpty() || sampleRate <= 0) return null
        val availableSec = pcmMono.size.toDouble() / sampleRate.toDouble()
        val plan = chooseAdaptivePlan(availableSec) ?: return null

        val targetSamples = (plan.usedSec * TARGET_SAMPLE_RATE).roundToInt()
        if (targetSamples < FFT_SIZE) return null

        val pcm8k = resampleTo8k(pcmMono, sampleRate, targetSamples)
        val frames = 1 + (pcm8k.size - FFT_SIZE) / HOP_SIZE
        if (frames <= 0) return null

        // 1. Frame-major power spectrogram (2048-pt Hamming FFT, 160-sample hop)
        val spec = FloatArray(frames * SPEC_BINS)
        val real = DoubleArray(FFT_SIZE)
        val imag = DoubleArray(FFT_SIZE)
        for (f in 0 until frames) {
            val base = f * HOP_SIZE
            for (i in 0 until FFT_SIZE) {
                real[i] = (pcm8k[base + i] * HAMMING_WINDOW[i]).toDouble()
                imag[i] = 0.0
            }
            Fft.forward(real, imag)
            val rowOff = f * SPEC_BINS
            for (b in 0 until SPEC_BINS) {
                val re = real[b].toFloat()
                val im = imag[b].toFloat()
                spec[rowOff + b] = re * re + im * im
            }
        }

        // 2. Peak extraction (exact afp.wasm / hyai_1.2.0 pipeline)
        val peaks = extractPeaks(spec, frames)
        if (peaks.isEmpty()) return null

        // 3. Serialize -> zlib(level 6) -> AES-128-ECB/PKCS5Padding -> Base64
        val embeddedDurationSec = pcm8k.size.toFloat() / TARGET_SAMPLE_RATE.toFloat()
        val plaintext = buildPlaintext(peaks, embeddedDurationSec)
        val encrypted = encryptFingerprint(plaintext) ?: return null
        val encoded = Base64.getEncoder().encodeToString(encrypted)

        return NeteaseAfpSignature(
            encoded = encoded,
            durationSec = plan.formDurationSec,
            landmarkCount = peaks.size,
        )
    }

    private fun resampleTo8k(pcm: FloatArray, srcRate: Int, outLen: Int): FloatArray {
        val out = FloatArray(outLen)
        if (srcRate == TARGET_SAMPLE_RATE) {
            val copyLen = outLen.coerceAtMost(pcm.size)
            System.arraycopy(pcm, 0, out, 0, copyLen)
            return out
        }
        val step = srcRate.toDouble() / TARGET_SAMPLE_RATE.toDouble()
        if (srcRate == 48_000) {
            // Exact point-sampling every 6th sample matching NetEase's web client.
            for (i in 0 until outLen) {
                val idx = i * 6
                if (idx >= pcm.size) break
                out[i] = pcm[idx]
            }
            return out
        }
        for (i in 0 until outLen) {
            val pos = i * step
            val idx = pos.toInt()
            if (idx >= pcm.size) break
            val frac = (pos - idx).toFloat()
            val s0 = pcm[idx]
            val s1 = if (idx + 1 < pcm.size) pcm[idx + 1] else 0f
            out[i] = s0 + (s1 - s0) * frac
        }
        return out
    }

    private fun extractPeaks(spec: FloatArray, frames: Int): List<AfpPeak> {
        // Transpose bins 25..1023 into bin-major [BAND_BINS x frames], apply sqrt -> ln -> subtract global mean
        val mat = FloatArray(BAND_BINS * frames)
        var sum = 0.0
        var idx = 0
        for (b in 0 until BAND_BINS) {
            val bin = b + FREQ_LO_BIN
            for (f in 0 until frames) {
                val amp = sqrt(spec[f * SPEC_BINS + bin].toDouble()).toFloat()
                val clamped = if (amp < LOG_EPS) LOG_EPS else amp
                val logVal = ln(clamped.toDouble()).toFloat()
                mat[idx] = logVal
                sum += logVal.toDouble()
                idx++
            }
        }
        val mean = (sum / mat.size.toDouble()).toFloat()
        for (i in mat.indices) {
            mat[i] -= mean
        }

        // 3×3 local maxima scan (with afp.wasm's +2 frame advance after finding a peak)
        val rawPeaks = ArrayList<AfpPeak>(frames * 4)
        for (b in 0 until BAND_BINS) {
            val b0 = (b - 1).coerceAtLeast(0)
            val b1 = (b + 2).coerceAtMost(BAND_BINS)
            val row = b * frames
            var f = 0
            while (f < frames) {
                val c = mat[row + f]
                val f0 = (f - 1).coerceAtLeast(0)
                val f1 = (f + 2).coerceAtMost(frames)
                var dominated = false
                var bb = b0
                while (bb < b1 && !dominated) {
                    val r = bb * frames
                    var ff = f0
                    while (ff < f1) {
                        if (mat[r + ff] > c) {
                            dominated = true
                            break
                        }
                        ff++
                    }
                    bb++
                }
                if (!dominated) {
                    rawPeaks.add(AfpPeak(b, f, c))
                    f += 2
                } else {
                    f++
                }
            }
        }

        // Interference filter: ±10 bin / ±5 frame neighborhood mean check
        val filtered = ArrayList<AfpPeak>(rawPeaks.size)
        for (p in rawPeaks) {
            val c = p.level
            if (c <= 0f) continue
            val b0 = (p.bin - FILTER_FREQ_RAD).coerceAtLeast(0)
            val b1 = (p.bin + FILTER_FREQ_RAD + 1).coerceAtMost(BAND_BINS)
            val f0 = (p.frame - FILTER_TIME_RAD).coerceAtLeast(0)
            val f1 = (p.frame + FILTER_TIME_RAD + 1).coerceAtMost(frames)
            var hoodSum = 0f
            var count = 0
            for (bb in b0 until b1) {
                val r = bb * frames
                for (ff in f0 until f1) {
                    hoodSum += mat[r + ff]
                    count++
                }
            }
            val hoodMean = hoodSum / count.toFloat()
            if (hoodMean > 2f || (c - hoodMean) > 1f) {
                filtered.add(p)
            }
        }

        // Rival-maximum suppression over ±30 bin / ±8 frame window
        val survived = ArrayList<AfpPeak>(filtered.size)
        for (p in filtered) {
            val c = p.level
            val b0 = (p.bin - NMS_FREQ_RAD).coerceAtLeast(0)
            val b1 = (p.bin + NMS_FREQ_RAD + 1).coerceAtMost(BAND_BINS)
            val f0 = (p.frame - NMS_TIME_RAD).coerceAtLeast(0)
            val f1 = (p.frame + NMS_TIME_RAD + 1).coerceAtMost(frames)
            var shadowed = false
            var bb = b0
            while (bb < b1 && !shadowed) {
                val r = bb * frames
                var ff = f0
                while (ff < f1) {
                    if (mat[r + ff] > c) {
                        shadowed = true
                        break
                    }
                    ff++
                }
                bb++
            }
            if (!shadowed) {
                survived.add(AfpPeak(p.bin + FREQ_LO_BIN, p.frame, c))
            }
        }

        survived.sortWith(compareBy<AfpPeak> { it.frame }.thenBy { it.bin })
        return survived
    }

    private fun buildPlaintext(peaks: List<AfpPeak>, durationSec: Float): ByteArray {
        val verBytes = VERSION_STRING.toByteArray(Charsets.US_ASCII)
        val out = ByteArrayOutputStream(128 + peaks.size * 12)
        writeIntLE(out, verBytes.size)
        out.write(verBytes)
        writeIntLE(out, 0)
        writeFloatLE(out, 0f)
        writeFloatLE(out, durationSec)
        out.write("FPVER".toByteArray(Charsets.US_ASCII))
        writeIntLE(out, verBytes.size)
        out.write(verBytes)
        out.write("Peak".toByteArray(Charsets.US_ASCII))
        writeIntLE(out, peaks.size)
        for (p in peaks) {
            writeIntLE(out, p.bin)
            writeIntLE(out, p.frame)
            writeFloatLE(out, p.level)
        }
        return out.toByteArray()
    }

    private fun encryptFingerprint(plaintext: ByteArray): ByteArray? = try {
        val compressed = ByteArrayOutputStream()
        val deflater = Deflater(6)
        try {
            DeflaterOutputStream(compressed, deflater).use { dos ->
                dos.write(plaintext)
            }
        } finally {
            deflater.end()
        }
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        val keySpec = SecretKeySpec(AES_KEY_ASCII.toByteArray(Charsets.US_ASCII), "AES")
        cipher.init(Cipher.ENCRYPT_MODE, keySpec)
        cipher.doFinal(compressed.toByteArray())
    } catch (_: Throwable) {
        null
    }

    private fun writeIntLE(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 24) and 0xFF)
    }

    private fun writeFloatLE(out: ByteArrayOutputStream, value: Float) {
        writeIntLE(out, java.lang.Float.floatToRawIntBits(value))
    }
}
