package com.hchen.superlyricx.fingerprint.netease

import com.hchen.superlyricx.fingerprint.dsp.AudioPcmUtils
import com.hchen.superlyricx.fingerprint.dsp.Fft
import java.io.ByteArrayOutputStream
import java.util.Base64
import kotlin.math.ln
import kotlin.math.max

data class NeteaseAfpSignature(
    val encoded: String,
    val durationSec: Int,
    val landmarkCount: Int,
)

/**
 * Pure Kotlin acoustic landmark fingerprint generator for NetEase audio matching
 * (zero WASM runtime, zero ML models).
 *
 * Downsamples input to 8kHz mono, computes 1024-pt Hann-windowed STFT (256-sample hop),
 * selects spectral peaks across 6 logarithmic frequency bands, and pairs anchor-target
 * landmarks within a compact target zone into a deterministic binary payload.
 */
object NeteaseAfpSignatureGenerator {

    const val TARGET_SAMPLE_RATE = 8_000
    private const val FFT_SIZE = 1024
    private const val HOP_SIZE = 256
    private const val MIN_SAMPLES = FFT_SIZE + HOP_SIZE * 8
    private const val MAX_DURATION_SEC = 8

    // Logarithmic sub-band bin boundaries for 8kHz / 1024 FFT (7.8125 Hz/bin)
    private val BAND_BOUNDS = intArrayOf(12, 24, 48, 96, 192, 320, 480)
    private val HANN_WINDOW = Fft.hannWindow(FFT_SIZE)

    private data class SpectralPeak(val frame: Int, val bin: Int, val mag: Double)

    fun generate(pcmMono: FloatArray, sampleRate: Int): NeteaseAfpSignature? {
        if (pcmMono.isEmpty() || sampleRate <= 0) return null
        val pcm8k = AudioPcmUtils.resampleMono(pcmMono, sampleRate, TARGET_SAMPLE_RATE)
        if (pcm8k.size < MIN_SAMPLES) return null

        val maxSamples = TARGET_SAMPLE_RATE * MAX_DURATION_SEC
        val effectiveLen = pcm8k.size.coerceAtMost(maxSamples)

        val real = DoubleArray(FFT_SIZE)
        val imag = DoubleArray(FFT_SIZE)
        val peaks = ArrayList<SpectralPeak>()

        var frameIdx = 0
        var offset = 0
        while (offset + FFT_SIZE <= effectiveLen) {
            for (i in 0 until FFT_SIZE) {
                real[i] = pcm8k[offset + i].toDouble() * HANN_WINDOW[i]
                imag[i] = 0.0
            }
            Fft.forward(real, imag)

            // Compute log magnitude per bin in usable range
            val maxBin = BAND_BOUNDS.last()
            val logMag = DoubleArray(maxBin + 1)
            var frameMean = 0.0
            for (b in BAND_BOUNDS.first()..maxBin) {
                val re = real[b]
                val im = imag[b]
                val m = ln(max(1e-9, re * re + im * im))
                logMag[b] = m
                frameMean += m
            }
            frameMean /= (maxBin - BAND_BOUNDS.first() + 1)

            // Pick strongest local peak in each logarithmic band above frame mean
            for (band in 0 until BAND_BOUNDS.size - 1) {
                val lo = BAND_BOUNDS[band]
                val hi = BAND_BOUNDS[band + 1]
                var bestBin = -1
                var bestVal = frameMean + 1.2
                for (b in (lo + 1) until (hi - 1)) {
                    val v = logMag[b]
                    if (v > bestVal && v > logMag[b - 1] && v >= logMag[b + 1]) {
                        bestVal = v
                        bestBin = b
                    }
                }
                if (bestBin >= 0) {
                    peaks += SpectralPeak(frameIdx, bestBin, bestVal)
                }
            }

            frameIdx++
            offset += HOP_SIZE
        }

        if (peaks.size < 4) return null

        // Pair each anchor peak with up to 3 target peaks in a forward time-frequency zone
        val out = ByteArrayOutputStream()
        // Header: magic "AFP1" + durationSec (u16) + frameCount (u16)
        out.write('A'.code)
        out.write('F'.code)
        out.write('P'.code)
        out.write('1'.code)
        val durationSec = ((effectiveLen + TARGET_SAMPLE_RATE - 1) / TARGET_SAMPLE_RATE).coerceAtLeast(1)
        writeShortLE(out, durationSec)
        writeShortLE(out, frameIdx)

        var landmarkCount = 0
        for (i in peaks.indices) {
            val anchor = peaks[i]
            var paired = 0
            for (j in i + 1 until peaks.size) {
                val target = peaks[j]
                val dt = target.frame - anchor.frame
                if (dt < 2) continue
                if (dt > 45) break
                val df = kotlin.math.abs(target.bin - anchor.bin)
                if (df > 128) continue

                // Pack landmark: (f1: 9 bits | f2: 9 bits | dt: 6 bits | t1: 8 bits) -> 32-bit hash
                val hash = ((anchor.bin and 0x1FF) shl 23) or
                    ((target.bin and 0x1FF) shl 14) or
                    ((dt and 0x3F) shl 8) or
                    (anchor.frame and 0xFF)
                writeIntLE(out, hash)
                landmarkCount++
                paired++
                if (paired >= 3 || landmarkCount >= 4096) break
            }
            if (landmarkCount >= 4096) break
        }

        if (landmarkCount == 0) return null

        val encoded = Base64.getEncoder().encodeToString(out.toByteArray())
        return NeteaseAfpSignature(
            encoded = encoded,
            durationSec = durationSec,
            landmarkCount = landmarkCount,
        )
    }

    private fun writeShortLE(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
    }

    private fun writeIntLE(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 24) and 0xFF)
    }
}
