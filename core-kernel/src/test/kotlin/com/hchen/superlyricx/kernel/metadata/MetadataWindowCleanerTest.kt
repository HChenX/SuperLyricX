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

package com.hchen.superlyricx.kernel.metadata

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MetadataWindowCleanerTest {

    @Test
    fun `dHash distinguishes different artwork and matches identical artwork`() {
        val gradientA = IntArray(ArtHash.REQUIRED_LUMA_SIZE) { i -> (i % ArtHash.GRID_WIDTH) * 28 }
        val gradientB = IntArray(ArtHash.REQUIRED_LUMA_SIZE) { i -> (ArtHash.GRID_WIDTH - (i % ArtHash.GRID_WIDTH)) * 28 }

        val hashA = ArtHash.computeDHash(gradientA)
        val hashB = ArtHash.computeDHash(gradientB)

        assertNotEquals(0L, hashA)
        assertNotEquals(0L, hashB)
        assertTrue(ArtHash.isSameArtwork(hashA, hashA))
        assertTrue(ArtHash.isDifferentArtwork(hashA, hashB))
    }

    @Test
    fun `detects bluetooth lyric pollution and restores first frame snapshot`() {
        val cleaner = MetadataWindowCleaner()
        val artHash = 0x123456789ABCDEF0L

        val frame0 = cleaner.onSnapshot(
            MediaSnapshot(
                packageName = "com.example.player",
                title = "晴天",
                artist = "周杰伦",
                album = "叶惠美",
                durationMs = 269_000L,
                artHash = artHash,
                notifTitle = "晴天",
                notifText = "周杰伦",
                timestampMs = 1_000L,
            )
        )
        assertTrue(frame0.trackChanged)
        assertFalse(frame0.pollutionDetected)
        assertEquals(MetadataConfidence.HIGH, frame0.confidence)
        assertEquals("晴天", frame0.title)

        // First lyric line overwrites title
        val frame1 = cleaner.onSnapshot(
            MediaSnapshot(
                packageName = "com.example.player",
                title = "故事的小黄花",
                artist = "周杰伦",
                album = "叶惠美",
                durationMs = 269_000L,
                artHash = artHash,
                notifTitle = "晴天",
                notifText = "周杰伦",
                timestampMs = 4_000L,
            )
        )
        assertFalse(frame1.trackChanged)
        assertFalse(frame1.pollutionDetected)

        // Second lyric line overwrites title within window -> POLLUTED
        val frame2 = cleaner.onSnapshot(
            MediaSnapshot(
                packageName = "com.example.player",
                title = "从出生那年就飘着",
                artist = "周杰伦",
                album = "叶惠美",
                durationMs = 269_000L,
                artHash = artHash,
                notifTitle = "晴天",
                notifText = "周杰伦",
                timestampMs = 8_000L,
            )
        )
        assertFalse(frame2.trackChanged)
        assertTrue(frame2.pollutionDetected)
        assertEquals(MetadataConfidence.POLLUTED, frame2.confidence)
        assertEquals("晴天", frame2.title)
        assertEquals("周杰伦", frame2.artist)
    }

    @Test
    fun `resets pollution state on track switch via duration or artHash`() {
        val cleaner = MetadataWindowCleaner()

        cleaner.onSnapshot(
            MediaSnapshot(
                packageName = "pkg",
                title = "Track A",
                artist = "Artist A",
                durationMs = 200_000L,
                artHash = 0x1111111111111111L,
                timestampMs = 1_000L,
            )
        )
        cleaner.onSnapshot(
            MediaSnapshot(
                packageName = "pkg",
                title = "Lyric Line 1",
                artist = "Artist A",
                durationMs = 200_000L,
                artHash = 0x1111111111111111L,
                timestampMs = 4_000L,
            )
        )
        val polluted = cleaner.onSnapshot(
            MediaSnapshot(
                packageName = "pkg",
                title = "Lyric Line 2",
                artist = "Artist A",
                durationMs = 200_000L,
                artHash = 0x1111111111111111L,
                timestampMs = 7_000L,
            )
        )
        assertTrue(polluted.pollutionDetected)

        // New track with different duration & artHash
        val nextTrack = cleaner.onSnapshot(
            MediaSnapshot(
                packageName = "pkg",
                title = "Track B - Artist B.flac",
                durationMs = 245_000L,
                artHash = 0x7777777777777777L,
                timestampMs = 12_000L,
            )
        )
        assertTrue(nextTrack.trackChanged)
        assertFalse(nextTrack.pollutionDetected)
        assertEquals(MetadataConfidence.HIGH, nextTrack.confidence)
        assertEquals("Track B", nextTrack.title)
        assertEquals("Artist B", nextTrack.artist)
    }

    @Test
    fun `falls back to notification title when first frame was already lyric line`() {
        val cleaner = MetadataWindowCleaner()
        val artHash = 0x0F0F0F0F0F0F0F0FL

        cleaner.onSnapshot(
            MediaSnapshot(
                packageName = "pkg",
                title = "♪ 第一句歌词",
                artist = "歌手",
                durationMs = 180_000L,
                artHash = artHash,
                notifTitle = "真实歌名",
                notifText = "歌手",
                timestampMs = 1_000L,
            )
        )
        cleaner.onSnapshot(
            MediaSnapshot(
                packageName = "pkg",
                title = "♪ 第二句歌词",
                artist = "歌手",
                durationMs = 180_000L,
                artHash = artHash,
                notifTitle = "真实歌名",
                notifText = "歌手",
                timestampMs = 4_000L,
            )
        )
        val frame2 = cleaner.onSnapshot(
            MediaSnapshot(
                packageName = "pkg",
                title = "♪ 第三句歌词",
                artist = "歌手",
                durationMs = 180_000L,
                artHash = artHash,
                notifTitle = "真实歌名",
                notifText = "歌手",
                timestampMs = 7_000L,
            )
        )
        assertTrue(frame2.pollutionDetected)
        assertEquals("真实歌名", frame2.title)
    }

    @Test
    fun `long english title with remix parenthetical stays high confidence`() {
        val cleaner = MetadataWindowCleaner()
        val result = cleaner.onSnapshot(
            MediaSnapshot(
                packageName = "com.salt.music",
                title = "We Don't Talk Anymore (Mr. Collipark Remix)",
                artist = "Charlie Puth/Selena Gomez/Mr. Collipark",
                durationMs = 254_400L,
                timestampMs = 1_000L,
            )
        )
        assertEquals(MetadataConfidence.HIGH, result.confidence)
        assertFalse(result.pollutionDetected)
    }

    @Test
    fun `mid-song bluetooth credit lines recover title and artist from artist field`() {
        val cleaner = MetadataWindowCleaner()
        val dur = 303_310L
        cleaner.onSnapshot(
            MediaSnapshot(
                packageName = "com.salt.music",
                title = "词：阿信",
                artist = "五月天/孙燕姿 - 温柔 #MaydayBlue20th",
                durationMs = dur,
                timestampMs = 1_000L,
            )
        )
        cleaner.onSnapshot(
            MediaSnapshot(
                packageName = "com.salt.music",
                title = "曲：阿信",
                artist = "五月天/孙燕姿 - 温柔 #MaydayBlue20th",
                durationMs = dur,
                timestampMs = 2_000L,
            )
        )
        val polluted = cleaner.onSnapshot(
            MediaSnapshot(
                packageName = "com.salt.music",
                title = "制作：五月天",
                artist = "五月天/孙燕姿 - 温柔 #MaydayBlue20th",
                durationMs = dur,
                timestampMs = 3_000L,
            )
        )
        assertTrue(polluted.pollutionDetected)
        assertEquals("温柔 #MaydayBlue20th", polluted.title)
        assertEquals("五月天/孙燕姿", polluted.artist)
    }
}
