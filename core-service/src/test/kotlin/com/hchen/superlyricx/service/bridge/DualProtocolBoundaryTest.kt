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

@file:Suppress("DEPRECATION") // Unit test for 3.x SuperLyricData boundary contract

package com.hchen.superlyricx.service.bridge

import com.hchen.superlyricapi.SuperLyricData
import com.hchen.superlyricapi.SuperLyricLine
import com.hchen.superlyricapi.model.Line
import com.hchen.superlyricapi.model.Lyric
import com.hchen.superlyricx.service.core.AccessPolicy
import com.hchen.superlyricx.service.utils.LyricSanitizer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DualProtocolBoundaryTest {

    private val sampleLyric = Lyric(
        "track_1",
        "晴天",
        "周杰伦",
        "叶惠美",
        269_000L,
        listOf(
            Line("故事的小黄花", 10_000L, 14_000L, null, "Little yellow flower", null),
            Line("从出生那年就飘着", 14_500L, 18_500L, null, "Floating since birth", null),
        ),
    )

    @Test
    fun `before first line starts, both api lt 35 and api ge 35 get metadata only with index -1 and no lyrics`() {
        val preFull = LyricDocAdapter.projectLegacy(
            lyric = sampleLyric,
            index = -1,
            positionMs = 3_000L,
            fullSource = true,
            supportsFullLegacy = true,
        )
        assertNotNull(preFull)
        assertEquals(-1, preFull!!.currentLyricIndex)
        assertEquals("晴天", preFull.title)
        assertEquals("周杰伦", preFull.artist)
        assertFalse(preFull.hasLyric(), "Must not send lyric before first line starts")
        assertFalse(preFull.hasAllLyrics(), "Must not send allLyrics before first line starts")

        val preLineOnly = LyricDocAdapter.projectLegacy(
            lyric = sampleLyric,
            index = -1,
            positionMs = 3_000L,
            fullSource = true,
            supportsFullLegacy = false,
        )
        assertNotNull(preLineOnly)
        assertEquals(-1, preLineOnly!!.currentLyricIndex)
        assertFalse(preLineOnly.hasLyric(), "Must not send lyric before first line starts")
        assertFalse(preLineOnly.hasAllLyrics(), "Must not send allLyrics before first line starts")
    }

    @Test
    fun `splits 3x outbound payload strictly by api version 35`() {
        assertFalse(AccessPolicy.supportsFullLegacy(0))
        assertFalse(AccessPolicy.supportsFullLegacy(34))
        assertTrue(AccessPolicy.supportsFullLegacy(35))
        assertTrue(AccessPolicy.supportsFullLegacy(37))

        val legacyOld = LyricDocAdapter.projectLegacy(
            lyric = sampleLyric,
            index = 0,
            positionMs = 11_000L,
            fullSource = true,
            supportsFullLegacy = false,
        )
        assertNotNull(legacyOld)
        assertEquals(0, legacyOld!!.currentLyricIndex)
        assertTrue(legacyOld.hasLyric())
        assertEquals("故事的小黄花", legacyOld.lyric?.text)
        assertFalse(legacyOld.hasAllLyrics(), "API < 35 must only receive current line")

        val legacyNew = LyricDocAdapter.projectLegacy(
            lyric = sampleLyric,
            index = 1,
            positionMs = 15_000L,
            fullSource = true,
            supportsFullLegacy = true,
        )
        assertNotNull(legacyNew)
        assertEquals(1, legacyNew!!.currentLyricIndex)
        assertTrue(legacyNew.hasLyric())
        assertEquals("从出生那年就飘着", legacyNew.lyric?.text)
        assertTrue(legacyNew.hasAllLyrics(), "API >= 35 must receive full lyrics array")
        assertEquals(2, legacyNew.allLyrics?.size)
    }

    @Test
    fun `access policy resolves system, module, v4, legacy, and unmarked apps`() {
        assertEquals(AccessPolicy.Level.BOTH, AccessPolicy.resolve(true, false, false, 0))
        assertEquals(AccessPolicy.Level.BOTH, AccessPolicy.resolve(false, true, false, 0))
        assertEquals(AccessPolicy.Level.V4, AccessPolicy.resolve(false, false, true, 50))
        assertEquals(AccessPolicy.Level.V4, AccessPolicy.resolve(false, false, true, 40))
        assertEquals(AccessPolicy.Level.LEGACY, AccessPolicy.resolve(false, false, true, 36))
        assertEquals(AccessPolicy.Level.DENY, AccessPolicy.resolve(false, false, false, 40))
        assertEquals(AccessPolicy.Level.DENY, AccessPolicy.resolve(false, false, true, 20))
    }

    @Test
    fun `sanitizer preserves SuperLyricApi 5x duet line flag`() {
        val duetLine = Line("副声部对唱", 1_000L, 3_000L, null, "Duet translation", null, true)
        val sanitized = LyricSanitizer.sanitizeLine(duetLine)
        assertNotNull(sanitized)
        assertTrue(sanitized!!.isDuet)
    }

    @Test
    fun `converts inbound 3x SuperLyricData into 4x Lyric model`() {
        val incoming = SuperLyricData()
            .setTitle("Song")
            .setArtist("Artist")
            .setLyricId("id1")
            .setDuration(100_000L)
            .setLyric(SuperLyricLine("First line", null, null, null, 1_000L, 4_000L))
        val converted = LyricDocAdapter.fromLegacy(incoming)
        assertNotNull(converted)
        assertEquals("Song", converted!!.title)
        assertEquals(1, converted.lineCount)
        assertEquals("First line", converted.lines[0].text)
    }
}
