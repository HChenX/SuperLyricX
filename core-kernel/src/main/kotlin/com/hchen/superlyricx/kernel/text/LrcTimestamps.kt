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

package com.hchen.superlyricx.kernel.text

import com.hchen.superlyricx.kernel.model.LyricDoc

object LrcTimestamps {
    private val TIME_TAG = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")

    @JvmStatic
    fun timestampOf(minStr: String, secStr: String, fracStr: String): Long {
        val minutes = minStr.toLongOrNull() ?: 0L
        val seconds = secStr.toLongOrNull() ?: 0L
        val millis = when (fracStr.length) {
            0 -> 0L
            1 -> (fracStr.toLongOrNull() ?: 0L) * 100L
            2 -> (fracStr.toLongOrNull() ?: 0L) * 10L
            else -> fracStr.take(3).toLongOrNull() ?: 0L
        }
        return (minutes * 60L + seconds) * 1000L + millis
    }

    /**
     * Normalizes `[mm:ss]`, `[mm:ss:xx]`, and `[mm:ss.xx]` timestamps to 3-digit `[mm:ss.xxx]`
     * so `lyrics-core` parses them reliably.
     */
    @JvmStatic
    fun canonicalize(text: String): String =
        TIME_TAG.replace(text) { m ->
            val mm = m.groupValues[1].padStart(2, '0')
            val ss = m.groupValues[2].padStart(2, '0')
            val frac = m.groupValues[3]
            val ms = when (frac.length) {
                0 -> "000"
                1 -> "${frac}00"
                2 -> "${frac}0"
                else -> frac.take(3)
            }
            "[$mm:$ss.$ms]"
        }
}

object LrcOffset {
    private val OFFSET_LINE = Regex("""^\s*\[offset:\s*(-?\d+)\s*]\s*$""", RegexOption.IGNORE_CASE)

    data class Parsed(val text: String, val offsetMs: Long)

    @JvmStatic
    fun parse(text: String): Parsed {
        var offset = 0L
        val out = StringBuilder(text.length)
        for (line in text.lineSequence()) {
            val m = OFFSET_LINE.matchEntire(line)
            if (m != null) {
                offset = m.groupValues[1].toLongOrNull() ?: 0L
                continue
            }
            out.append(line).append('\n')
        }
        return Parsed(out.toString().trimEnd('\n'), offset)
    }

    @JvmStatic
    fun apply(doc: LyricDoc, offsetMs: Long): LyricDoc {
        if (offsetMs == 0L) return doc
        val shiftedLines = doc.lines.map { line ->
            val newStart = (line.startMs - offsetMs).coerceAtLeast(0L)
            val newEnd = (line.endMs - offsetMs).coerceAtLeast(newStart)
            val newWords = line.words.map { w ->
                val ws = (w.startMs - offsetMs).coerceAtLeast(newStart)
                val we = (w.endMs - offsetMs).coerceAtLeast(ws)
                w.copy(startMs = ws, endMs = we)
            }
            line.copy(startMs = newStart, endMs = newEnd, words = newWords)
        }
        return doc.copy(lines = shiftedLines)
    }
}
