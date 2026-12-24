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
import kotlin.math.roundToInt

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
 * Pure Kotlin Shazam v2 audio signature generator (SongRec algorithm, zero native/ML code).
 *
 * Processes 16kHz mono PCM via 2048-point Hann-windowed STFT (128-sample hop), performs
 * 2D time-frequency peak spreading & local maximum extraction across four Shazam bands,
 * and serializes into Shazam's 48-byte CRC32 header + TLV band payload (`data:audio/vnd.shazam.sig;base64,...`).
 */
object ShazamSignatureGenerator {

    const val TARGET_SAMPLE_RATE = 16_000
    private const val FFT_SIZE = 2048
    private const val HOP_SIZE = 128
    private const val SPECTRUM_BINS = FFT_SIZE / 2 + 1 // 1025
    private const val RING_SIZE = 256
    private const val MIN_SAMPLES = FFT_SIZE + HOP_SIZE * 16

    private const val MAGIC_1 = 0xcafe2580.toInt()
    private const val MAGIC_2 = 0x94119c00.toInt()
    private const val SAMPLE_RATE_ID_16000 = 3
    private const val BAND_BASE_TAG = 0x60030040

    private val HANN_WINDOW = DoubleArray(FFT_SIZE) { i ->
        // Matches SongRec's numpy.hanning(2050)[1:-1] symmetric Hann window.
        0.5 * (1.0 - kotlin.math.cos(2.0 * kotlin.math.PI * (i + 1) / (FFT_SIZE + 1)))
    }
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

        val fftRing = Array(RING_SIZE) { DoubleArray(SPECTRUM_BINS) }
        val spreadRing = Array(RING_SIZE) { DoubleArray(SPECTRUM_BINS) }
        val real = DoubleArray(FFT_SIZE)
        val imag = DoubleArray(FFT_SIZE)

        val bandPeaks = Array(4) { ArrayList<FrequencyPeak>() }

        var numSpreads = 0
        var ringPos = 0
        var offset = 0

        while (offset + FFT_SIZE <= samples.size) {
            // 1. Windowed FFT
            for (i in 0 until FFT_SIZE) {
                real[i] = samples[offset + i].toDouble() * HANN_WINDOW[i]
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
            spread[SPECTRUM_BINS - 2] = max(spec[SPECTRUM_BINS - 2], spec[SPECTRUM_BINS - 1])
            spread[SPECTRUM_BINS - 1] = spec[SPECTRUM_BINS - 1]

            // 3. Time spreading backward across offsets -2, -4, -7
            val spreadsBack = intArrayOf(2, 4, 7)
            for (back in spreadsBack) {
                if (numSpreads >= back) {
                    val targetSlot = (ringPos - back + RING_SIZE) % RING_SIZE
                    val targetArr = spreadRing[targetSlot]
                    for (bin in 0 until SPECTRUM_BINS) {
                        if (spread[bin] > targetArr[bin]) {
                            targetArr[bin] = spread[bin]
                        }
                    }
                }
            }

            ringPos = (ringPos + 1) % RING_SIZE
            numSpreads++

            // 4. Peak recognition once history reaches 46 frames (exact SongRec constellation rules)
            if (numSpreads >= 46) {
                val candidatePass = numSpreads - 46
                val candidateSlot = (ringPos - 46 + RING_SIZE) % RING_SIZE
                val candidateSpec = fftRing[candidateSlot]
                val spreadMinus49 = spreadRing[(ringPos - 49 + RING_SIZE) % RING_SIZE]

                for (bin in 10 until 1015) {
                    val value = candidateSpec[bin]
                    if (value < 1.0 / 64.0) continue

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
                        val slot = ((ringPos + dt) % RING_SIZE + RING_SIZE) % RING_SIZE
                        val n = spreadRing[slot][bin - 1]
                        if (n > maxTimeNeighbor) maxTimeNeighbor = n
                    }
                    if (value <= maxTimeNeighbor) continue

                    // Quadratic peak magnitude & parabolic frequency interpolation
                    val logBefore = max(1.0 / 64.0, candidateSpec[bin - 1])
                    val logCenter = max(1.0 / 64.0, value)
                    val logAfter = max(1.0 / 64.0, candidateSpec[bin + 1])

                    val peakMag = (ln(logCenter) * 1477.3 + 6144.0).roundToInt().coerceIn(0, 65535)
                    val peakMagBefore = (ln(logBefore) * 1477.3 + 6144.0).roundToInt().toDouble()
                    val peakMagAfter = (ln(logAfter) * 1477.3 + 6144.0).roundToInt().toDouble()

                    val peakVariation1 = peakMag * 2.0 - peakMagBefore - peakMagAfter
                    val peakVariation2 = if (peakVariation1 > 1e-6) {
                        (peakMagAfter - peakMagBefore) * 32.0 / peakVariation1
                    } else {
                        0.0
                    }

                    val correctedBin = (bin * 64 + peakVariation2.roundToInt()).coerceIn(0, 65535)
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

    private fun bandForFreqHz(freqHz: Double): Int = when {
        freqHz >= 250.0 && freqHz < 520.0 -> 0
        freqHz >= 520.0 && freqHz < 1450.0 -> 1
        freqHz >= 1450.0 && freqHz < 3500.0 -> 2
        freqHz >= 3500.0 && freqHz <= 5500.0 -> 3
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
        buffer.putInt(bodySize)
        buffer.putInt(MAGIC_2)
        buffer.putInt(0)
        buffer.putInt(0)
        buffer.putInt(0)
        buffer.putInt(SAMPLE_RATE_ID_16000 shl 27)
        buffer.putInt(0)
        buffer.putInt(0)
        buffer.putInt(numSamples + (TARGET_SAMPLE_RATE * 0.24).toInt())
        buffer.putInt((15 shl 19) + 0x40000)

        // Top-level TLV container (0x40000000)
        buffer.putInt(0x40000000)
        buffer.putInt(contents.size)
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
