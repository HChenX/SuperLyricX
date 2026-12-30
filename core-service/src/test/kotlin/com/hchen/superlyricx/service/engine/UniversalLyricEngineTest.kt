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

package com.hchen.superlyricx.service.engine

import com.hchen.superlyricx.audio.AudioPcmSource
import com.hchen.superlyricx.audio.ProgressiveCaptureController
import com.hchen.superlyricx.kernel.catalog.LyricCatalog
import com.hchen.superlyricx.kernel.identity.TrackIdentity
import com.hchen.superlyricx.kernel.metadata.MediaSnapshot
import com.hchen.superlyricx.kernel.model.LyricDoc
import com.hchen.superlyricx.kernel.model.LyricLine
import com.hchen.superlyricx.kernel.outcome.LyricOutcome
import com.hchen.superlyricx.network.cache.LyricCacheStore
import com.hchen.superlyricx.network.lyric.MultiSourceLyricFetcher
import com.hchen.superlyricx.network.lyric.OnlineLyricProvider
import com.hchen.superlyricx.network.recognition.AudioRecognitionProvider
import com.hchen.superlyricx.network.recognition.RecognitionEngineMode
import com.hchen.superlyricx.network.recognition.RecognitionOrchestrator
import com.hchen.superlyricx.network.recognition.RecognitionRequest
import com.hchen.superlyricx.network.recognition.RecognitionResult
import com.hchen.superlyricx.service.config.EngineLyricSource
import com.hchen.superlyricx.service.config.EngineResolutionState
import com.hchen.superlyricx.service.config.EngineSettings
import com.hchen.superlyricx.service.config.EngineStatusSnapshot
import com.hchen.superlyricx.service.config.OffsetCalibrationState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.sin

class UniversalLyricEngineTest {

    private class DirectExecutor : AbstractExecutorService() {
        override fun shutdown() = Unit
        override fun shutdownNow(): List<Runnable> = emptyList()
        override fun isShutdown(): Boolean = false
        override fun isTerminated(): Boolean = false
        override fun awaitTermination(timeout: Long, unit: TimeUnit): Boolean = true
        override fun execute(command: Runnable) = command.run()
    }

    private fun richAudio(seconds: Int): FloatArray {
        val sr = 16_000
        return FloatArray(sr * seconds) { i ->
            val t = i.toDouble() / sr
            (0.4 * sin(2.0 * PI * 440.0 * t) + 0.3 * sin(2.0 * PI * 1200.0 * t) + 0.2 * sin(2.0 * PI * 2800.0 * t)).toFloat()
        }
    }

    private class ArrayPcmSource(private val samples: FloatArray) : AudioPcmSource {
        override val sampleRate: Int = 16_000
        var pos = 0
        var closed = false
        override fun start(): Boolean = true
        override fun read(dst: FloatArray, offset: Int, length: Int): Int {
            if (pos >= samples.size) return 0
            val n = length.coerceAtMost(samples.size - pos)
            System.arraycopy(samples, pos, dst, offset, n)
            pos += n
            return n
        }

        override fun close() {
            closed = true
        }
    }

    @Test
    fun `native publisher priority blocks metadata and audio resolution`() {
        var fetchCalls = 0
        val fetcher = MultiSourceLyricFetcher(
            providers = listOf(object : OnlineLyricProvider {
                override val name = "Fake"
                override val catalog = LyricCatalog.NETEASE
                override fun fetch(identity: TrackIdentity, cache: LyricCacheStore?): LyricOutcome {
                    fetchCalls++
                    return LyricOutcome.TransientFailure(null)
                }
            })
        )
        var resolvedCount = 0
        val engine = UniversalLyricEngine(
            lyricFetcher = fetcher,
            recognitionOrchestrator = RecognitionOrchestrator(),
            audioSourceFactory = { null },
            settingsProvider = { EngineSettings(privilegedCaptureEnabled = false) },
            callback = object : UniversalLyricEngine.Callback {
                override fun isNativePublisher(packageName: String) = packageName == "com.native.player"
                override fun currentPlaybackPositionMs(packageName: String) = 0L
                override fun isPlaying(packageName: String) = true
                override fun uidForPackage(packageName: String) = 10001
                override fun onEngineLyricResolved(packageName: String, doc: LyricDoc, offsetMs: Long, source: EngineLyricSource) {
                    resolvedCount++
                }

                override fun onEngineOffsetCalibrated(packageName: String, offsetMs: Long) = Unit
                override fun onStatusUpdated(snapshot: EngineStatusSnapshot) = Unit
            },
            executor = DirectExecutor(),
        )

        engine.onMediaSnapshot(MediaSnapshot(packageName = "com.native.player", title = "Song", artist = "Artist", durationMs = 200_000L))
        assertEquals(0, fetchCalls)
        assertEquals(0, resolvedCount)
        assertEquals(EngineResolutionState.NATIVE_API, engine.currentStatus().resolutionState)
    }

