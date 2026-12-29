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

package com.hchen.superlyricx.kernel.pipeline

import com.hchen.superlyricx.kernel.decode.DecodeException
import com.hchen.superlyricx.kernel.decode.KrcCipher
import com.hchen.superlyricx.kernel.decode.QrcCipher
import com.hchen.superlyricx.kernel.merge.SidecarChannel
import com.hchen.superlyricx.kernel.merge.TranslationMerger
import com.hchen.superlyricx.kernel.model.LyricDoc
import com.hchen.superlyricx.kernel.model.LyricLine
import com.hchen.superlyricx.kernel.model.LyricWord
import com.hchen.superlyricx.kernel.parse.KrcLanguage
import com.hchen.superlyricx.kernel.parse.QrcParser
import com.hchen.superlyricx.kernel.parse.TtmlParser
import com.hchen.superlyricx.kernel.text.LrcOffset
import com.hchen.superlyricx.kernel.text.LrcTimestamps
import com.hchen.superlyricx.kernel.text.LyricText
import com.mocharealm.accompanist.lyrics.core.model.ISyncedLine
import com.mocharealm.accompanist.lyrics.core.model.SyncedLyrics
import com.mocharealm.accompanist.lyrics.core.model.karaoke.KaraokeLine
import com.mocharealm.accompanist.lyrics.core.model.karaoke.KaraokeSyllable
import com.mocharealm.accompanist.lyrics.core.model.synced.SyncedLine
import com.mocharealm.accompanist.lyrics.core.parser.AutoParser
import java.nio.charset.StandardCharsets

enum class LyricFormat {
    AUTO,
    GENERAL,
    KRC,
    QRC,
    TTML,
}

data class LyricRequest @JvmOverloads constructor(
    val format: LyricFormat = LyricFormat.AUTO,
    val bytes: ByteArray? = null,
    val text: String? = null,
    val translationText: String? = null,
    val phoneticText: String? = null,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val durationMs: Long = 0L,
    val lyricId: String? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is LyricRequest) return false
        return format == other.format &&
            bytes.contentEquals(other.bytes) &&
            text == other.text &&
            translationText == other.translationText &&
            phoneticText == other.phoneticText &&
            title == other.title &&
            artist == other.artist &&
            album == other.album &&
            durationMs == other.durationMs &&
            lyricId == other.lyricId
    }

    override fun hashCode(): Int {
        var result = format.hashCode()
        result = 31 * result + (bytes?.contentHashCode() ?: 0)
        result = 31 * result + (text?.hashCode() ?: 0)
        result = 31 * result + (translationText?.hashCode() ?: 0)
        result = 31 * result + (phoneticText?.hashCode() ?: 0)
        result = 31 * result + title.hashCode()
        result = 31 * result + artist.hashCode()
        result = 31 * result + album.hashCode()
        result = 31 * result + durationMs.hashCode()
        result = 31 * result + (lyricId?.hashCode() ?: 0)
        return result
    }
}

/**
 * Unified lyric parsing pipeline reusing `lyrics-core` alongside KRC/QRC decryption,
 * sidecar translation/phonetic merging, and timeline normalization.
 *
 * Contract:
 * - A single line at `0ms` is valid.
 * - Zero parsed lines or parse failures return `null` (caller maps to `TransientFailure`, never `NoLyrics`).
 */
object LyricPipeline {
    private const val MAX_TEXT_CHARS = 2_000_000
    private const val DEFAULT_LAST_LINE_DURATION_MS = 5_000L
    private val autoParser = AutoParser()

