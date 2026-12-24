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
}