    @Test
    fun `transient failure never fabricates pure music placeholder`() {
        val fetcher = MultiSourceLyricFetcher(
            providers = listOf(object : OnlineLyricProvider {
                override val name = "Fail"
                override val catalog = LyricCatalog.NETEASE
                override fun fetch(identity: TrackIdentity, cache: LyricCacheStore?) = LyricOutcome.TransientFailure(null)
            })
        )
        var resolved = false
        val engine = UniversalLyricEngine(
            lyricFetcher = fetcher,
            recognitionOrchestrator = RecognitionOrchestrator(),
            audioSourceFactory = { null },
            settingsProvider = { EngineSettings(privilegedCaptureEnabled = false, recognitionMode = RecognitionEngineMode.OFF) },
            callback = object : UniversalLyricEngine.Callback {
                override fun isNativePublisher(packageName: String) = false
                override fun currentPlaybackPositionMs(packageName: String) = 0L
                override fun isPlaying(packageName: String) = true
                override fun uidForPackage(packageName: String) = 10002
                override fun onEngineLyricResolved(packageName: String, doc: LyricDoc, offsetMs: Long, source: EngineLyricSource) {
                    resolved = true
                }

                override fun onEngineOffsetCalibrated(packageName: String, offsetMs: Long) = Unit
                override fun onStatusUpdated(snapshot: EngineStatusSnapshot) = Unit
            },
            executor = DirectExecutor(),
        )

        engine.onMediaSnapshot(MediaSnapshot(packageName = "com.generic.player", title = "Song", artist = "Artist", durationMs = 200_000L))
        assertFalse(resolved, "TransientFailure must never publish PureMusicDoc")
        assertEquals(EngineResolutionState.TRANSIENT_FAILURE, engine.currentStatus().resolutionState)
    }

