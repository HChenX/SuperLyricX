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

package com.hchen.superlyricx.kernel.parse

import com.google.gson.JsonParser
import com.hchen.superlyricx.kernel.merge.SidecarChannel
import com.hchen.superlyricx.kernel.merge.TimeText
import com.hchen.superlyricx.kernel.merge.TranslationMerger
import com.hchen.superlyricx.kernel.model.LyricDoc
import com.hchen.superlyricx.kernel.model.LyricLine
import com.hchen.superlyricx.kernel.model.LyricWord
import com.hchen.superlyricx.kernel.text.LrcTimestamps
import com.hchen.superlyricx.kernel.text.LyricText
import java.nio.charset.StandardCharsets
import java.util.Base64

internal object KrcLanguage {
    data class Sidecars(
        val main: String,
        val translation: List<TimeText>,
        val phonetic: List<TimeText>,
    )

    private const val LANGUAGE_PREFIX = "[language:"
    private const val MAX_TAG_CHARS = 1_000_000
    private const val MAX_LINES = 5_000
    private val KRC_LINE = Regex("""^\[(\d+),(\d+)]""")

    fun extract(text: String): Sidecars? {
        if (!text.contains(LANGUAGE_PREFIX)) return null

        val starts = ArrayList<Long>()
        val payloads = ArrayList<String>()
        val main = StringBuilder(text.length)
        for (line in text.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.startsWith(LANGUAGE_PREFIX) && trimmed.endsWith("]")) {
                payloads += trimmed.substring(LANGUAGE_PREFIX.length, trimmed.length - 1)
                continue
            }
            main.append(line).append('\n')
            KRC_LINE.find(trimmed)?.let { starts += it.groupValues[1].toLong() }
        }
        if (payloads.isEmpty() || starts.size > MAX_LINES) return null

        val translation = LinkedHashSet<TimeText>()
        val phonetic = LinkedHashSet<TimeText>()
        for (payload in payloads) {
            decode(payload, starts, translation, phonetic)
        }
        return Sidecars(
            main = main.toString().trimEnd('\n'),
            translation = translation.toList(),
            phonetic = phonetic.toList(),
        )
    }

    private fun decode(
        payload: String,
        starts: List<Long>,
        translation: MutableSet<TimeText>,
        phonetic: MutableSet<TimeText>,
    ) {
        if (payload.isEmpty() || payload.length > MAX_TAG_CHARS) return
        val json = runCatching {
            String(Base64.getDecoder().decode(payload), StandardCharsets.UTF_8)
        }.getOrNull() ?: return
        val root = runCatching { JsonParser.parseString(json).asJsonObject }.getOrNull() ?: return
        val content = runCatching { root.getAsJsonArray("content") }.getOrNull() ?: return

        for (element in content) {
            val item = runCatching { element.asJsonObject }.getOrNull() ?: continue
            val type = runCatching { item.get("type").asInt }.getOrNull() ?: continue
            val channel = when (type) {
                0 -> phonetic
                1 -> translation
                else -> continue
            }
            val lines = runCatching { item.getAsJsonArray("lyricContent") }.getOrNull() ?: continue
            if (lines.size() != starts.size) continue

            for (index in starts.indices) {
                val text = runCatching {
                    lines[index].asJsonArray.joinToString("") { part -> part.asString }
                }.getOrNull()?.trim() ?: continue
                if (text.isEmpty() || text == "//") continue
                channel += TimeText(starts[index], text)
            }
        }
    }
}

