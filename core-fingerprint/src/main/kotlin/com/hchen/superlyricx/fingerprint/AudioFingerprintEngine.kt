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