    @Test
    fun `polluted bluetooth lyric triggers audio fingerprint recognition and exact offset calibration`() {
        val expectedDoc = LyricDoc(
            lines = listOf(LyricLine(0L, 5_000L, "Matched line")),
            title = "Real Song",
            artist = "Real Artist",
            durationMs = 210_000L,
            lyricId = "netease:186016",
        )
        val fetcher = MultiSourceLyricFetcher(
            providers = listOf(object : OnlineLyricProvider {
                override val name = "Netease"
                override val catalog = LyricCatalog.NETEASE
                override fun fetch(identity: TrackIdentity, cache: LyricCacheStore?): LyricOutcome {
                    return if (identity.title == "Real Song") LyricOutcome.Success(expectedDoc)
                    else LyricOutcome.TransientFailure(null)
                }
            })
        )
        val fakeRecognizer = object : AudioRecognitionProvider {
            override val name = "Shazam"
            override fun recognize(request: RecognitionRequest): RecognitionResult = RecognitionResult(
                title = "Real Song",
                artist = "Real Artist",
                durationMs = 210_000L,
                sourceTrackId = "186016",
                sourceCatalog = LyricCatalog.NETEASE,
                matchOffsetMs = 31_400L,
                providerName = "Shazam",
            )
        }
        val audioSource = ArrayPcmSource(richAudio(4))
        var resolvedOffset: Long? = null
        var resolvedSource: EngineLyricSource? = null

        val engine = UniversalLyricEngine(
            lyricFetcher = fetcher,
            recognitionOrchestrator = RecognitionOrchestrator(shazam = fakeRecognizer, neteaseAfp = fakeRecognizer),
            captureController = ProgressiveCaptureController(),
            audioSourceFactory = { audioSource },
            settingsProvider = {
                EngineSettings(
                    privilegedCaptureEnabled = true,
                    recognitionMode = RecognitionEngineMode.SHAZAM,
                    offsetCalibrationEnabled = true,
                )
            },
            callback = object : UniversalLyricEngine.Callback {
                override fun isNativePublisher(packageName: String) = false
                override fun currentPlaybackPositionMs(packageName: String) = 30_000L
                override fun isPlaying(packageName: String) = true
                override fun uidForPackage(packageName: String) = 10003
                override fun onEngineLyricResolved(packageName: String, doc: LyricDoc, offsetMs: Long, source: EngineLyricSource) {
                    resolvedOffset = offsetMs
                    resolvedSource = source
                }

                override fun onEngineOffsetCalibrated(packageName: String, offsetMs: Long) = Unit
                override fun onStatusUpdated(snapshot: EngineStatusSnapshot) = Unit
            },
            executor = DirectExecutor(),
            audioExecutor = DirectExecutor(),
        )

        val artHash = 0x12345678L
        engine.onMediaSnapshot(MediaSnapshot("pkg", title = "Line 0", artist = "A", durationMs = 210_000L, artHash = artHash, timestampMs = 1_000L))
        engine.onMediaSnapshot(MediaSnapshot("pkg", title = "Line 1", artist = "A", durationMs = 210_000L, artHash = artHash, timestampMs = 3_000L))
        engine.onMediaSnapshot(MediaSnapshot("pkg", title = "Line 2", artist = "A", durationMs = 210_000L, artHash = artHash, timestampMs = 6_000L))

        assertTrue(audioSource.closed, "AudioRecord source must be closed after recognition hit")
        assertEquals(EngineLyricSource.SHAZAM, resolvedSource)
        assertEquals(1_400L, resolvedOffset)
        assertEquals(EngineResolutionState.MATCHED, engine.currentStatus().resolutionState)
        assertTrue(engine.currentStatus().pollutionDetected)
    }

    @Test
    fun `track switch notifies clear before async resolution completes`() {
        val clearedPackages = ArrayList<String>()
        val fetcher = MultiSourceLyricFetcher(
            providers = listOf(object : OnlineLyricProvider {
                override val name = "Fail"
                override val catalog = LyricCatalog.QQ
                override fun fetch(identity: TrackIdentity, cache: LyricCacheStore?) =
                    LyricOutcome.TransientFailure(null)
            })
        )
        val engine = UniversalLyricEngine(
            lyricFetcher = fetcher,
            recognitionOrchestrator = RecognitionOrchestrator(),
            audioSourceFactory = { null },
            settingsProvider = { EngineSettings(privilegedCaptureEnabled = false, recognitionMode = RecognitionEngineMode.OFF) },
            callback = object : UniversalLyricEngine.Callback {
                override fun isNativePublisher(packageName: String) = false
                override fun currentPlaybackPositionMs(packageName: String) = 0L
                override fun isPlaying(packageName: String) = true
                override fun uidForPackage(packageName: String) = 10004
                override fun onEngineTrackChanged(packageName: String) {
                    clearedPackages += packageName
                }

                override fun onEngineLyricResolved(packageName: String, doc: LyricDoc, offsetMs: Long, source: EngineLyricSource) = Unit
                override fun onEngineOffsetCalibrated(packageName: String, offsetMs: Long) = Unit
                override fun onStatusUpdated(snapshot: EngineStatusSnapshot) = Unit
            },
            executor = DirectExecutor(),
        )

        engine.onMediaSnapshot(MediaSnapshot("com.player", title = "Track A", artist = "Artist", durationMs = 180_000L, timestampMs = 1_000L))
        engine.onMediaSnapshot(MediaSnapshot("com.player", title = "Track B", artist = "Artist", durationMs = 240_000L, timestampMs = 5_000L))
        assertEquals(listOf("com.player", "com.player"), clearedPackages)
    }

