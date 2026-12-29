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

@file:Suppress("DEPRECATION") // Sole 3.x protocol conversion boundary: SuperLyricData is deprecated in 4.0

package com.hchen.superlyricx.service.bridge

import com.hchen.superlyricapi.SuperLyricData
import com.hchen.superlyricapi.SuperLyricLine
import com.hchen.superlyricapi.SuperLyricWord
import com.hchen.superlyricapi.model.Line
import com.hchen.superlyricapi.model.Lyric
import com.hchen.superlyricapi.model.Word
import com.hchen.superlyricx.kernel.model.LyricDoc
import com.hchen.superlyricx.kernel.model.LyricLine
import com.hchen.superlyricx.kernel.model.LyricWord

/**
 * Sole conversion boundary between kernel [LyricDoc], 4.0 [Lyric], and 3.x [SuperLyricData].
 *
 * Core runtime sessions store ONLY 4.0 [Lyric].
 * Before the first line starts (`index < 0`), both `<35` and `>=35` 3.x receivers receive
 * metadata only with `currentLyricIndex = -1` and NO `lyric` or `allLyrics`.
 */
object LyricDocAdapter {

    @JvmStatic
    fun toLyric(doc: LyricDoc): Lyric? {
        if (doc.isEmpty) return null
        val lines = doc.lines.map { line ->
            Line(
                line.text,
                line.startMs,
                line.endMs,
                line.words.takeIf { it.isNotEmpty() }?.map { Word(it.text, it.startMs, it.endMs) },
                line.translation?.takeIf { it.isNotEmpty() },
                line.phonetic?.takeIf { it.isNotEmpty() },
            )
        }
        return Lyric(
            doc.lyricId?.takeIf { it.isNotBlank() } ?: fallbackId(doc),
            doc.title.orEmpty(),
            doc.artist.orEmpty(),
            doc.album.orEmpty(),
            doc.durationMs.coerceAtLeast(0L),
            lines,
        )
    }

    @JvmStatic
    fun withDuration(lyric: Lyric, durationMs: Long): Lyric {
        if (durationMs <= 0L || lyric.duration > 0L) return lyric
        return Lyric(
            lyric.id,
            lyric.title,
            lyric.artist,
            lyric.album,
            durationMs,
            lyric.lines,
        )
    }

    @JvmStatic
    fun fromLegacy(data: SuperLyricData?): Lyric? = toLyric(fromLegacyDoc(data))

    /**
     * Metadata-only 3.x packet sent before the first line starts (`index == -1`).
     * Never populates `lyric` or `allLyrics`.
     */
    @JvmStatic
    fun toLegacyMetadataOnly(lyric: Lyric, positionMs: Long): SuperLyricData =
        legacyMetadata(lyric, positionMs)

    /**
     * 3.x outbound projection for `superlyricapi_version_code >= 35`.
     * Before the first line (`index < 0`), returns metadata only without `lyric` or `allLyrics`.
     */
    @JvmStatic
    fun toLegacyFull(lyric: Lyric, index: Int, positionMs: Long): SuperLyricData {
        val data = legacyMetadata(lyric, positionMs)
        if (index < 0) return data

        val lines = lyric.lines.map(::toParcelableLine)
        data.setAllLyrics(lines.toTypedArray())
        val current = lines.getOrNull(index) ?: return data
        data.setCurrentLyricIndex(index)
            .setLyric(current)
        current.translation?.let { data.setTranslation(SuperLyricLine(it, current.startTime, current.endTime)) }
        current.secondary?.let { data.setSecondary(SuperLyricLine(it, current.startTime, current.endTime)) }
        return data
    }

