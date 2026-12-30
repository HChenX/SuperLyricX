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

package com.hchen.superlyricx.network.recognition

import com.hchen.superlyricx.fingerprint.FingerprintBundle
import com.hchen.superlyricx.kernel.catalog.CatalogId
import com.hchen.superlyricx.kernel.catalog.LyricCatalog
import com.hchen.superlyricx.kernel.identity.TrackIdentity
import com.hchen.superlyricx.kernel.model.LyricDoc
import com.hchen.superlyricx.kernel.model.LyricLine
import com.hchen.superlyricx.kernel.model.LyricWord
import com.hchen.superlyricx.kernel.outcome.LyricOutcome
import com.hchen.superlyricx.network.cache.LyricCacheStore
import com.hchen.superlyricx.network.lyric.MultiSourceLyricFetcher
import com.hchen.superlyricx.network.lyric.OnlineLyricProvider
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class RecognitionAndFetcherTest {

    @Test
    fun `circuit breaker opens after threshold and recovers after cooldown`() {
        var now = 1_000L
        val breaker = ProviderCircuitBreaker(failureThreshold = 2, baseCooldownMs = 10_000L, clockMs = { now })

        assertTrue(breaker.allowRequest("Shazam"))
        breaker.recordFailure("Shazam")
        assertTrue(breaker.allowRequest("Shazam"))
        breaker.recordFailure("Shazam")
        assertFalse(breaker.allowRequest("Shazam"))

        now += 9_999L
        assertFalse(breaker.allowRequest("Shazam"))
        now += 1L
        assertTrue(breaker.allowRequest("Shazam"))

        breaker.recordSuccess("Shazam")
        breaker.recordFailure("Shazam")
        assertTrue(breaker.allowRequest("Shazam"))
    }

    @Test
    fun `parses Shazam, NetEase AFP, and AudD recognition responses with millisecond offsets`() {
        val shazam = ShazamRecognitionProvider().parseResponse(
            """
            {
              "matches": [{"offset": 42.35}],
              "track": {
                "key": "998877",
                "title": "Night Dancer",
                "subtitle": "imase",
                "sections": [{"metadata": [{"title": "Album", "text": "BONSAI"}]}]
              }
            }
            """.trimIndent()
        )
        assertNotNull(shazam)
        assertEquals("Night Dancer", shazam!!.title)
        assertEquals("imase", shazam.artist)
        assertEquals("BONSAI", shazam.album)
        assertEquals(42_350L, shazam.matchOffsetMs)

        val afp = NeteaseAfpRecognitionProvider().parseResponse(
            """
            {
              "data": {
                "result": [{
                  "startTime": 18500,
                  "song": {
                    "id": 186016,
                    "name": "晴天",
                    "duration": 269000,
                    "artists": [{"name": "周杰伦"}],
                    "album": {"name": "叶惠美"}
                  }
                }]
              }
            }
            """.trimIndent()
        )
        assertNotNull(afp)
        assertEquals("186016", afp!!.sourceTrackId)
        assertEquals(LyricCatalog.NETEASE, afp.sourceCatalog)
        assertEquals(18_500L, afp.matchOffsetMs)

        val audd = AudDRecognitionProvider(apiKeySupplier = { "key" }).parseResponse(
            """
            {
              "status": "success",
              "result": {
                "title": "Hello",
                "artist": "Adele",
                "album": "25",
                "timecode": "01:25"
              }
            }
            """.trimIndent()
        )
        assertNotNull(audd)
        assertEquals(85_000L, audd!!.matchOffsetMs)
    }

    @Test
    fun `multi-source fetcher prioritizes catalogId and never fakes NoLyrics on failure`() {
        val calls = ArrayList<String>()
        val failing = object : OnlineLyricProvider {
            override val name = "A"
            override val catalog = LyricCatalog.KUGOU
            override fun fetch(identity: TrackIdentity, cache: LyricCacheStore?): LyricOutcome {
                calls += name
                return LyricOutcome.TransientFailure(IllegalStateException("timeout"))
            }
        }
        val succeeding = object : OnlineLyricProvider {
            override val name = "B"
            override val catalog = LyricCatalog.NETEASE
            override fun fetch(identity: TrackIdentity, cache: LyricCacheStore?): LyricOutcome {
                calls += name
                return LyricOutcome.Success(LyricDoc(listOf(LyricLine(0L, 5000L, "ok"))))
            }
        }

        val fetcher = MultiSourceLyricFetcher(providers = listOf(failing, succeeding))
        val id = TrackIdentity("pkg", null, "晴天", "周杰伦", 269_000L, CatalogId(LyricCatalog.NETEASE, "186016"))
        val out = fetcher.fetch(id)
        assertTrue(out is LyricOutcome.Success)
        // NetEase provider tried first due to catalogId match
        assertEquals(listOf("B"), calls)

        // All failing returns TransientFailure, never NoLyrics
        val failOnly = MultiSourceLyricFetcher(providers = listOf(failing)).fetch(id)
        assertTrue(failOnly is LyricOutcome.TransientFailure)
    }

    @Test
    fun `recognition orchestrator respects OFF mode and falls back smoothly`() {
        val req = RecognitionRequest(
            pcmMono16k = FloatArray(16_000),
            bundle = FingerprintBundle(null, null, 1_000L, 0.1f),
            capturedPlaybackPositionMs = 5_000L,
            captureStartWallMs = 1_000L,
        )
        val orchestrator = RecognitionOrchestrator(
            shazam = object : AudioRecognitionProvider {
                override val name = "Shazam"
                override fun recognize(request: RecognitionRequest): RecognitionResult? =
                    error("should not run when OFF")
            },
            neteaseAfp = object : AudioRecognitionProvider {
                override val name = "NeteaseAFP"
                override fun recognize(request: RecognitionRequest): RecognitionResult? =
                    error("should not run when OFF")
            },
        )
        assertNull(orchestrator.recognize(RecognitionEngineMode.OFF, req))
    }

    @Test
    fun `default provider order prioritizes word-timed QQ and KuGou ahead of NetEase`() {
        val names = MultiSourceLyricFetcher.defaultProviders().map { it.name }
        assertEquals(listOf("QQMusic", "KuGou", "Netease", "LRCLIB"), names)
    }

    @Test
    fun `fetcher prefers word-timed lyrics over line-only when a word-capable provider follows`() {
        val lineOnly = object : OnlineLyricProvider {
            override val name = "LineOnly"
            override val catalog = LyricCatalog.QQ
            override val supportsWordTimed = true
            override fun fetch(identity: TrackIdentity, cache: LyricCacheStore?) =
                LyricOutcome.Success(LyricDoc(listOf(LyricLine(0L, 4_000L, "plain line"))))
        }
        val wordTimed = object : OnlineLyricProvider {
            override val name = "WordTimed"
            override val catalog = LyricCatalog.KUGOU
            override val supportsWordTimed = true
            override fun fetch(identity: TrackIdentity, cache: LyricCacheStore?) =
                LyricOutcome.Success(
                    LyricDoc(
                        listOf(
                            LyricLine(
                                startMs = 0L,
                                endMs = 4_000L,
                                text = "word line",
                                words = listOf(LyricWord("word", 0L, 2_000L), LyricWord("line", 2_000L, 4_000L)),
                            )
                        )
                    )
                )
        }
        val out = MultiSourceLyricFetcher(listOf(lineOnly, wordTimed))
            .fetch(TrackIdentity("pkg", null, "Song", "Artist", 200_000L))
        assertTrue(out is LyricOutcome.Success)
        assertTrue((out as LyricOutcome.Success).doc.lines.first().words.isNotEmpty())
    }

    @Test
    fun `fetcher serves hot memory LRU and cold disk TrackIndex with zero network calls`(@TempDir tempDir: File) {
        val store = LyricCacheStore(tempDir)
        var networkCalls = 0
        var diskCacheCalls = 0

        val provider = object : OnlineLyricProvider {
            override val name = "MockQQ"
            override val catalog = LyricCatalog.QQ
            override val supportsWordTimed = true

            override fun extractCacheKey(doc: LyricDoc, identity: TrackIdentity): String? =
                doc.lyricId?.removePrefix("qq:")

            override fun fetchFromCache(providerKey: String, identity: TrackIdentity, cache: LyricCacheStore): LyricDoc? {
                diskCacheCalls++
                val text = cache.getText(LyricCacheStore.NS_QQ, providerKey) ?: return null
                return LyricDoc(
                    lines = listOf(LyricLine(0L, 4_000L, text, words = listOf(LyricWord(text, 0L, 4_000L)))),
                    title = identity.title,
                    artist = identity.artist,
                    durationMs = identity.durationMs,
                    lyricId = "qq:$providerKey",
                )
            }

            override fun fetch(identity: TrackIdentity, cache: LyricCacheStore?): LyricOutcome {
                networkCalls++
                val mid = "0039MnYb0qxYhV"
                cache?.putAsync(LyricCacheStore.NS_QQ, mid, "故事的小黄花")
                val doc = LyricDoc(
                    lines = listOf(LyricLine(0L, 4_000L, "故事的小黄花", words = listOf(LyricWord("故事的小黄花", 0L, 4_000L)))),
                    title = identity.title,
                    artist = identity.artist,
                    durationMs = identity.durationMs,
                    lyricId = "qq:$mid",
                )
                return LyricOutcome.Success(doc)
            }
        }

        val fetcher = MultiSourceLyricFetcher(providers = listOf(provider), cache = store)
        val track = TrackIdentity("com.player", null, "晴天", "周杰伦", 269_000L)

        // 1st call: cold miss -> 1 network call, populates memory LRU + disk TrackIndex
        val first = fetcher.fetch(track)
        assertTrue(first is LyricOutcome.Success)
        assertEquals(1, networkCalls)
        assertEquals(0, diskCacheCalls)

        // 2nd call: hot memory LRU hit -> 0 network, 0 disk
        val second = fetcher.fetch(track)
        assertTrue(second is LyricOutcome.Success)
        assertEquals(1, networkCalls)
        assertEquals(0, diskCacheCalls)

        // Simulate process restart / memory clear (flush async disk writes first)
        store.flushPendingWrites()
        fetcher.clearMemoryCache()

        // 3rd call (slightly different duration within same 2s bucket): cold disk TrackIndex hit -> 0 network!
        val third = fetcher.fetch(TrackIdentity("com.other", null, "  晴天 ", "周杰伦", 269_400L))
        assertTrue(third is LyricOutcome.Success)
        assertEquals("故事的小黄花", (third as LyricOutcome.Success).doc.lines.first().text)
        assertEquals(1, networkCalls, "TrackIndex hit must not trigger any network search")
        assertEquals(1, diskCacheCalls)

        // Self-healing: delete underlying lyric file & clear memory -> stale TrackIndex dropped, falls back to network
        store.delete(LyricCacheStore.NS_QQ, "0039MnYb0qxYhV")
        fetcher.clearMemoryCache()
        val fourth = fetcher.fetch(track)
        assertTrue(fourth is LyricOutcome.Success)
        assertEquals(2, networkCalls, "Missing underlying cache must self-heal via online fallback")
        store.flushPendingWrites()
    }
}