    @Test
    fun `transient pause during metadata fetch does not discard fetched lyrics`() {
        val queued = ArrayList<Runnable>()
        val deferredExecutor = object : AbstractExecutorService() {
            override fun shutdown() = Unit
            override fun shutdownNow(): List<Runnable> = emptyList()
            override fun isShutdown(): Boolean = false
            override fun isTerminated(): Boolean = false
            override fun awaitTermination(timeout: Long, unit: TimeUnit): Boolean = true
            override fun execute(command: Runnable) {
                queued += command
            }
        }
        val doc = LyricDoc(
            lines = listOf(LyricLine(0L, 5_000L, "先说谎的人")),
            title = "先说谎的人",
            artist = "h3R3刘清云&张鑫",
            durationMs = 168_000L,
        )
        val fetcher = MultiSourceLyricFetcher(
            providers = listOf(object : OnlineLyricProvider {
                override val name = "QQMusic"
                override val catalog = LyricCatalog.QQ
                override fun fetch(identity: TrackIdentity, cache: LyricCacheStore?) = LyricOutcome.Success(doc)
            })
        )
        var resolvedTitle: String? = null
        val engine = UniversalLyricEngine(
            lyricFetcher = fetcher,
            recognitionOrchestrator = RecognitionOrchestrator(),
            audioSourceFactory = { null },
            settingsProvider = { EngineSettings(privilegedCaptureEnabled = false, recognitionMode = RecognitionEngineMode.OFF) },
            callback = object : UniversalLyricEngine.Callback {
                override fun isNativePublisher(packageName: String) = false
                override fun currentPlaybackPositionMs(packageName: String) = 0L
                override fun isPlaying(packageName: String) = false
                override fun uidForPackage(packageName: String) = 10375
                override fun onEngineLyricResolved(packageName: String, doc: LyricDoc, offsetMs: Long, source: EngineLyricSource) {
                    resolvedTitle = doc.title
                }

                override fun onEngineOffsetCalibrated(packageName: String, offsetMs: Long) = Unit
                override fun onStatusUpdated(snapshot: EngineStatusSnapshot) = Unit
            },
            executor = deferredExecutor,
            audioExecutor = DirectExecutor(),
        )

        engine.onMediaSnapshot(
            MediaSnapshot("cn.wenyu.bodian", title = "先说谎的人", artist = "h3R3刘清云&张鑫", durationMs = 168_000L, timestampMs = 1_000L)
        )
        // Player emits transient STATE_PAUSED right after metadata update while loading the track
        engine.onPlaybackPausedOrStopped("cn.wenyu.bodian")
        // Now the in-flight metadata fetch completes
        queued.forEach { it.run() }

        assertEquals("先说谎的人", resolvedTitle)
        assertEquals(EngineResolutionState.MATCHED, engine.currentStatus().resolutionState)
    }

