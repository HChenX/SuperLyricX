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

import com.hchen.superlyricx.kernel.catalog.CatalogId
import com.hchen.superlyricx.kernel.catalog.LyricCatalog
import com.hchen.superlyricx.kernel.identity.TrackIdentity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LyricPipelineAndIdentityTest {

    @Test
    fun `filters invalid placeholder IDs and ignores catalogId in equality`() {
        assertNull(TrackIdentity.usableId("0"))
        assertNull(TrackIdentity.usableId("-1"))
        assertNull(TrackIdentity.usableId("null"))
        assertNull(TrackIdentity.usableId("UNKNOWN"))
        assertNull(TrackIdentity.usableId("None"))
        assertNull(TrackIdentity.usableId("   "))
        assertEquals("12345", TrackIdentity.usableId(" 12345 "))

        val a = TrackIdentity(
            source = "pkg",
            stableId = null,
            title = "Song",
            artist = "Artist",
            durationMs = 200_000L,
            catalogId = CatalogId(LyricCatalog.NETEASE, "100"),
        )
        val b = TrackIdentity(
            source = "pkg",
            stableId = null,
            title = "Song",
            artist = "Artist",
            durationMs = 200_000L,
            catalogId = CatalogId(LyricCatalog.KUGOU, "0123456789ABCDEF0123456789ABCDEF"),
        )
        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
        assertTrue(a.matches(b))
    }

    @Test
    fun `single line 0ms LRC is valid while blank or unparseable returns null`() {
        val singleLine = LyricPipeline.parse(
            LyricRequest(
                format = LyricFormat.GENERAL,
                text = "[00:00.00]Single Line At Zero",
                title = "Demo",
                durationMs = 120_000L,
            )
        )
        assertNotNull(singleLine)
        assertEquals(1, singleLine!!.lines.size)
        assertEquals(0L, singleLine.lines[0].startMs)
        assertEquals("Single Line At Zero", singleLine.lines[0].text)

        assertNull(LyricPipeline.parse(LyricRequest(text = "plain text without timestamps")))
        assertNull(LyricPipeline.parse(LyricRequest(text = "   ")))
    }

    @Test
    fun `parses LRC with translation and phonetic sidecars`() {
        val main = """
            [00:01.00]Hello world
            [00:05.50]Second line
        """.trimIndent()
        val trans = """
            [00:01.00]你好世界
            [00:05.50]第二行
        """.trimIndent()
        val roma = """
            [00:01.00]he lo wor ld
        """.trimIndent()

        val doc = LyricPipeline.parse(
            LyricRequest(
                format = LyricFormat.GENERAL,
                text = main,
                translationText = trans,
                phoneticText = roma,
                durationMs = 10_000L,
            )
        )
        assertNotNull(doc)
        assertEquals(2, doc!!.lines.size)
        assertEquals("Hello world", doc.lines[0].text)
        assertEquals("你好世界", doc.lines[0].translation)
        assertEquals("he lo wor ld", doc.lines[0].phonetic)
        assertEquals(5_500L, doc.lines[0].endMs)
        assertEquals("第二行", doc.lines[1].translation)
    }

    @Test
    fun `parses QRC word-timed xml payload`() {
        val qrc = """
            <QrcInfos>
              <LyricInfo>
                <Lyric_1 LyricType="1" LyricContent="[1000,2000]你(1000,500)好(1500,500)&#10;[4000,2000]世(4000,1000)界(5000,1000)" />
              </LyricInfo>
            </QrcInfos>
        """.trimIndent()

        val doc = LyricPipeline.parse(LyricRequest(format = LyricFormat.QRC, text = qrc))
        assertNotNull(doc)
        assertEquals(2, doc!!.lines.size)
        assertEquals("你好", doc.lines[0].text)
        assertTrue(doc.lines[0].hasWords)
        assertEquals(2, doc.lines[0].words.size)
        assertFalse(doc.lines[1].text.isBlank())
    }
}
