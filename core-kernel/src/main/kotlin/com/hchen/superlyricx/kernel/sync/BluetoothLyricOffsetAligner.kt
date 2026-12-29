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

import com.hchen.superlyricx.kernel.model.LyricDoc
import kotlin.math.abs

/**
 * Deterministic timeline offset aligner driven by incoming player Bluetooth/AVRCP lyrics.
 *
 * Many music players stream their own synced lyric lines into `MediaMetadata.title` alongside
 * the current `PlaybackState.position`. By matching unambiguous incoming lyric lines against the
 * fetched [LyricDoc] and requiring multi-line consensus, this aligner recovers the exact
 * millisecond offset (`offsetMs = docLine.startMs - playerPosMs`) with zero audio capture and
 * zero network calls.
 *
 * Safety invariants:
 * - Skips credit/header lines, short lines (< 4 normalized chars), and the track title itself.
 * - Rejects ambiguous matches where multiple lines within +/-15s match the same text (e.g. chorus).
 * - Requires at least [MIN_CONSENSUS_LINES] distinct lines agreeing within [CONSENSUS_TOLERANCE_MS].
 * - Applies a [DEADBAND_MS] deadband so normal ~150ms Bluetooth ticker latency does not shift
 *   already-aligned lyrics.
 */
class BluetoothLyricOffsetAligner(
    private val maxAbsOffsetMs: Long = DEFAULT_MAX_OFFSET_MS,
    private val consensusToleranceMs: Long = CONSENSUS_TOLERANCE_MS,
    private val deadbandMs: Long = DEADBAND_MS,
) {
    private data class NormalizedLine(
        val index: Int,
        val startMs: Long,
        val normText: String,
    )

    private data class Observation(
        val lineIndex: Int,
        val offsetMs: Long,
    )

    private var docTitleNorm: String = ""
    private var indexedLines: List<NormalizedLine> = emptyList()
    private val observations = ArrayList<Observation>()
    private var lastAppliedOffsetMs: Long? = null

    @Synchronized
    fun reset(doc: LyricDoc? = null) {
        observations.clear()
        lastAppliedOffsetMs = null
        if (doc == null || doc.isEmpty) {
            docTitleNorm = ""
            indexedLines = emptyList()
            return
        }
        docTitleNorm = normalizeLine(doc.title)
        indexedLines = doc.lines.mapIndexedNotNull { idx, line ->
            if (EnvelopeOffsetEstimator.isNonVocalCreditLine(line, doc)) return@mapIndexedNotNull null
            val norm = normalizeLine(line.text)
            if (norm.length < MIN_NORMALIZED_LENGTH) return@mapIndexedNotNull null
            NormalizedLine(index = idx, startMs = line.startMs, normText = norm)
        }
    }

    /**
     * Feeds a raw `MediaMetadata.title` frame at [playerPosMs].
     *
     * @return a newly locked/refined `offsetMs` (`effectivePos = playerPosMs + offsetMs`),
     *         or `null` if no confident new offset update is available.
     */
    @Synchronized
    fun onLyricFrame(rawTitle: String?, playerPosMs: Long): Long? {
        if (indexedLines.isEmpty() || rawTitle.isNullOrBlank() || playerPosMs < 0L) return null

        // Multi-line Bluetooth lyrics typically place the original lyric on the first non-blank line.
        val firstLine = rawTitle.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: return null
        if (EnvelopeOffsetEstimator.CREDIT_LINE_REGEX.containsMatchIn(firstLine)) return null

        val normIncoming = normalizeLine(firstLine)
        if (normIncoming.length < MIN_NORMALIZED_LENGTH) return null
        if (docTitleNorm.isNotEmpty() && (normIncoming == docTitleNorm || normIncoming.startsWith(docTitleNorm))) {
            return null
        }

        val matches = indexedLines.filter { cand ->
            abs(cand.startMs - playerPosMs) <= AMBIGUITY_WINDOW_MS && isTextMatch(normIncoming, cand.normText)
        }
        // Require a unique match in the local +/-15s window so repeated chorus lines never mis-lock.
        if (matches.size != 1) return null

        val matched = matches[0]
        val rawOffset = matched.startMs - playerPosMs
        if (abs(rawOffset) > maxAbsOffsetMs) return null

        // Ignore repeated emissions of the same lyric line.
        if (observations.any { it.lineIndex == matched.index }) return null
        observations.add(Observation(matched.index, rawOffset))
        if (observations.size > MAX_OBSERVATIONS) {
            observations.removeAt(0)
        }

        // Find the largest agreeing cluster within consensusToleranceMs.
        var bestCluster: List<Long> = emptyList()
        for (anchor in observations) {
            val cluster = observations.map { it.offsetMs }.filter { abs(it - anchor.offsetMs) <= consensusToleranceMs }
            if (cluster.size > bestCluster.size) {
                bestCluster = cluster
            }
        }
        if (bestCluster.size < MIN_CONSENSUS_LINES) return null

        val sorted = bestCluster.sorted()
        val median = sorted[sorted.size / 2]
        val effectiveOffset = if (abs(median) < deadbandMs) 0L else median

        val prev = lastAppliedOffsetMs
        if (prev != null && abs(effectiveOffset - prev) < MIN_UPDATE_DELTA_MS) {
            return null
        }
        // Avoid emitting a redundant 0ms update before any non-zero offset has ever been applied.
        if (prev == null && effectiveOffset == 0L) {
            lastAppliedOffsetMs = 0L
            return null
        }
        lastAppliedOffsetMs = effectiveOffset
        return effectiveOffset
    }

    private fun isTextMatch(incoming: String, docLine: String): Boolean {
        if (incoming == docLine) return true
        val minLen = minOf(incoming.length, docLine.length)
        val maxLen = maxOf(incoming.length, docLine.length)
        if (minLen < 5) return false
        if (incoming.contains(docLine) || docLine.contains(incoming)) {
            return minLen.toDouble() / maxLen.toDouble() >= 0.80
        }
        return false
    }

    internal fun normalizeLine(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text.lowercase()) {
            if (Character.isLetterOrDigit(ch)) {
                sb.append(ch)
            }
        }
        return sb.toString()
    }

    companion object {
        const val DEFAULT_MAX_OFFSET_MS = 12_000L
        const val AMBIGUITY_WINDOW_MS = 15_000L
        const val CONSENSUS_TOLERANCE_MS = 450L
        const val DEADBAND_MS = 350L
        const val MIN_CONSENSUS_LINES = 2
        const val MIN_NORMALIZED_LENGTH = 4
        const val MIN_UPDATE_DELTA_MS = 200L
        private const val MAX_OBSERVATIONS = 8
    }
}