    @Test
    fun `pollution detected mid-fetch preserves clean first-frame metadata result`() {
        val queued = ArrayList<Runnable>()
        val deferredExecutor = object : AbstractExecutorService() {
            override fun shutdown() = Unit
            override fun shutdownNow(): List<Runnable> = emptyList()
            override fun isShutdown(): Boolean = false
            override fun isTerminated(): Boolean = false
            override fun awaitTermination(timeout: Long, unit: TimeUnit): Boolean = true
            override fun execute(command: Runnable) {
                queued += command
            }
        }
        val doc = LyricDoc(
            lines = listOf(LyricLine(12_958L, 16_000L, "走在风中 今天阳光")),
            title = "温柔 #MaydayBlue20th",
            artist = "五月天/孙燕姿",
            durationMs = 303_310L,
        )
        val fetcher = MultiSourceLyricFetcher(
            providers = listOf(object : OnlineLyricProvider {
                override val name = "QQMusic"
                override val catalog = LyricCatalog.QQ
                override fun fetch(identity: TrackIdentity, cache: LyricCacheStore?) = LyricOutcome.Success(doc)
            })
        )
        var audioOpened = false
        var resolvedTitle: String? = null
        var resolvedSource: EngineLyricSource? = null
        val engine = UniversalLyricEngine(
            lyricFetcher = fetcher,
            recognitionOrchestrator = RecognitionOrchestrator(),
            audioSourceFactory = {
                audioOpened = true
                null
            },
            settingsProvider = {
                EngineSettings(
                    privilegedCaptureEnabled = true,
                    recognitionMode = RecognitionEngineMode.DUAL,
                    offsetCalibrationEnabled = false,
                )
            },
            callback = object : UniversalLyricEngine.Callback {
                override fun isNativePublisher(packageName: String) = false
                override fun currentPlaybackPositionMs(packageName: String) = 762L
                override fun isPlaying(packageName: String) = true
                override fun uidForPackage(packageName: String) = 10380
                override fun onEngineLyricResolved(packageName: String, doc: LyricDoc, offsetMs: Long, source: EngineLyricSource) {
                    resolvedTitle = doc.title
                    resolvedSource = source
                }

                override fun onEngineOffsetCalibrated(packageName: String, offsetMs: Long) = Unit
                override fun onStatusUpdated(snapshot: EngineStatusSnapshot) = Unit
            },
            executor = deferredExecutor,
            audioExecutor = DirectExecutor(),
        )

        // Frame 0: clean track metadata starts RESOLVING_METADATA
        engine.onMediaSnapshot(
            MediaSnapshot("com.salt.music", title = "温柔 #MaydayBlue20th", artist = "五月天/孙燕姿", durationMs = 303_310L, timestampMs = 1_000L)
        )
        // Frame 1 & Frame 2: player writes Bluetooth lyrics into title before QQMusic responds
        engine.onMediaSnapshot(
            MediaSnapshot("com.salt.music", title = "温柔 #MaydayBlue20th - 五月天/孙燕姿", artist = "五月天/孙燕姿 - 温柔 #MaydayBlue20th", durationMs = 303_310L, timestampMs = 1_200L)
        )
        engine.onMediaSnapshot(
            MediaSnapshot("com.salt.music", title = "词：阿信", artist = "五月天/孙燕姿 - 温柔 #MaydayBlue20th", durationMs = 303_310L, timestampMs = 1_760L)
        )
        assertFalse(audioOpened, "Should not abort in-flight clean metadata fetch to start audio capture")

        // Now the in-flight QQMusic fetch completes
        queued.forEach { it.run() }

        assertEquals("温柔 #MaydayBlue20th", resolvedTitle)
        assertEquals(EngineLyricSource.METADATA_ONLINE, resolvedSource)
        assertEquals(EngineResolutionState.MATCHED, engine.currentStatus().resolutionState)
        assertTrue(engine.currentStatus().pollutionDetected)
    }