    @Throws(DecodeException::class)
    fun parse(request: LyricRequest): LyricDoc? {
        val content = resolveContent(request) ?: return null
        if (content.isBlank() || content.length > MAX_TEXT_CHARS) return null

        val isTtml = request.format == LyricFormat.TTML ||
            (request.format == LyricFormat.AUTO && TtmlParser.looksLikeTtml(content))
        val isQrc = !isTtml && (request.format == LyricFormat.QRC || QrcCipher.isPlainQrc(content))
        val isKrc = !isTtml && (request.format == LyricFormat.KRC || content.contains("[language:"))

        val krcLanguage = if (isKrc) runCatching { KrcLanguage.extract(content) }.getOrNull() else null
        val mainInput = krcLanguage?.main ?: content

        var doc: LyricDoc = when {
            isTtml -> TtmlParser.parse(mainInput)
            isQrc -> parseQrcOrFallback(mainInput)
            else -> parseGeneral(mainInput)
        } ?: return null

        if (krcLanguage != null) {
            if (krcLanguage.translation.isNotEmpty()) {
                doc = TranslationMerger.attach(doc, krcLanguage.translation, SidecarChannel.TRANSLATION)
            }
            if (krcLanguage.phonetic.isNotEmpty()) {
                doc = TranslationMerger.attach(doc, krcLanguage.phonetic, SidecarChannel.PHONETIC)
            }
        }

        if (!request.translationText.isNullOrBlank()) {
            val entries = TranslationMerger.parseSidecarText(request.translationText)
            if (entries.isNotEmpty()) {
                doc = TranslationMerger.attach(doc, entries, SidecarChannel.TRANSLATION)
            }
        }
        if (!request.phoneticText.isNullOrBlank()) {
            val entries = TranslationMerger.parseSidecarText(request.phoneticText)
            if (entries.isNotEmpty()) {
                doc = TranslationMerger.attach(doc, entries, SidecarChannel.PHONETIC)
            }
        }

        val normalizedLines = normalizeLines(doc.lines, maxOf(doc.durationMs, request.durationMs))
        if (normalizedLines.isEmpty()) return null

        return doc.copy(
            lines = normalizedLines,
            title = doc.title.ifBlank { request.title },
            artist = doc.artist.ifBlank { request.artist },
            album = doc.album.ifBlank { request.album },
            durationMs = if (doc.durationMs > 0L) doc.durationMs else request.durationMs,
            lyricId = request.lyricId ?: doc.lyricId,
        )
    }

    @Throws(DecodeException::class)
    private fun resolveContent(request: LyricRequest): String? = when (request.format) {
        LyricFormat.QRC -> when {
            request.bytes != null && request.bytes.isNotEmpty() -> QrcCipher.decrypt(request.bytes)
            else -> request.text
        }

        LyricFormat.KRC -> when {
            request.bytes != null && request.bytes.isNotEmpty() -> KrcCipher.decrypt(request.bytes)
            else -> request.text
        }

        else -> request.text
            ?: request.bytes?.takeIf { it.isNotEmpty() }?.toString(StandardCharsets.UTF_8)
    }

    private fun parseQrcOrFallback(content: String): LyricDoc? {
        runCatching { QrcParser.parse(content) }.getOrNull()?.takeIf { !it.isEmpty }?.let { return it }
        val (fallbackMain, fallbackTrans) = QrcParser.fallbackMainContent(content) ?: return null
        var doc = parseGeneral(fallbackMain) ?: return null
        if (!fallbackTrans.isNullOrBlank()) {
            val entries = TranslationMerger.parseSidecarText(fallbackTrans)
            if (entries.isNotEmpty()) {
                doc = TranslationMerger.attach(doc, entries, SidecarChannel.TRANSLATION)
            }
        }
        return doc
    }

    private fun parseGeneral(content: String): LyricDoc? {
        val canonical = LrcTimestamps.canonicalize(content)
        val parsedOffset = LrcOffset.parse(canonical)
        val raw = runCatching { autoParser.parse(parsedOffset.text) }.getOrNull()
        val mapped = raw?.let(::mapSyncedLyrics)?.takeIf { !it.isEmpty }
            ?: parseSimpleLrcFallback(parsedOffset.text)
            ?: return null
        return if (parsedOffset.offsetMs != 0L) LrcOffset.apply(mapped, parsedOffset.offsetMs) else mapped
    }

    private val SIMPLE_LRC_TAG = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")

