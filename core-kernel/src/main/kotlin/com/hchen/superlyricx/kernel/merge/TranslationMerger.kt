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

package com.hchen.superlyricx.kernel.merge

import com.hchen.superlyricx.kernel.model.LyricDoc
import com.hchen.superlyricx.kernel.text.LrcTimestamps
import com.hchen.superlyricx.kernel.text.LyricText
import kotlin.math.abs

enum class SidecarChannel {
    TRANSLATION,
    PHONETIC,
}

data class TimeText(
    val startMs: Long,
    val text: String,
)

object TranslationMerger {
    private const val ALIGN_TOLERANCE_MS = 400L
    private val LRC_LINE = Regex("""^\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?](.*)$""")
    private val BRACKET_MS_LINE = Regex("""^\[(\d+),(\d+)](.*)$""")
    private val WORD_TAG = Regex("""\(\d+,\d+(?:,\d+)?\)|<\d+,\d+(?:,\d+)?>""")

    fun parseSidecarText(text: String?): List<TimeText> {
        if (text.isNullOrBlank()) return emptyList()
        val canonical = LrcTimestamps.canonicalize(text)
        val entries = ArrayList<TimeText>()
        for (raw in canonical.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val lrc = LRC_LINE.find(line)
            val ms = if (lrc == null) BRACKET_MS_LINE.find(line) else null
            if (lrc == null && ms == null) continue
            val startMs = if (lrc != null) {
                LrcTimestamps.timestampOf(lrc.groupValues[1], lrc.groupValues[2], lrc.groupValues[3])
            } else {
                ms!!.groupValues[1].toLongOrNull() ?: continue
            }
            val body = if (lrc != null) lrc.groupValues[4] else ms!!.groupValues[3]
            val cleaned = LyricText.cleanInvisibleChars(
                LyricText.decodeEntities(WORD_TAG.replace(body, ""))
            ).trim()
            if (cleaned.isEmpty() || cleaned == "//") continue
            entries += TimeText(startMs, cleaned)
        }
        return entries
    }

    fun attach(doc: LyricDoc, entries: List<TimeText>, channel: SidecarChannel): LyricDoc {
        if (doc.isEmpty || entries.isEmpty()) return doc
        val sortedEntries = entries.sortedBy { it.startMs }
        val used = BooleanArray(sortedEntries.size)

        val updated = doc.lines.map { line ->
            var bestIdx = -1
            var bestDiff = Long.MAX_VALUE
            for (i in sortedEntries.indices) {
                if (used[i]) continue
                val diff = abs(sortedEntries[i].startMs - line.startMs)
                if (diff <= ALIGN_TOLERANCE_MS && diff < bestDiff) {
                    bestDiff = diff
                    bestIdx = i
                }
            }
            if (bestIdx < 0) {
                line
            } else {
                used[bestIdx] = true
                val value = sortedEntries[bestIdx].text
                when (channel) {
                    SidecarChannel.TRANSLATION ->
                        if (line.translation.isNullOrBlank()) line.copy(translation = value) else line

                    SidecarChannel.PHONETIC ->
                        if (line.phonetic.isNullOrBlank()) line.copy(phonetic = value) else line
                }
            }
        }
        return doc.copy(lines = updated)
    }
}