    @Test
    fun `audio recognition miss falls back to restored metadata search`() {
        val doc = LyricDoc(
            lines = listOf(LyricLine(0L, 5_000L, "走在风中 今天阳光")),
            title = "温柔 #MaydayBlue20th",
            artist = "五月天/孙燕姿",
            durationMs = 303_310L,
        )
        val fetcher = MultiSourceLyricFetcher(
            providers = listOf(object : OnlineLyricProvider {
                override val name = "QQMusic"
                override val catalog = LyricCatalog.QQ
                override fun fetch(identity: TrackIdentity, cache: LyricCacheStore?): LyricOutcome {
                    return if (identity.title == "温柔 #MaydayBlue20th") LyricOutcome.Success(doc)
                    else LyricOutcome.TransientFailure(null)
                }
            })
        )
        val missRecognizer = object : AudioRecognitionProvider {
            override val name = "Shazam"
            override fun recognize(request: RecognitionRequest): RecognitionResult? = null
        }
        var resolvedTitle: String? = null
        val engine = UniversalLyricEngine(
            lyricFetcher = fetcher,
            recognitionOrchestrator = RecognitionOrchestrator(shazam = missRecognizer, neteaseAfp = missRecognizer),
            captureController = ProgressiveCaptureController(),
            audioSourceFactory = { ArrayPcmSource(richAudio(4)) },
            settingsProvider = {
                EngineSettings(
                    privilegedCaptureEnabled = true,
                    recognitionMode = RecognitionEngineMode.SHAZAM,
                    offsetCalibrationEnabled = false,
                )
            },
            callback = object : UniversalLyricEngine.Callback {
                override fun isNativePublisher(packageName: String) = false
                override fun currentPlaybackPositionMs(packageName: String) = 20_000L
                override fun isPlaying(packageName: String) = true
                override fun uidForPackage(packageName: String) = 10380
                override fun onEngineLyricResolved(packageName: String, doc: LyricDoc, offsetMs: Long, source: EngineLyricSource) {
                    resolvedTitle = doc.title
                }

                override fun onEngineOffsetCalibrated(packageName: String, offsetMs: Long) = Unit
                override fun onStatusUpdated(snapshot: EngineStatusSnapshot) = Unit
            },
            executor = DirectExecutor(),
            audioExecutor = DirectExecutor(),
        )

        // Joined mid-song when title is already a lyric credit line (LOW confidence)
        engine.onMediaSnapshot(
            MediaSnapshot(
                packageName = "com.salt.music",
                title = "词：阿信",
                artist = "五月天/孙燕姿 - 温柔 #MaydayBlue20th",
                durationMs = 303_310L,
                notifTitle = "温柔 #MaydayBlue20th",
                notifText = "五月天/孙燕姿",
                timestampMs = 1_000L,
            )
        )
        // Next credit line triggers pollution & restores title from notifTitle/artist field, then audio recognition misses -> metadata fallback succeeds
        engine.onMediaSnapshot(
            MediaSnapshot(
                packageName = "com.salt.music",
                title = "曲：阿信",
                artist = "五月天/孙燕姿 - 温柔 #MaydayBlue20th",
                durationMs = 303_310L,
                notifTitle = "温柔 #MaydayBlue20th",
                notifText = "五月天/孙燕姿",
                timestampMs = 2_000L,
            )
        )
        engine.onMediaSnapshot(
            MediaSnapshot(
                packageName = "com.salt.music",
                title = "制作：五月天",
                artist = "五月天/孙燕姿 - 温柔 #MaydayBlue20th",
                durationMs = 303_310L,
                notifTitle = "温柔 #MaydayBlue20th",
                notifText = "五月天/孙燕姿",
                timestampMs = 3_000L,
            )
        )

        assertEquals("温柔 #MaydayBlue20th", resolvedTitle)
        assertEquals(EngineResolutionState.MATCHED, engine.currentStatus().resolutionState)
    }

