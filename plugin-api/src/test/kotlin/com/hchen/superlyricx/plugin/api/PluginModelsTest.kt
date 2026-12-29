/*
 * This file is part of SuperLyricX.
 *
 * Copyright (C) 2026 HChenX
 *
 * SuperLyricX Plugin API is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 2.1 of the License, or
 * (at your option) any later version.
 *
 * SuperLyricX Plugin API is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with SuperLyricX. If not, see <https://www.gnu.org/licenses/>.
 *
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */

package com.hchen.superlyricx.plugin.api

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PluginModelsTest {

    @Test
    fun lyricDocJsonRoundTripPreservesWordsTranslationsAndPhonetics() {
        val original = PluginLyricDoc(
            lines = listOf(
                PluginLyricLine(
                    startMs = 1_000L,
                    endMs = 4_500L,
                    text = "Hello world",
                    translation = "你好世界",
                    phonetic = "he-lo",
                    words = listOf(
                        PluginLyricWord("Hello ", 1_000L, 2_500L),
                        PluginLyricWord("world", 2_500L, 4_500L),
                    ),
                )
            ),
            title = "Demo",
            artist = "Tester",
            album = "Album",
            durationMs = 180_000L,
            lyricId = "apple:12345",
        )

        val decoded = PluginLyricDoc.fromJsonString(original.toJsonString())
        assertEquals(original, decoded)
    }

    @Test
    fun resolveResultVariantsRoundTripCleanly() {
        val handled = ResolveResult.Handled(
            doc = PluginLyricDoc(
                lines = listOf(PluginLyricLine(0L, 3_000L, "Line 1")),
                title = "Track",
            ),
            options = SubmitOptions(offsetMs = -250L, enableCoreOffsetCalibration = true, sourceLabel = "Apple TTML"),
        )
        assertEquals(handled, ResolveResult.fromJsonString(handled.toJsonString()))

        val proceed = ResolveResult.Proceed(TrackOverride(title = "Clean Title", artist = "Clean Artist"))
        assertEquals(proceed, ResolveResult.fromJsonString(proceed.toJsonString()))

        val hold = ResolveResult.Hold(timeoutMs = 4_000L, timeoutPolicy = TimeoutPolicy.STAY_SILENT)
        assertEquals(hold, ResolveResult.fromJsonString(hold.toJsonString()))

        val noLyrics = ResolveResult.ExplicitNoLyrics("Instrumental")
        assertEquals(noLyrics, ResolveResult.fromJsonString(noLyrics.toJsonString()))
    }

    @Test
    fun trackSnapshotAndCoreFetchResultRoundTrip() {
        val snap = TrackSnapshot(
            packageName = "com.apple.android.music",
            mediaId = "am-1",
            title = "Song",
            artist = "Artist",
            album = "Album",
            durationMs = 210_000L,
            positionMs = 15_000L,
            isPlaying = true,
            artHash = 998877L,
            notifTitle = "Song",
            notifText = "Artist",
            pollutionDetected = false,
            timestampMs = 123456L,
        )
        assertEquals(snap, TrackSnapshot.fromJsonString(snap.toJsonString()))

        val fetchSuccess = CoreFetchResult.Success(
            doc = PluginLyricDoc(listOf(PluginLyricLine(0L, 2_000L, "Hi"))),
            providerName = "QQMusic",
        )
        val decoded = CoreFetchResult.fromJsonString(fetchSuccess.toJsonString())
        assertTrue(decoded is CoreFetchResult.Success)
        assertNotNull((decoded as CoreFetchResult.Success).doc.lines.firstOrNull())
        assertEquals("QQMusic", decoded.providerName)
    }
}
