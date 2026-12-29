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

package com.hchen.superlyricx.network.match

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LyricScorerTest {

    @Test
    fun `exact title artist duration scores 100`() {
        val score = LyricScorer.scoreCandidate("晴天", "周杰伦", 269_000L, "晴天", "周杰伦", 269_200L)
        assertEquals(100.0, score, 0.01)
    }

    @Test
    fun `rejects version variant mismatches like Live, Remix, Cover, DJ`() {
        assertEquals(0.0, LyricScorer.scoreCandidate("晴天", "周杰伦", 269_000L, "晴天 (Live)", "周杰伦", 269_000L))
        assertEquals(0.0, LyricScorer.scoreCandidate("Blinding Lights", "The Weeknd", 200_000L, "Blinding Lights - Remix", "The Weeknd", 200_000L))
        assertEquals(0.0, LyricScorer.scoreCandidate("晴天", "周杰伦", 269_000L, "晴天 (DJ版)", "周杰伦", 269_000L))
        assertEquals(0.0, LyricScorer.scoreCandidate("Hello", "Adele", 295_000L, "Hello (Cover)", "Adele", 295_000L))
    }

    @Test
    fun `rejects title-only thin targets below acceptance threshold`() {
        val score = LyricScorer.scoreCandidate("Hello", "", 0L, "Hello", "Adele", 295_000L)
        assertTrue(score < LyricScorer.MIN_ACCEPT_SCORE, "Thin target score $score should stay below threshold")
    }

    @Test
    fun `accepts cross-script artist alias with exact title and duration`() {
        val score = LyricScorer.scoreCandidate("晴天", "Jay Chou", 269_000L, "晴天", "周杰伦", 269_500L)
        assertTrue(score > LyricScorer.MIN_ACCEPT_SCORE, "Expected cross-script alias acceptance, got $score")
        assertTrue(score <= 82.0)
    }

    @Test
    fun `penalizes large duration mismatch`() {
        val score = LyricScorer.scoreCandidate("Song", "Artist", 200_000L, "Song", "Artist", 260_000L)
        assertEquals(80.0, score, 0.1)
    }

    @Test
    fun `matches parenthetical artist alias and rejects bootleg variant`() {
        val official = LyricScorer.scoreCandidate(
            "One Last Kiss (最后一吻)",
            "宇多田光",
            252_027L,
            "One Last Kiss (最后一吻)",
            "宇多田光 (宇多田ヒカル)",
            252_000L,
        )
        assertEquals(100.0, official, 0.01)

        val bootleg = LyricScorer.scoreCandidate(
            "One Last Kiss (最后一吻)",
            "宇多田光",
            252_027L,
            "One Last Kiss (最后一吻) (POP MACHINE bootleg)",
            "Pop Machine",
            270_000L,
        )
        assertEquals(0.0, bootleg, 0.01)
    }

    @Test
    fun `recovers ugc embedded title-artist when artist field is uploader nickname`() {
        val ugcMatch = LyricScorer.scoreCandidate(
            "三生三世-张杰",
            "梦的存在",
            256_766L,
            "三生三世",
            "张杰",
            257_000L,
        )
        assertTrue(ugcMatch >= 90.0, "Expected embedded title-artist match, got $ugcMatch")

        val reversedMatch = LyricScorer.scoreCandidate(
            "张杰 - 三生三世",
            "梦的存在",
            256_766L,
            "三生三世",
            "张杰",
            257_000L,
        )
        assertTrue(reversedMatch >= 90.0, "Expected reversed artist-title match, got $reversedMatch")

        // Variant guard must still reject Live versions even after splitting
        val liveVariant = LyricScorer.scoreCandidate(
            "三生三世-张杰",
            "梦的存在",
            256_766L,
            "三生三世 (Live)",
            "张杰",
            231_000L,
        )
        assertEquals(0.0, liveVariant, 0.01)

        // Non-artist dash suffix must not falsely accept an unrelated artist
        val wrongArtist = LyricScorer.scoreCandidate(
            "三生三世-张杰",
            "梦的存在",
            256_766L,
            "三生三世",
            "任树",
            257_000L,
        )
        assertTrue(wrongArtist < LyricScorer.MIN_ACCEPT_SCORE, "Unrelated artist must stay rejected, got $wrongArtist")
    }
}