    @Test
    fun `bluetooth lyric frames deterministically calibrate timeline offset`() {
        val doc = LyricDoc(
            lines = listOf(
                LyricLine(0L, 9_569L, "One Last Kiss - 宇多田光"),
                LyricLine(20_699L, 23_011L, "初めてのルーブルは"),
                LyricLine(23_011L, 25_100L, "なんてことはなかったわ"),
                LyricLine(25_100L, 26_942L, "私だけのモナリザ"),
            ),
            title = "One Last Kiss (最后一吻)",
            artist = "宇多田光",
            durationMs = 252_027L,
        )
        val fetcher = MultiSourceLyricFetcher(
            providers = listOf(object : OnlineLyricProvider {
                override val name = "QQMusic"
                override val catalog = LyricCatalog.QQ
                override fun fetch(identity: TrackIdentity, cache: LyricCacheStore?) = LyricOutcome.Success(doc)
            })
        )
        var calibratedOffset: Long? = null
        val engine = UniversalLyricEngine(
            lyricFetcher = fetcher,
            recognitionOrchestrator = RecognitionOrchestrator(),
            audioSourceFactory = { null },
            settingsProvider = {
                EngineSettings(
                    privilegedCaptureEnabled = false,
                    recognitionMode = RecognitionEngineMode.OFF,
                    offsetCalibrationEnabled = true,
                )
            },
            callback = object : UniversalLyricEngine.Callback {
                override fun isNativePublisher(packageName: String) = false
                override fun currentPlaybackPositionMs(packageName: String) = 0L
                override fun isPlaying(packageName: String) = true
                override fun uidForPackage(packageName: String) = 10380
                override fun onEngineLyricResolved(packageName: String, doc: LyricDoc, offsetMs: Long, source: EngineLyricSource) = Unit
                override fun onEngineOffsetCalibrated(packageName: String, offsetMs: Long) {
                    calibratedOffset = offsetMs
                }

                override fun onStatusUpdated(snapshot: EngineStatusSnapshot) = Unit
            },
            executor = DirectExecutor(),
            audioExecutor = DirectExecutor(),
        )

        // Clean frame 0 matches doc
        engine.onMediaSnapshot(
            MediaSnapshot("com.salt.music", title = "One Last Kiss (最后一吻)", artist = "宇多田光", durationMs = 252_027L, positionMs = 0L, timestampMs = 1_000L)
        )
        // Player sings 2.0s earlier than fetched lyric (playerPos=18699 when doc=20699 -> offset=+2000ms)
        engine.onMediaSnapshot(
            MediaSnapshot(
                "com.salt.music",
                title = "初めてのルーブルは\nha ji me te no ru u bu ru wa\n第一次参观卢浮宫",
                artist = "宇多田光 - One Last Kiss (最后一吻)",
                durationMs = 252_027L,
                positionMs = 18_699L,
                timestampMs = 20_000L,
            )
        )
        engine.onMediaSnapshot(
            MediaSnapshot(
                "com.salt.music",
                title = "なんてことはなかったわ\n却并不觉得震撼",
                artist = "宇多田光 - One Last Kiss (最后一吻)",
                durationMs = 252_027L,
                positionMs = 21_011L,
                timestampMs = 22_300L,
            )
        )

        assertEquals(2_000L, calibratedOffset)
        assertEquals(2_000L, engine.currentStatus().offsetMs)
    }

    @Test
    fun `recognition schedule keeps checkpoints tightly spaced instead of stalling on sparse vocal gaps`() {
        val engine = UniversalLyricEngine(
            lyricFetcher = MultiSourceLyricFetcher(emptyList()),
            recognitionOrchestrator = RecognitionOrchestrator(),
            audioSourceFactory = { null },
            settingsProvider = { EngineSettings() },
            callback = object : UniversalLyricEngine.Callback {
                override fun isNativePublisher(packageName: String) = false
                override fun currentPlaybackPositionMs(packageName: String) = 0L
                override fun isPlaying(packageName: String) = true
                override fun uidForPackage(packageName: String) = 10380
                override fun onEngineLyricResolved(packageName: String, doc: LyricDoc, offsetMs: Long, source: EngineLyricSource) = Unit
                override fun onEngineOffsetCalibrated(packageName: String, offsetMs: Long) = Unit
                override fun onStatusUpdated(snapshot: EngineStatusSnapshot) = Unit
            },
            executor = DirectExecutor(),
            audioExecutor = DirectExecutor(),
        )

        // Dense-vocal song: vocal checkpoints are far apart (10s, 55s, 85s).
        // With recognition enabled, checkpoints must NOT stall to 55s/85s.
        val denseSchedule = engine.buildCalibrationSchedule(
            currentPosMs = 0L,
            trackDurationMs = 240_000L,
            useRecognition = true,
            vocalCheckpoints = listOf(10_000L, 55_000L, 85_000L),
        )
        assertEquals(3, denseSchedule.size)
        assertEquals(listOf(5_000L, 14_000L, 23_000L), denseSchedule.map { it.targetStartMs })
        assertEquals(listOf(false, false, false), denseSchedule.map { it.allowEnvelopeFallback })

        // Nearby vocal windows (within 4s snap allowance) should still snap and enable envelope fallback.
        val snappyVocal = engine.buildCalibrationSchedule(
            currentPosMs = 0L,
            trackDurationMs = 240_000L,
            useRecognition = true,
            vocalCheckpoints = listOf(7_000L, 18_000L, 29_000L),
        )
        assertEquals(listOf(7_000L, 18_000L, 29_000L), snappyVocal.map { it.targetStartMs })
        assertEquals(listOf(true, true, true), snappyVocal.map { it.allowEnvelopeFallback })

        // Pure envelope mode (recognition OFF) continues to follow vocal checkpoints.
        val envelopeOnly = engine.buildCalibrationSchedule(
            currentPosMs = 0L,
            trackDurationMs = 240_000L,
            useRecognition = false,
            vocalCheckpoints = listOf(10_000L, 55_000L, 85_000L),
        )
        assertEquals(listOf(10_000L, 55_000L, 85_000L), envelopeOnly.map { it.targetStartMs })
        assertEquals(listOf(true, true, true), envelopeOnly.map { it.allowEnvelopeFallback })
    }

