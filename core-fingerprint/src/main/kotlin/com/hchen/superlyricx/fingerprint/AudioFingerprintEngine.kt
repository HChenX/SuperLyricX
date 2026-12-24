package com.hchen.superlyricx.fingerprint

import com.hchen.superlyricx.fingerprint.dsp.AudioPcmUtils
import com.hchen.superlyricx.fingerprint.netease.NeteaseAfpSignature
import com.hchen.superlyricx.fingerprint.netease.NeteaseAfpSignatureGenerator
import com.hchen.superlyricx.fingerprint.shazam.ShazamSignature
import com.hchen.superlyricx.fingerprint.shazam.ShazamSignatureGenerator

data class FingerprintBundle(
    val shazam: ShazamSignature?,
    val neteaseAfp: NeteaseAfpSignature?,
    val durationMs: Long,
    val rmsEnergy: Float,
) {
    val hasAnySignature: Boolean get() = shazam != null || neteaseAfp != null
}

/**
 * Pure DSP audio fingerprint facade.
 *
 * Accepts in-memory mono PCM samples, rejects silence/too-short buffers,
 * and computes requested Shazam and/or NetEase AFP signatures with zero disk I/O or ML models.
 */
object AudioFingerprintEngine {

    const val MIN_RMS_THRESHOLD = 0.003f

    fun extract(
        pcmMono: FloatArray,
        sampleRate: Int,
        includeShazam: Boolean = true,
        includeNeteaseAfp: Boolean = true,
        minRms: Float = MIN_RMS_THRESHOLD,
    ): FingerprintBundle? {
        if (pcmMono.isEmpty() || sampleRate <= 0) return null
        val rms = AudioPcmUtils.rmsEnergy(pcmMono)
        if (rms < minRms) return null

        val durationMs = (pcmMono.size.toLong() * 1000L) / sampleRate
        val shazam = if (includeShazam) ShazamSignatureGenerator.generate(pcmMono, sampleRate) else null
        val afp = if (includeNeteaseAfp) NeteaseAfpSignatureGenerator.generate(pcmMono, sampleRate) else null
        return FingerprintBundle(
            shazam = shazam,
            neteaseAfp = afp,
            durationMs = durationMs,
            rmsEnergy = rms,
        )
    }
}
