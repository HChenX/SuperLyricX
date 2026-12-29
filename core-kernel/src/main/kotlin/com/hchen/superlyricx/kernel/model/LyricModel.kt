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

package com.hchen.superlyricx.kernel.model

/**
 * Pure JVM lyric domain model with zero Android dependencies.
 */
data class LyricWord(
    val text: String,
    val startMs: Long,
    val endMs: Long,
) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
}

data class LyricLine(
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val translation: String? = null,
    val phonetic: String? = null,
    val words: List<LyricWord> = emptyList(),
) {
    val hasWords: Boolean get() = words.isNotEmpty()
    val hasTranslation: Boolean get() = !translation.isNullOrEmpty()
    val hasPhonetic: Boolean get() = !phonetic.isNullOrEmpty()
}

data class LyricDoc(
    val lines: List<LyricLine>,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val durationMs: Long = 0L,
    val lyricId: String? = null,
) {
    val isEmpty: Boolean get() = lines.isEmpty()

    companion object {
        @JvmField
        val EMPTY = LyricDoc(emptyList())
    }
}

/**
 * Placeholder factory only permitted when a source explicitly returns [LyricOutcome.NoLyrics].
 */
object PureMusicDoc {
    const val DEFAULT_TEXT = "纯音乐，请欣赏"

    fun create(
        title: String = "",
        artist: String = "",
        album: String = "",
        durationMs: Long = 0L,
        lyricId: String? = null,
        text: String = DEFAULT_TEXT,
    ): LyricDoc {
        val endMs = if (durationMs > 0L) durationMs else 300_000L
        return LyricDoc(
            lines = listOf(LyricLine(startMs = 0L, endMs = endMs, text = text)),
            title = title,
            artist = artist,
            album = album,
            durationMs = durationMs.coerceAtLeast(0L),
            lyricId = lyricId,
        )
    }
}