    @Test
    fun `offset calibration parks in PAUSED when playback pauses and resumes cleanly on play`() {
        val doc = LyricDoc(
            lines = listOf(
                LyricLine(5_000L, 9_000L, "第一句歌词"),
                LyricLine(12_000L, 16_000L, "第二句歌词"),
            ),
            title = "测试歌曲",
            artist = "测试歌手",
            durationMs = 210_000L,
            lyricId = "qq:test_mid_01",
        )
        val fetcher = MultiSourceLyricFetcher(
            providers = listOf(object : OnlineLyricProvider {
                override val name = "QQMusic"
                override val catalog = LyricCatalog.QQ
                override fun fetch(identity: TrackIdentity, cache: LyricCacheStore?) = LyricOutcome.Success(doc)
            })
        )
        var playing = false
        var livePosMs = 8_000L
        var audioOpenCount = 0
        val engine = UniversalLyricEngine(
            lyricFetcher = fetcher,
            recognitionOrchestrator = RecognitionOrchestrator(),
            audioSourceFactory = {
                audioOpenCount++
                null
            },
            settingsProvider = {
                EngineSettings(
                    privilegedCaptureEnabled = true,
                    recognitionMode = RecognitionEngineMode.DUAL,
                    offsetCalibrationEnabled = true,
                )
            },
            callback = object : UniversalLyricEngine.Callback {
                override fun isNativePublisher(packageName: String) = false
                override fun currentPlaybackPositionMs(packageName: String) = livePosMs
                override fun isPlaying(packageName: String) = playing
                override fun uidForPackage(packageName: String) = 10380
                override fun onEngineLyricResolved(packageName: String, doc: LyricDoc, offsetMs: Long, source: EngineLyricSource) = Unit
                override fun onEngineOffsetCalibrated(packageName: String, offsetMs: Long) = Unit
                override fun onStatusUpdated(snapshot: EngineStatusSnapshot) = Unit
            },
            executor = DirectExecutor(),
            audioExecutor = DirectExecutor(),
        )

        // Track resolves while playback is paused -> must park in PAUSED (not frozen in WAITING_CHECKPOINT).
        engine.onMediaSnapshot(
            MediaSnapshot("com.demo.player", title = "测试歌曲", artist = "测试歌手", durationMs = 210_000L, positionMs = 8_000L, timestampMs = 1_000L)
        )
        assertEquals(OffsetCalibrationState.PAUSED, engine.currentStatus().offsetCalibrationState)
        assertEquals(0, audioOpenCount, "Must not open AudioRecord while paused")

        // Playback resumes -> engine must automatically resume parked calibration and open audio capture.
        playing = true
        livePosMs = 10_000L
        engine.onPlaybackResumed("com.demo.player")
        assertEquals(1, audioOpenCount, "Resuming playback must automatically resume parked offset calibration")
        assertEquals(OffsetCalibrationState.UNAVAILABLE, engine.currentStatus().offsetCalibrationState)
    }
}