    /**
     * 3.x outbound projection for `superlyricapi_version_code < 35` (or missing): current line only.
     * Before the first line (`index < 0`), returns metadata only without `lyric` or `allLyrics`.
     */
    @JvmStatic
    fun toLegacyLine(lyric: Lyric, index: Int, positionMs: Long): SuperLyricData? {
        if (index < 0) return legacyMetadata(lyric, positionMs)
        val current = lyric.lines.getOrNull(index) ?: return null
        val line = toParcelableLine(current)

        val data = legacyMetadata(lyric, positionMs)
            .setCurrentLyricIndex(index)
            .setLyric(line)

        line.translation?.let { data.setTranslation(SuperLyricLine(it, line.startTime, line.endTime)) }
        line.secondary?.let { data.setSecondary(SuperLyricLine(it, line.startTime, line.endTime)) }
        return data
    }

    /**
     * Unified 3.x projection dispatch enforcing `<35` vs `>=35` capability split and
     * pre-first-line `index == -1` no-lyric constraint.
     */
    @JvmStatic
    fun projectLegacy(
        lyric: Lyric,
        index: Int,
        positionMs: Long,
        fullSource: Boolean,
        supportsFullLegacy: Boolean,
    ): SuperLyricData? {
        if (index < 0) return toLegacyMetadataOnly(lyric, positionMs)
        return if (fullSource && supportsFullLegacy) {
            toLegacyFull(lyric, index, positionMs)
        } else {
            toLegacyLine(lyric, index, positionMs)
        }
    }

    private fun legacyMetadata(lyric: Lyric, positionMs: Long): SuperLyricData = SuperLyricData()
        .setTitle(lyric.title)
        .setArtist(lyric.artist)
        .setAlbum(lyric.album)
        .setLyricId(lyric.id)
        .setDuration(lyric.duration.coerceAtLeast(0L))
        .setCurrentLyricIndex(-1)
        .setPosition(positionMs.coerceAtLeast(0L))

    private fun fromLegacyDoc(data: SuperLyricData?): LyricDoc {
        if (data == null) return LyricDoc.EMPTY
        val lines = data.allLyrics?.mapNotNull(::fromParcelableLine).orEmpty()
        return LyricDoc(
            lines = if (lines.isNotEmpty()) lines else singleLineFallback(data),
            title = data.title.orEmpty(),
            artist = data.artist.orEmpty(),
            album = data.album.orEmpty(),
            durationMs = if (data.duration > 0L) data.duration else 0L,
            lyricId = data.lyricId,
        )
    }

    private fun singleLineFallback(data: SuperLyricData): List<LyricLine> {
        val line = data.lyric?.let(::fromParcelableLine) ?: return emptyList()
        return listOf(
            LyricLine(
                startMs = line.startMs,
                endMs = line.endMs,
                text = line.text,
                translation = data.translation?.text?.takeIf { it.isNotEmpty() } ?: line.translation,
                phonetic = data.secondary?.text?.takeIf { it.isNotEmpty() } ?: line.phonetic,
                words = line.words,
            )
        )
    }

    private fun toParcelableLine(line: Line): SuperLyricLine {
        val words = line.words
            ?.map { SuperLyricWord(it.text, it.start, it.end) }
            ?.toTypedArray()
            ?.takeIf { it.isNotEmpty() }
        return SuperLyricLine(
            line.text,
            words,
            line.translation?.takeIf { it.isNotEmpty() },
            line.phonetic?.takeIf { it.isNotEmpty() },
            line.start,
            line.end,
        )
    }

    private fun fromParcelableLine(line: SuperLyricLine): LyricLine? {
        val text = line.text
        if (text.isEmpty()) return null
        return LyricLine(
            startMs = line.startTime,
            endMs = line.endTime,
            text = text,
            translation = line.translation?.takeIf { it.isNotEmpty() },
            phonetic = line.secondary?.takeIf { it.isNotEmpty() },
            words = line.words?.map { LyricWord(it.word, it.startTime, it.endTime) }.orEmpty(),
        )
    }

    private fun fallbackId(doc: LyricDoc): String =
        "slx:${doc.title.trim()}##${doc.artist.trim()}"
}
