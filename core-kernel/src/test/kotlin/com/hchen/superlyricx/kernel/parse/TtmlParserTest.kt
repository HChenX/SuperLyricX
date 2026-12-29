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

import com.hchen.superlyricx.kernel.pipeline.LyricFormat
import com.hchen.superlyricx.kernel.pipeline.LyricPipeline
import com.hchen.superlyricx.kernel.pipeline.LyricRequest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TtmlParserTest {

    @Test
    fun parsesWordTimedAppleMusicTtmlWithTranslationAndRomanization() {
        val ttml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata">
              <head>
                <metadata><ttm:title>Midnight Rain</ttm:title></metadata>
              </head>
              <body dur="03:10.500">
                <div>
                  <p begin="00:01.200" end="00:04.500">
                    <span begin="00:01.200" end="00:02.100">Hello</span> <span begin="00:02.200" end="00:04.500">world</span>
                    <span ttm:role="x-translation">你好世界</span>
                    <span ttm:role="x-roman">he-lo wor-ld</span>
                  </p>
                  <p begin="5.5s" end="8.0s">Second line</p>
                </div>
              </body>
            </tt>
        """.trimIndent()

        val doc = LyricPipeline.parse(LyricRequest(format = LyricFormat.AUTO, text = ttml))
        assertNotNull(doc)
        doc!!
        assertEquals("Midnight Rain", doc.title)
        assertEquals(190_500L, doc.durationMs)
        assertEquals(2, doc.lines.size)

        val first = doc.lines[0]
        assertEquals(1_200L, first.startMs)
        assertEquals(4_500L, first.endMs)
        assertEquals("Hello world", first.text)
        assertEquals("你好世界", first.translation)
        assertEquals("he-lo wor-ld", first.phonetic)
        assertEquals(2, first.words.size)
        assertEquals("Hello ", first.words[0].text)
        assertEquals("world", first.words[1].text)

        val second = doc.lines[1]
        assertEquals(5_500L, second.startMs)
        assertEquals(8_000L, second.endMs)
        assertEquals("Second line", second.text)
        assertTrue(second.words.isEmpty())
    }

    @Test
    fun returnsNullForMalformedXml() {
        val doc = TtmlParser.parse("<tt><body><p begin='00:01'>unclosed")
        assertNull(doc)
    }
}