object QrcParser {
    private val LINE_PATTERN = Regex("""^\[(\d+),(\d+)](.*)$""")
    private val WORD_TAG_PATTERN = Regex("""\((\d+),(\d+)(?:,\d+)?\)""")
    private val TAG_PATTERN = Regex("""^\[([a-zA-Z]+):(.*)]$""")
    private val LRC_TIME_PATTERN = Regex("""^\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?](.*)$""")
    private val OFFSET_PATTERN = Regex("""\[offset:\s*(-?\d+)]""", RegexOption.IGNORE_CASE)
    private val LYRIC_CONTENT_ATTR = Regex(
        """LyricContent="(.*?)"(?=\s*/?$|\s+[\w:.-]+\s*=\s*["'])""",
        RegexOption.DOT_MATCHES_ALL,
    )
    private val LYRIC_TYPE_ATTR = Regex("""LyricType="(\d)"""")

    private const val DEFAULT_LINE_DURATION_MS = 1_000L
    private const val MAX_INPUT_CHARS = 2_000_000
    private const val MAX_XML_TAGS = 256
    private const val MAX_LINES = 5_000

    fun parse(text: String?): LyricDoc? {
        if (text.isNullOrBlank() || text.length > MAX_INPUT_CHARS) return null
        if (countXmlTags(text) > MAX_XML_TAGS) return null

        val blocks = extractXmlBlocks(text)
        val rawMain = if (blocks != null) blocks.main ?: return null else text
        val mainContent = normalizeEntityNewlines(rawMain)
        val translationContent = blocks?.translation?.let(::normalizeEntityNewlines)

        val doc = parseLines(mainContent) ?: return null
        if (translationContent.isNullOrBlank()) return doc

        val offset = OFFSET_PATTERN.find(mainContent)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        val entries = parsePlainTimeText(translationContent, offset)
        return if (entries.isEmpty()) doc else TranslationMerger.attach(doc, entries, SidecarChannel.TRANSLATION)
    }

    fun fallbackMainContent(text: String?): Pair<String, String?>? {
        if (text.isNullOrBlank() || text.length > MAX_INPUT_CHARS) return null
        val blocks = extractXmlBlocks(text)
        val main = blocks?.main ?: if (blocks == null) text else null
        if (main.isNullOrBlank()) return null
        return normalizeEntityNewlines(main) to blocks?.translation?.let(::normalizeEntityNewlines)
    }

    private fun normalizeEntityNewlines(text: String): String =
        text.replace("&#10;", "\n").replace("&#xA;", "\n")

    private class XmlBlocks(val main: String?, val translation: String?)

    private fun extractXmlBlocks(text: String): XmlBlocks? {
        if (!text.contains("<Lyric_")) return null
        val mainParts = StringBuilder()
        val translationParts = StringBuilder()
        var cursor = 0
        while (true) {
            val start = text.indexOf("<Lyric_", cursor)
            if (start < 0) break
            val end = text.indexOf('>', start)
            if (end < 0) break
            cursor = end + 1

            var nameEnd = start + 7
            while (nameEnd < end && text[nameEnd].isDigit()) nameEnd++
            val tagIndex = text.substring(start + 7, nameEnd)
            if (tagIndex.isEmpty()) continue
            val attributes = if (nameEnd < end) text.substring(nameEnd + 1, end) else ""

            val content = LYRIC_CONTENT_ATTR.find(attributes)?.groupValues?.get(1) ?: continue
            val lyricType = LYRIC_TYPE_ATTR.find(attributes)?.groupValues?.get(1)
            val isTranslation = when (lyricType) {
                "2", "3" -> true
                null -> tagIndex == "2"
                else -> false
            }
            if (isTranslation) translationParts.append(content).append('\n')
            else mainParts.append(content).append('\n')
        }
        if (mainParts.isEmpty() && translationParts.isEmpty()) return null
        return XmlBlocks(
            main = mainParts.toString().ifBlank { null },
            translation = translationParts.toString().ifBlank { null },
        )
    }

    private fun countXmlTags(text: String): Int {
        if (!text.contains("<Lyric_")) return 0
        var count = 0
        var index = text.indexOf("<Lyric_")
        while (index >= 0) {
            count++
            if (count > MAX_XML_TAGS) return count
            index = text.indexOf("<Lyric_", index + 7)
        }
        return count
    }

    private fun parseLines(content: String): LyricDoc? {
        val offset = OFFSET_PATTERN.find(content)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        val lines = ArrayList<LyricLine>()
        for (raw in content.lineSequence()) {
            if (lines.size >= MAX_LINES) break
            val line = raw.trim()
            if (line.isEmpty() || TAG_PATTERN.matches(line) || line.length > LyricText.MAX_LINE_CHARS) continue

            val match = LINE_PATTERN.find(line) ?: continue
            val lineStart = match.groupValues[1].toLongOrNull() ?: continue
            val lineDuration = match.groupValues[2].toLongOrNull() ?: 0L
            val body = match.groupValues[3]

            val startMs = (lineStart + offset).coerceAtLeast(0L)
            val durationMs = if (lineDuration > 0L) lineDuration else DEFAULT_LINE_DURATION_MS
            val parsed = parseBody(body, startMs, startMs + durationMs, offset, lineStart)
            if (parsed.text.isBlank()) continue
            lines += parsed
        }
        if (lines.isEmpty()) return null
        lines.sortBy { it.startMs }
        return LyricDoc(lines = lines)
    }

    private fun parseBody(
        body: String,
        startMs: Long,
        endMs: Long,
        offset: Long,
        rawLineStart: Long,
    ): LyricLine {
        val words = ArrayList<LyricWord>()
        val textBuilder = StringBuilder()
        var cursor = 0
        val tags = WORD_TAG_PATTERN.findAll(body).toList()

        val absoluteTime = tags.firstOrNull()
            ?.groupValues?.get(1)?.toLongOrNull()
            ?.let { it >= rawLineStart }
            ?: true

        for (tag in tags) {
            val wordText = LyricText.cleanInvisibleChars(
                LyricText.decodeEntities(body.substring(cursor, tag.range.first))
            )
            val rawStart = tag.groupValues[1].toLongOrNull()
            val rawDuration = tag.groupValues[2].toLongOrNull() ?: 0L
            cursor = tag.range.last + 1

            if (rawStart == null || wordText.isEmpty()) continue
            val wordStart = if (absoluteTime) rawStart + offset else startMs + rawStart
            val wordEnd = if (rawDuration > 0L) wordStart + rawDuration else wordStart + LyricText.fallbackWordDuration(wordText)
            words += LyricWord(wordText, wordStart, wordEnd)
            textBuilder.append(wordText)
        }

        if (cursor < body.length) {
            textBuilder.append(LyricText.cleanInvisibleChars(LyricText.decodeEntities(body.substring(cursor))))
        }

        if (words.isEmpty()) {
            val plain = LyricText.cleanInvisibleChars(
                LyricText.decodeEntities(WORD_TAG_PATTERN.replace(body, ""))
            ).trim()
            return LyricLine(startMs = startMs, endMs = endMs, text = plain)
        }

        return LyricLine(startMs = startMs, endMs = endMs, text = textBuilder.toString(), words = words)
    }

    private fun parsePlainTimeText(content: String, offsetMs: Long): List<TimeText> {
        val entries = ArrayList<TimeText>()
        for (raw in content.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || TAG_PATTERN.matches(line)) continue
            val qrc = LINE_PATTERN.find(line)
            val lrc = if (qrc == null) LRC_TIME_PATTERN.find(line) else null
            if (qrc == null && lrc == null) continue
            val startMs = if (qrc != null) {
                qrc.groupValues[1].toLongOrNull() ?: continue
            } else {
                LrcTimestamps.timestampOf(lrc!!.groupValues[1], lrc.groupValues[2], lrc.groupValues[3])
            }
            val body = if (qrc != null) qrc.groupValues[3] else lrc!!.groupValues[4]
            val text = LyricText.cleanInvisibleChars(
                LyricText.decodeEntities(WORD_TAG_PATTERN.replace(body, ""))
            ).trim()
            if (text.isEmpty()) continue
            entries += TimeText((startMs + offsetMs).coerceAtLeast(0L), text)
        }
        return entries
    }
}