    /**
     * Handles single-line 0ms LRC or simple LRC lines that strict parsers may skip.
     */
    private fun parseSimpleLrcFallback(text: String): LyricDoc? {
        val lines = ArrayList<LyricLine>()
        for (raw in text.lineSequence()) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) continue
            val matches = SIMPLE_LRC_TAG.findAll(trimmed).toList()
            if (matches.isEmpty()) continue
            val bodyStart = matches.last().range.last + 1
            val body = LyricText.cleanInvisibleChars(LyricText.decodeEntities(trimmed.substring(bodyStart))).trim()
            if (body.isEmpty()) continue
            for (m in matches) {
                val startMs = LrcTimestamps.timestampOf(m.groupValues[1], m.groupValues[2], m.groupValues[3])
                lines += LyricLine(startMs = startMs, endMs = startMs, text = body)
            }
        }
        if (lines.isEmpty()) return null
        lines.sortBy { it.startMs }
        return LyricDoc(lines = lines)
    }

    private fun mapSyncedLyrics(lyrics: SyncedLyrics): LyricDoc {
        val lines = ArrayList<LyricLine>(lyrics.lines.size)
        for (line in lyrics.lines) {
            mapLine(line)?.let { lines += it }
        }
        return LyricDoc(
            lines = lines,
            title = lyrics.title.trim(),
            artist = lyrics.artists.orEmpty().joinToString("/") { it.name }.trim(),
        )
    }

    private fun mapLine(line: ISyncedLine): LyricLine? = when (line) {
        is SyncedLine -> {
            val text = LyricText.cleanInvisibleChars(LyricText.decodeEntities(line.content)).trim()
            if (text.isEmpty()) null
            else LyricLine(
                startMs = line.start.toLong().coerceAtLeast(0L),
                endMs = line.end.toLong().coerceAtLeast(0L),
                text = text,
                translation = line.translation?.let { LyricText.cleanInvisibleChars(it).trim().ifEmpty { null } },
                phonetic = line.phonetic?.let { LyricText.cleanInvisibleChars(it).trim().ifEmpty { null } },
            )
        }

        is KaraokeLine.MainKaraokeLine -> mapKaraoke(line.start.toLong(), line.end.toLong(), line.syllables, line.translation, line.phonetic)
        is KaraokeLine.AccompanimentKaraokeLine -> mapKaraoke(line.start.toLong(), line.end.toLong(), line.syllables, line.translation, null)
        else -> null
    }

    private fun mapKaraoke(
        startMs: Long,
        endMs: Long,
        syllables: List<KaraokeSyllable>,
        translation: String?,
        phonetic: String?,
    ): LyricLine? {
        val words = syllables.mapNotNull { s ->
            val t = LyricText.cleanInvisibleChars(LyricText.decodeEntities(s.content))
            if (t.isEmpty()) null else LyricWord(t, s.start.toLong().coerceAtLeast(0L), s.end.toLong().coerceAtLeast(0L))
        }
        val text = words.joinToString("") { it.text }.trim()
        if (text.isEmpty()) return null
        return LyricLine(
            startMs = startMs.coerceAtLeast(0L),
            endMs = endMs.coerceAtLeast(0L),
            text = text,
            translation = translation?.let { LyricText.cleanInvisibleChars(it).trim().ifEmpty { null } },
            phonetic = phonetic?.let { LyricText.cleanInvisibleChars(it).trim().ifEmpty { null } },
            words = words,
        )
    }

    /**
     * Collapses duplicate-timestamp companion lines (translation stacked on same timestamp),
     * sorts monotonically, and guarantees positive line durations without overlaps.
     */
    internal fun normalizeLines(rawLines: List<LyricLine>, durationMs: Long): List<LyricLine> {
        val nonBlank = rawLines.mapNotNull { line ->
            val cleaned = LyricText.cleanInvisibleChars(line.text).trim()
            if (cleaned.isEmpty()) null
            else line.copy(
                startMs = line.startMs.coerceAtLeast(0L),
                endMs = line.endMs.coerceAtLeast(0L),
                text = cleaned,
                translation = line.translation?.let { LyricText.cleanInvisibleChars(it).trim().ifEmpty { null } },
                phonetic = line.phonetic?.let { LyricText.cleanInvisibleChars(it).trim().ifEmpty { null } },
            )
        }
        if (nonBlank.isEmpty()) return emptyList()

        val sorted = nonBlank.sortedBy { it.startMs }
        val collapsed = ArrayList<LyricLine>(sorted.size)
        for (line in sorted) {
            val prev = collapsed.lastOrNull()
            if (prev != null && prev.startMs == line.startMs) {
                if (prev.translation.isNullOrBlank() && line.text != prev.text) {
                    collapsed[collapsed.lastIndex] = prev.copy(translation = line.text)
                }
            } else {
                collapsed += line
            }
        }

        val result = ArrayList<LyricLine>(collapsed.size)
        for (i in collapsed.indices) {
            val cur = collapsed[i]
            val nextStart = collapsed.getOrNull(i + 1)?.startMs
            var end = cur.endMs
            if (end <= cur.startMs) {
                end = when {
                    nextStart != null && nextStart > cur.startMs -> nextStart
                    durationMs > cur.startMs -> durationMs
                    else -> cur.startMs + DEFAULT_LAST_LINE_DURATION_MS
                }
            } else if (nextStart != null && end > nextStart && nextStart > cur.startMs) {
                end = nextStart
            }
            if (end <= cur.startMs) end = cur.startMs + 1_000L

            val words = if (cur.words.isEmpty()) {
                emptyList()
            } else {
                cur.words.map { w ->
                    val ws = w.startMs.coerceIn(cur.startMs, end)
                    val we = w.endMs.coerceIn(ws, end)
                    w.copy(startMs = ws, endMs = we)
                }
            }
            result += cur.copy(endMs = end, words = words)
        }
        return result
    }
}
