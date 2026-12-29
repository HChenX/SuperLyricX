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

import com.hchen.superlyricx.kernel.model.LyricDoc
import com.hchen.superlyricx.kernel.model.LyricLine
import com.hchen.superlyricx.kernel.model.LyricWord
import com.hchen.superlyricx.kernel.text.LyricText
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.StringReader
import javax.xml.XMLConstants
import javax.xml.parsers.SAXParserFactory

/**
 * Pure JVM TTML (Timed Text Markup Language) lyric parser supporting Apple Music
 * line-timed and word-by-word `<span begin="..." end="...">` lyrics, alongside
 * `ttm:role="x-translation"` and `ttm:role="x-roman"` annotations.
 */
object TtmlParser {

    fun looksLikeTtml(content: String): Boolean {
        val sample = content.trimStart().take(512)
        return sample.contains("<tt", ignoreCase = true) &&
            (sample.contains("ttml", ignoreCase = true) ||
                sample.contains("<body", ignoreCase = true) ||
                content.contains("<p ", ignoreCase = true))
    }

    fun parse(content: String): LyricDoc? {
        if (content.isBlank()) return null
        val handler = TtmlSaxHandler()
        val factory = SAXParserFactory.newInstance().apply {
            isNamespaceAware = true
            try { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) } catch (_: Throwable) {}
            try { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) } catch (_: Throwable) {}
            try { setFeature("http://xml.org/sax/features/external-general-entities", false) } catch (_: Throwable) {}
            try { setFeature("http://xml.org/sax/features/external-parameter-entities", false) } catch (_: Throwable) {}
        }
        try {
            factory.newSAXParser().parse(InputSource(StringReader(content)), handler)
        } catch (_: Throwable) {
            return null
        }
        if (handler.lines.isEmpty()) return null
        val sorted = handler.lines.sortedBy { it.startMs }
        return LyricDoc(
            lines = sorted,
            title = handler.title,
            durationMs = handler.durationMs,
        )
    }

    internal fun parseTimeMs(raw: String?): Long? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null

        // Metric suffixes: "1234ms", "12.34s", "1.5m", "0.5h"
        if (trimmed.endsWith("ms")) {
            return trimmed.dropLast(2).toDoubleOrNull()?.toLong()?.coerceAtLeast(0L)
        }
        if (trimmed.endsWith("s")) {
            return trimmed.dropLast(1).toDoubleOrNull()?.let { (it * 1_000.0).toLong().coerceAtLeast(0L) }
        }
        if (trimmed.endsWith("m")) {
            return trimmed.dropLast(1).toDoubleOrNull()?.let { (it * 60_000.0).toLong().coerceAtLeast(0L) }
        }
        if (trimmed.endsWith("h")) {
            return trimmed.dropLast(1).toDoubleOrNull()?.let { (it * 3_600_000.0).toLong().coerceAtLeast(0L) }
        }

        // Clock format: [hh:]mm:ss[.fff] or ss[.fff]
        val parts = trimmed.split(':')
        return when (parts.size) {
            1 -> parts[0].toDoubleOrNull()?.let { (it * 1_000.0).toLong().coerceAtLeast(0L) }
            2 -> {
                val m = parts[0].toLongOrNull() ?: return null
                val s = parts[1].toDoubleOrNull() ?: return null
                (m * 60_000L + (s * 1_000.0).toLong()).coerceAtLeast(0L)
            }
            3 -> {
                val h = parts[0].toLongOrNull() ?: return null
                val m = parts[1].toLongOrNull() ?: return null
                val s = parts[2].toDoubleOrNull() ?: return null
                (h * 3_600_000L + m * 60_000L + (s * 1_000.0).toLong()).coerceAtLeast(0L)
            }
            else -> null
        }
    }

    private class TtmlSaxHandler : DefaultHandler() {
        val lines = ArrayList<LyricLine>()
        var title: String = ""
        var durationMs: Long = 0L

        private var inTitle = false
        private val titleBuf = StringBuilder()

        private var inP = false
        private var pStartMs = -1L
        private var pEndMs = -1L
        private val pFullText = StringBuilder()
        private val pWords = ArrayList<LyricWord>()
        private val pTranslation = StringBuilder()
        private val pPhonetic = StringBuilder()

        private data class SpanState(
            val role: String,
            val startMs: Long?,
            val endMs: Long?,
            val text: StringBuilder = StringBuilder(),
        )

        private val spanStack = ArrayDeque<SpanState>()

        override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
            val tag = (localName?.takeIf { it.isNotEmpty() } ?: qName.orEmpty()).substringAfter(':').lowercase()
            if (attributes == null) return

            when (tag) {
                "body" -> {
                    val dur = parseTimeMs(attr(attributes, "dur"))
                    if (dur != null && dur > 0L) durationMs = dur
                }
                "title" -> {
                    inTitle = true
                    titleBuf.setLength(0)
                }
                "p" -> {
                    inP = true
                    pStartMs = parseTimeMs(attr(attributes, "begin")) ?: -1L
                    pEndMs = parseTimeMs(attr(attributes, "end"))
                        ?: parseTimeMs(attr(attributes, "dur"))?.let { d -> if (pStartMs >= 0L) pStartMs + d else -1L }
                        ?: -1L
                    pFullText.setLength(0)
                    pWords.clear()
                    pTranslation.setLength(0)
                    pPhonetic.setLength(0)
                    spanStack.clear()
                }
                "span" -> {
                    if (!inP) return
                    val role = attr(attributes, "role").orEmpty().lowercase()
                    val sStart = parseTimeMs(attr(attributes, "begin"))
                    val sEnd = parseTimeMs(attr(attributes, "end"))
                        ?: parseTimeMs(attr(attributes, "dur"))?.let { d -> sStart?.plus(d) }
                    spanStack.addLast(SpanState(role = role, startMs = sStart, endMs = sEnd))
                }
            }
        }

        override fun characters(ch: CharArray?, start: Int, length: Int) {
            if (ch == null || length <= 0) return
            val str = String(ch, start, length)
            if (inTitle) {
                titleBuf.append(str)
                return
            }
            if (!inP) return

            val currentSpan = spanStack.lastOrNull()
            if (currentSpan != null) {
                currentSpan.text.append(str)
            } else {
                // Preserve spaces between timed word spans inside `<p>`
                if (str.isNotEmpty() && pWords.isNotEmpty() && str.isBlank()) {
                    val last = pWords.last()
                    if (!last.text.endsWith(" ")) {
                        pWords[pWords.lastIndex] = last.copy(text = last.text + " ")
                    }
                    pFullText.append(' ')
                } else {
                    pFullText.append(str)
                }
            }
        }

        override fun endElement(uri: String?, localName: String?, qName: String?) {
            val tag = (localName?.takeIf { it.isNotEmpty() } ?: qName.orEmpty()).substringAfter(':').lowercase()
            when (tag) {
                "title" -> {
                    inTitle = false
                    val candidate = LyricText.cleanInvisibleChars(titleBuf.toString()).trim()
                    if (title.isEmpty() && candidate.isNotEmpty()) title = candidate
                }
                "span" -> {
                    if (!inP || spanStack.isEmpty()) return
                    val closed = spanStack.removeLast()
                    val clean = LyricText.cleanInvisibleChars(closed.text.toString())
                    when (closed.role) {
                        "x-translation" -> {
                            val trimmed = clean.trim()
                            if (trimmed.isNotEmpty()) {
                                if (pTranslation.isNotEmpty()) pTranslation.append(' ')
                                pTranslation.append(trimmed)
                            }
                        }
                        "x-roman" -> {
                            val trimmed = clean.trim()
                            if (trimmed.isNotEmpty()) {
                                if (pPhonetic.isNotEmpty()) pPhonetic.append(' ')
                                pPhonetic.append(trimmed)
                            }
                        }
                        "x-bg" -> {
                            // Ignore background vocal sub-spans when primary words exist; otherwise ignore cleanly.
                        }
                        else -> {
                            if (spanStack.any { it.role == "x-translation" || it.role == "x-roman" || it.role == "x-bg" }) {
                                val parent = spanStack.last()
                                parent.text.append(clean)
                            } else if (closed.startMs != null && clean.isNotEmpty()) {
                                val end = (closed.endMs ?: closed.startMs).coerceAtLeast(closed.startMs)
                                pWords.add(LyricWord(text = clean, startMs = closed.startMs, endMs = end))
                                pFullText.append(clean)
                            } else if (clean.isNotEmpty()) {
                                pFullText.append(clean)
                            }
                        }
                    }
                }
                "p" -> {
                    if (!inP) return
                    inP = false
                    val effectiveStart = when {
                        pStartMs >= 0L -> pStartMs
                        pWords.isNotEmpty() -> pWords.first().startMs
                        else -> -1L
                    }
                    if (effectiveStart < 0L) return

                    val lineText = if (pWords.isNotEmpty()) {
                        pWords.joinToString("") { it.text }.trim()
                    } else {
                        LyricText.cleanInvisibleChars(pFullText.toString()).trim()
                    }
                    if (lineText.isEmpty()) return

                    val trimmedWords = if (pWords.isNotEmpty()) {
                        val copy = pWords.toMutableList()
                        val last = copy.last()
                        copy[copy.lastIndex] = last.copy(text = last.text.trimEnd())
                        copy.filter { it.text.isNotEmpty() }
                    } else {
                        emptyList()
                    }

                    val effectiveEnd = when {
                        pEndMs > effectiveStart -> pEndMs
                        trimmedWords.isNotEmpty() -> trimmedWords.last().endMs.coerceAtLeast(effectiveStart)
                        else -> effectiveStart
                    }
                    lines.add(
                        LyricLine(
                            startMs = effectiveStart,
                            endMs = effectiveEnd,
                            text = lineText,
                            translation = pTranslation.toString().trim().takeIf { it.isNotEmpty() },
                            phonetic = pPhonetic.toString().trim().takeIf { it.isNotEmpty() },
                            words = trimmedWords,
                        )
                    )
                }
            }
        }

        private fun attr(attributes: Attributes, name: String): String? {
            for (i in 0 until attributes.length) {
                val local = attributes.getLocalName(i)
                val q = attributes.getQName(i)
                if (local.equals(name, ignoreCase = true) ||
                    q.equals(name, ignoreCase = true) ||
                    q.substringAfter(':').equals(name, ignoreCase = true)
                ) {
                    return attributes.getValue(i)
                }
            }
            return null
        }
    }
}
