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

package com.hchen.superlyricx.kernel.sync

import kotlin.math.abs

enum class OffsetEvidenceSource {
    FINGERPRINT,
    ENVELOPE,
}

data class OffsetObservation(
    val windowStartMs: Long,
    val offsetMs: Long,
    val source: OffsetEvidenceSource,
    val confidence: Double = 1.0,
)

sealed class ConsensusDecision {
    data class Locked(val offsetMs: Long, val reason: String) : ConsensusDecision()
    data class NeedConfirmation(val provisionalOffsetMs: Long, val minNextWindowStartMs: Long) : ConsensusDecision()
    data class RejectedOutlier(val reason: String) : ConsensusDecision()
}

/**
 * Multi-window consensus engine guarding against single-shot ±3s offset glitches.
 *
 * Invariants:
 * 1. Small jitter within `+/- deadbandMs` (default 300ms) snaps to `0ms`.
 * 2. A high-confidence `0ms` observation locks `0ms` immediately (zero unnecessary recapture).
 * 3. A single non-zero estimate NEVER applies immediately; at least [minConsensusWindows]
 *    time-separated windows (`>= minWindowSeparationMs` apart) must agree within
 *    `+/- consensusToleranceMs` before locking their median offset.
 * 4. If a provisional non-zero estimate is contradicted by a later `0ms` window (typical of
 *    intro noise or repeated-riff fingerprint glitches), the outlier is rejected and `0ms` locks.
 */
class OffsetConsensusTracker(
    private val maxAbsOffsetMs: Long = DEFAULT_MAX_ABS_OFFSET_MS,
    private val deadbandMs: Long = DEFAULT_DEADBAND_MS,
    private val consensusToleranceMs: Long = DEFAULT_CONSENSUS_TOLERANCE_MS,
    private val minWindowSeparationMs: Long = DEFAULT_MIN_SEPARATION_MS,
    private val minConsensusWindows: Int = DEFAULT_MIN_CONSENSUS_WINDOWS,
    private val maxCheckpoints: Int = DEFAULT_MAX_CHECKPOINTS,
) {
    private val observations = ArrayList<OffsetObservation>()
    private var lockedOffsetMs: Long? = null

    @Synchronized
    fun reset() {
        observations.clear()
        lockedOffsetMs = null
    }

    @Synchronized
    fun lockedOffset(): Long? = lockedOffsetMs

    @Synchronized
    fun record(observation: OffsetObservation): ConsensusDecision {
        lockedOffsetMs?.let { return ConsensusDecision.Locked(it, "already locked") }

        if (abs(observation.offsetMs) > maxAbsOffsetMs) {
            return ConsensusDecision.RejectedOutlier("offset out of range: ${observation.offsetMs}ms")
        }

        val normalizedMs = if (abs(observation.offsetMs) < deadbandMs) 0L else observation.offsetMs
        val normalized = observation.copy(offsetMs = normalizedMs)

        // Reject duplicate windows that are too close in time to provide independent confirmation
        // unless this observation is an exact zero confirmation.
        val isDuplicateNearWindow = observations.any {
            abs(it.windowStartMs - normalized.windowStartMs) < minWindowSeparationMs / 2L &&
                it.source == normalized.source
        }
        if (isDuplicateNearWindow) {
            return ConsensusDecision.NeedConfirmation(
                provisionalOffsetMs = normalizedMs,
                minNextWindowStartMs = normalized.windowStartMs + minWindowSeparationMs,
            )
        }

        observations.add(normalized)

        // Fast-path: confident zero alignment on first check -> lock 0ms immediately.
        if (normalizedMs == 0L && observations.size == 1 &&
            (normalized.source == OffsetEvidenceSource.FINGERPRINT || normalized.confidence >= 0.65)
        ) {
            lockedOffsetMs = 0L
            return ConsensusDecision.Locked(0L, "confident zero alignment")
        }

        // Check for a valid time-separated agreeing cluster (including 0ms clusters).
        val bestCluster = findBestIndependentCluster()
        if (bestCluster.size >= minConsensusWindows) {
            val sorted = bestCluster.map { it.offsetMs }.sorted()
            val median = sorted[sorted.size / 2]
            val finalOffset = if (abs(median) < deadbandMs) 0L else median
            lockedOffsetMs = finalOffset
            return ConsensusDecision.Locked(
                finalOffset,
                "multi-window consensus (${bestCluster.size} windows, median=${finalOffset}ms)",
            )
        }

        // If an earlier non-zero glitch is contradicted by a later independent 0ms observation,
        // prefer safe 0ms unless a non-zero cluster already exists.
        if (normalizedMs == 0L && observations.size >= 2) {
            val hasEarlierNonZero = observations.any { it.offsetMs != 0L }
            if (hasEarlierNonZero) {
                lockedOffsetMs = 0L
                return ConsensusDecision.Locked(0L, "single non-zero outlier contradicted by zero window")
            }
        }

        if (observations.size >= maxCheckpoints) {
            lockedOffsetMs = 0L
            return ConsensusDecision.Locked(0L, "no consensus across $maxCheckpoints windows; keeping 0ms")
        }

        return ConsensusDecision.NeedConfirmation(
            provisionalOffsetMs = normalizedMs,
            minNextWindowStartMs = normalized.windowStartMs + minWindowSeparationMs,
        )
    }

    private fun findBestIndependentCluster(): List<OffsetObservation> {
        var best: List<OffsetObservation> = emptyList()
        for (anchor in observations) {
            val candidates = observations
                .filter { abs(it.offsetMs - anchor.offsetMs) <= consensusToleranceMs }
                .sortedBy { it.windowStartMs }

            // Greedily select maximally time-separated subset (>= minWindowSeparationMs apart)
            val independent = ArrayList<OffsetObservation>()
            for (cand in candidates) {
                if (independent.isEmpty() ||
                    cand.windowStartMs - independent.last().windowStartMs >= minWindowSeparationMs
                ) {
                    independent.add(cand)
                }
            }
            if (independent.size > best.size) {
                best = independent
            }
        }
        return best
    }

    companion object {
        const val DEFAULT_MAX_ABS_OFFSET_MS = 12_000L
        const val DEFAULT_DEADBAND_MS = 300L
        const val DEFAULT_CONSENSUS_TOLERANCE_MS = 400L
        const val DEFAULT_MIN_SEPARATION_MS = 8_000L
        const val DEFAULT_MIN_CONSENSUS_WINDOWS = 2
        const val DEFAULT_MAX_CHECKPOINTS = 3
    }
}
