package com.hchen.superlyricx.service.engine

import com.hchen.superlyricx.audio.AudioPcmSource
import com.hchen.superlyricx.audio.ProgressiveCaptureController
import com.hchen.superlyricx.fingerprint.AudioFingerprintEngine
import com.hchen.superlyricx.kernel.clock.OffsetSmoother
import com.hchen.superlyricx.kernel.identity.TrackIdentity
import com.hchen.superlyricx.kernel.metadata.CleanedMetadata
import com.hchen.superlyricx.kernel.metadata.MediaSnapshot
import com.hchen.superlyricx.kernel.metadata.MetadataConfidence
import com.hchen.superlyricx.kernel.metadata.MetadataWindowCleaner
import com.hchen.superlyricx.kernel.model.LyricDoc
import com.hchen.superlyricx.kernel.model.PureMusicDoc
import com.hchen.superlyricx.kernel.outcome.LyricOutcome
import com.hchen.superlyricx.kernel.sync.BluetoothLyricOffsetAligner
import com.hchen.superlyricx.kernel.sync.EnvelopeOffsetEstimator
import com.hchen.superlyricx.network.lyric.MultiSourceLyricFetcher
import com.hchen.superlyricx.network.match.LyricScorer
import com.hchen.superlyricx.network.recognition.RecognitionEngineMode
import com.hchen.superlyricx.network.recognition.RecognitionOrchestrator
import com.hchen.superlyricx.network.recognition.RecognitionRequest
import com.hchen.superlyricx.network.recognition.RecognitionResult
import com.hchen.superlyricx.plugin.api.CoreFetchQuery
import com.hchen.superlyricx.plugin.api.CoreFetchResult
import com.hchen.superlyricx.plugin.api.PluginLyricDoc
import com.hchen.superlyricx.plugin.api.ResolveResult
import com.hchen.superlyricx.plugin.api.SubmitOptions
import com.hchen.superlyricx.plugin.api.TimeoutPolicy
import com.hchen.superlyricx.plugin.api.TrackOverride
import com.hchen.superlyricx.plugin.api.TrackSnapshot
import com.hchen.superlyricx.plugin.bridge.PluginDocConverter
import com.hchen.superlyricx.service.config.EngineLyricSource
import com.hchen.superlyricx.service.config.EngineResolutionState
import com.hchen.superlyricx.service.config.EngineSettings
import com.hchen.superlyricx.service.config.EngineStatusSnapshot
import com.hchen.superlyricx.service.config.SlxLog
import com.hchen.superlyricx.service.plugin.PluginDispatchGateway
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

/**
 * Universal zero-app-specific lyric resolution engine.
 *
 * Data flow:
 * 1. Native SuperLyricApi publishers always take priority and pause/cancel inference & audio capture.
 * 2. System MediaSession + Notification + artHash pass through [MetadataWindowCleaner].
 * 3. HIGH confidence & unpolluted -> fast-path [MultiSourceLyricFetcher] -> immediate publish.
 * 4. POLLUTED / LOW confidence / metadata miss -> on-demand short-window audio capture (3s->5s->8s)
 *    -> pure DSP [AudioFingerprintEngine] -> [RecognitionOrchestrator] (Shazam / NetEase AFP / AudD)
 *    -> calibrated offsetMs + exact catalog/metadata lyric fetch.
 * 5. Fallback vocal-band [EnvelopeOffsetEstimator] when recognition yields no offset.
 * 6. All async callbacks carry a monotonic [epoch] so track switches / pause / stop discard stale results.
 */
class UniversalLyricEngine @JvmOverloads constructor(
    private val lyricFetcher: MultiSourceLyricFetcher,
    private val recognitionOrchestrator: RecognitionOrchestrator,
    private val captureController: ProgressiveCaptureController = ProgressiveCaptureController(),
    private val audioSourceFactory: (Int) -> AudioPcmSource?,
    private val settingsProvider: () -> EngineSettings,
    private val callback: Callback,
    private val wallClockMs: () -> Long = System::currentTimeMillis,
    private val executor: ExecutorService = Executors.newFixedThreadPool(2) { r ->
        Thread(r, "SLX-Fetch").apply { isDaemon = true }
    },
    private val audioExecutor: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "SLX-Audio").apply { isDaemon = true }
    },
    private val pluginGateway: PluginDispatchGateway? = null,
    private val holdScheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "SLX-PluginHold").apply { isDaemon = true }
    },
) {
    interface Callback {
        fun isNativePublisher(packageName: String): Boolean
        fun currentPlaybackPositionMs(packageName: String): Long
        fun isPlaying(packageName: String): Boolean
        fun uidForPackage(packageName: String): Int
        fun onEngineTrackChanged(packageName: String) {}
        fun onEngineLyricResolved(packageName: String, doc: LyricDoc, offsetMs: Long, source: EngineLyricSource)
        fun onEngineOffsetCalibrated(packageName: String, offsetMs: Long)
        fun onStatusUpdated(snapshot: EngineStatusSnapshot)
    }

    private val cleaner = MetadataWindowCleaner()
    private val offsetSmoother = OffsetSmoother()
    private val bluetoothAligner = BluetoothLyricOffsetAligner()
    private val pluginArbitrationLock = Any()
    // trackEpoch advances only on track switch / session clear / native publisher takeover;
    // captureEpoch also advances on pause/stop so AudioRecord releases immediately without
    // discarding an in-flight online metadata lyric fetch during transient track-switch pauses.
    private val trackEpochSeq = AtomicLong(0L)
    private val captureEpochSeq = AtomicLong(0L)

    @Volatile
    private var activePluginOwnerId: String? = null

    @Volatile
    private var activePluginOwnerPriority: Int = Int.MAX_VALUE

    @Volatile
    private var activePluginHoldEpoch: Long = -1L

    @Volatile
    private var pendingHoldFuture: ScheduledFuture<*>? = null

    @Volatile
    private var latestArtHash: Long = 0L

    @Volatile
    private var latestRawSnapshot: MediaSnapshot? = null

    @Volatile
    private var bluetoothOffsetLocked: Boolean = false

    @Volatile
    private var activeCalibrationController: ProgressiveCaptureController? = null

    @Volatile
    private var activePackage: String = ""

    @Volatile
    private var lastMatchedIdentity: TrackIdentity? = null

    @Volatile
    private var lastMatchedDoc: LyricDoc? = null

    @Volatile
    private var latestCleaned: CleanedMetadata? = null

    @Volatile
    private var currentStatus: EngineStatusSnapshot = EngineStatusSnapshot()

    fun currentStatus(): EngineStatusSnapshot = currentStatus

    private fun cancelAllCaptures(): Long {
        val nextCaptureEpoch = captureEpochSeq.incrementAndGet()
        captureController.cancel(nextCaptureEpoch)
        activeCalibrationController?.cancel(nextCaptureEpoch)
        activeCalibrationController = null
        return nextCaptureEpoch
    }

    private fun resetPluginTrackState() {
        synchronized(pluginArbitrationLock) {
            pendingHoldFuture?.cancel(false)
            pendingHoldFuture = null
            activePluginOwnerId = null
            activePluginOwnerPriority = Int.MAX_VALUE
            activePluginHoldEpoch = -1L
        }
    }

    fun currentTrackSnapshot(): TrackSnapshot? {
        val pkg = activePackage
        if (pkg.isBlank()) return null
        val cleaned = latestCleaned
        val raw = latestRawSnapshot
        return TrackSnapshot(
            packageName = pkg,
            mediaId = raw?.mediaId,
            title = cleaned?.title ?: raw?.title.orEmpty(),
            artist = cleaned?.artist ?: raw?.artist.orEmpty(),
            album = cleaned?.album ?: raw?.album.orEmpty(),
            durationMs = cleaned?.durationMs ?: raw?.durationMs ?: 0L,
            positionMs = callback.currentPlaybackPositionMs(pkg),
            isPlaying = callback.isPlaying(pkg),
            artHash = latestArtHash,
            notifTitle = raw?.notifTitle,
            notifText = raw?.notifText,
            pollutionDetected = cleaned?.pollutionDetected ?: false,
            timestampMs = wallClockMs(),
        )
    }

    fun fetchCoreOnlineLyrics(query: CoreFetchQuery): CoreFetchResult {
        if (query.title.isBlank()) return CoreFetchResult.Failure("blank title")
        val identity = TrackIdentity(
            source = activePackage.ifBlank { "plugin" },
            stableId = "plugin_query:${query.title.trim()}::${query.artist.trim()}",
            title = query.title,
            artist = query.artist,
            durationMs = query.durationMs.coerceAtLeast(0L),
            catalogId = null,
        )
        return when (val outcome = lyricFetcher.fetch(identity) { false }) {
            is LyricOutcome.Success -> CoreFetchResult.Success(
                doc = PluginDocConverter.fromKernel(outcome.doc),
                providerName = "CoreOnline",
            )
            is LyricOutcome.NoLyrics -> CoreFetchResult.NoLyrics
            is LyricOutcome.TransientFailure -> CoreFetchResult.Failure(outcome.cause?.message ?: "no match")
            is LyricOutcome.Unsupported -> CoreFetchResult.Failure(outcome.source)
        }
    }

    fun onPluginSubmittedLyric(
        packageName: String,
        pluginId: String,
        pluginName: String,
        priority: Int,
        doc: PluginLyricDoc,
        options: SubmitOptions,
    ): Boolean {
        if (packageName.isBlank() || doc.isEmpty || callback.isNativePublisher(packageName)) return false
        val kernelDoc = PluginDocConverter.toKernel(doc)
        val epochSnapshot: Long
        synchronized(pluginArbitrationLock) {
            if (activePackage.isNotEmpty() && activePackage != packageName) return false
            val currentOwner = activePluginOwnerId
            if (currentOwner != null && currentOwner != pluginId && priority > activePluginOwnerPriority) {
                SlxLog.d(
                    SlxLog.DIAG_TAG,
                    "Rejected lower-priority plugin submission: $pluginId (prio=$priority) vs owner=$currentOwner (prio=$activePluginOwnerPriority)",
                )
                return false
            }
            pendingHoldFuture?.cancel(false)
            pendingHoldFuture = null
            activePluginHoldEpoch = -1L
            activePluginOwnerId = pluginId
            activePluginOwnerPriority = priority
            epochSnapshot = trackEpochSeq.get()
        }

        cancelAllCaptures()
        lastMatchedDoc = kernelDoc
        bluetoothOffsetLocked = false
        bluetoothAligner.reset(kernelDoc)
        offsetSmoother.reset()
        callback.onEngineLyricResolved(packageName, kernelDoc, options.offsetMs, EngineLyricSource.PLUGIN)
        val label = options.sourceLabel?.takeIf { it.isNotBlank() } ?: pluginName.ifBlank { pluginId }
        publishStatus(
            EngineStatusSnapshot(
                activePackage = packageName,
                resolutionState = EngineResolutionState.MATCHED,
                pollutionDetected = latestCleaned?.pollutionDetected ?: false,
                lyricSource = EngineLyricSource.PLUGIN,
                offsetMs = options.offsetMs,
                title = kernelDoc.title.ifBlank { latestCleaned?.title.orEmpty() },
                artist = kernelDoc.artist.ifBlank { latestCleaned?.artist.orEmpty() },
                updatedAtMs = wallClockMs(),
                pluginId = pluginId,
                pluginName = label,
            )
        )
        if (options.enableCoreOffsetCalibration &&
            settingsProvider().offsetCalibrationEnabled &&
            settingsProvider().privilegedCaptureEnabled
        ) {
            val cleaned = latestCleaned
            if (cleaned != null && cleaned.packageName == packageName) {
                scheduleOffsetCalibration(epochSnapshot, packageName, cleaned, kernelDoc)
            }
        }
        return true
    }

    fun onPluginSubmittedPureMusic(
        packageName: String,
        pluginId: String,
        pluginName: String,
        priority: Int,
        title: String,
        artist: String,
        durationMs: Long,
        placeholderText: String?,
    ): Boolean {
        if (packageName.isBlank() || callback.isNativePublisher(packageName)) return false
        synchronized(pluginArbitrationLock) {
            if (activePackage.isNotEmpty() && activePackage != packageName) return false
            val currentOwner = activePluginOwnerId
            if (currentOwner != null && currentOwner != pluginId && priority > activePluginOwnerPriority) {
                return false
            }
            pendingHoldFuture?.cancel(false)
            pendingHoldFuture = null
            activePluginHoldEpoch = -1L
            activePluginOwnerId = pluginId
            activePluginOwnerPriority = priority
        }

        cancelAllCaptures()
        val effectiveTitle = title.ifBlank { latestCleaned?.title.orEmpty() }
        val effectiveArtist = artist.ifBlank { latestCleaned?.artist.orEmpty() }
        val effectiveDur = if (durationMs > 0L) durationMs else latestCleaned?.durationMs ?: 0L
        val pureDoc = PureMusicDoc.create(
            title = effectiveTitle,
            artist = effectiveArtist,
            album = latestCleaned?.album.orEmpty(),
            durationMs = effectiveDur,
            lyricId = "plugin:$pluginId:$effectiveTitle",
            text = placeholderText?.takeIf { it.isNotBlank() } ?: PureMusicDoc.DEFAULT_TEXT,
        )
        lastMatchedDoc = pureDoc
        callback.onEngineLyricResolved(packageName, pureDoc, 0L, EngineLyricSource.PLUGIN)
        publishStatus(
            EngineStatusSnapshot(
                activePackage = packageName,
                resolutionState = EngineResolutionState.NO_LYRICS,
                pollutionDetected = latestCleaned?.pollutionDetected ?: false,
                lyricSource = EngineLyricSource.PLUGIN,
                offsetMs = 0L,
                title = effectiveTitle,
                artist = effectiveArtist,
                updatedAtMs = wallClockMs(),
                pluginId = pluginId,
                pluginName = pluginName.ifBlank { pluginId },
            )
        )
        return true
    }

    fun onPluginSubmittedOffset(packageName: String, pluginId: String, offsetMs: Long) {
        if (packageName.isBlank() || callback.isNativePublisher(packageName)) return
        synchronized(pluginArbitrationLock) {
            if (activePackage != packageName) return
            val owner = activePluginOwnerId
            if (owner != null && owner != pluginId) return
        }
        callback.onEngineOffsetCalibrated(packageName, offsetMs)
        publishStatus(currentStatus.copy(offsetMs = offsetMs, updatedAtMs = wallClockMs()))
    }

    fun onPluginWithdrewLyric(packageName: String, pluginId: String) {
        if (packageName.isBlank() || callback.isNativePublisher(packageName)) return
        synchronized(pluginArbitrationLock) {
            if (activePackage != packageName) return
            val owner = activePluginOwnerId
            if (owner != null && owner != pluginId) return
            resetPluginTrackState()
        }
        lastMatchedDoc = null
        callback.onEngineTrackChanged(packageName)
    }

    fun onPluginHoldTrack(
        packageName: String,
        pluginId: String,
        pluginName: String,
        priority: Int,
        timeoutMs: Long,
        timeoutPolicy: TimeoutPolicy,
    ): Boolean {
        if (packageName.isBlank() || callback.isNativePublisher(packageName)) return false
        val clampedTimeout = timeoutMs.coerceIn(300L, 30_000L)
        val epoch: Long
        synchronized(pluginArbitrationLock) {
            if (activePackage.isNotEmpty() && activePackage != packageName) return false
            val currentOwner = activePluginOwnerId
            if (currentOwner != null && currentOwner != pluginId && priority > activePluginOwnerPriority) {
                return false
            }
            epoch = trackEpochSeq.get()
            pendingHoldFuture?.cancel(false)
            activePluginOwnerId = pluginId
            activePluginOwnerPriority = priority
            activePluginHoldEpoch = epoch
            pendingHoldFuture = holdScheduler.schedule(
                { onPluginHoldTimedOut(epoch, packageName, pluginId, timeoutPolicy) },
                clampedTimeout,
                TimeUnit.MILLISECONDS,
            )
        }
        cancelAllCaptures()
        publishStatus(
            EngineStatusSnapshot(
                activePackage = packageName,
                resolutionState = EngineResolutionState.PLUGIN_HOLDING,
                pollutionDetected = latestCleaned?.pollutionDetected ?: false,
                lyricSource = EngineLyricSource.PLUGIN,
                offsetMs = 0L,
                title = latestCleaned?.title.orEmpty(),
                artist = latestCleaned?.artist.orEmpty(),
                updatedAtMs = wallClockMs(),
                pluginId = pluginId,
                pluginName = pluginName.ifBlank { pluginId },
            )
        )
        return true
    }

    fun onPluginReleaseToCore(
        packageName: String,
        pluginId: String,
        overrideTrack: TrackOverride? = null,
    ): Boolean {
        if (packageName.isBlank() || callback.isNativePublisher(packageName)) return false
        val epoch: Long
        synchronized(pluginArbitrationLock) {
            if (activePackage != packageName) return false
            val owner = activePluginOwnerId
            if (owner != null && owner != pluginId) return false
            pendingHoldFuture?.cancel(false)
            pendingHoldFuture = null
            activePluginHoldEpoch = -1L
            activePluginOwnerId = null
            activePluginOwnerPriority = Int.MAX_VALUE
            epoch = trackEpochSeq.get()
        }
        val baseCleaned = latestCleaned?.takeIf { it.packageName == packageName } ?: return false
        val effective = applyTrackOverride(baseCleaned, overrideTrack)
        latestCleaned = effective
        runBuiltInResolution(epoch, effective, latestArtHash)
        return true
    }

    private fun onPluginHoldTimedOut(
        epoch: Long,
        packageName: String,
        pluginId: String,
        timeoutPolicy: TimeoutPolicy,
    ) {
        val shouldFallback: Boolean
        synchronized(pluginArbitrationLock) {
            if (trackEpochSeq.get() != epoch || activePluginHoldEpoch != epoch || activePluginOwnerId != pluginId) {
                return
            }
            pendingHoldFuture = null
            activePluginHoldEpoch = -1L
            shouldFallback = timeoutPolicy == TimeoutPolicy.FALLBACK_TO_CORE
            if (shouldFallback) {
                activePluginOwnerId = null
                activePluginOwnerPriority = Int.MAX_VALUE
            }
        }
        if (shouldFallback && !callback.isNativePublisher(packageName)) {
            val cleaned = latestCleaned?.takeIf { it.packageName == packageName } ?: return
            SlxLog.i(SlxLog.DIAG_TAG, "Plugin $pluginId hold timed out for $packageName; falling back to core")
            runBuiltInResolution(epoch, cleaned, latestArtHash)
        } else {
            SlxLog.d(SlxLog.DIAG_TAG, "Plugin $pluginId hold timed out for $packageName (STAY_SILENT)")
        }
    }

    private fun applyTrackOverride(cleaned: CleanedMetadata, override: TrackOverride?): CleanedMetadata {
        if (override == null) return cleaned
        val newTitle = override.title?.takeIf { it.isNotBlank() } ?: cleaned.title
        val newArtist = override.artist ?: cleaned.artist
        val newAlbum = override.album ?: cleaned.album
        val newDur = override.durationMs?.takeIf { it > 0L } ?: cleaned.durationMs
        return cleaned.copy(
            title = newTitle,
            artist = newArtist,
            album = newAlbum,
            durationMs = newDur,
            identity = cleaned.identity.copy(
                title = newTitle,
                artist = newArtist,
                durationMs = newDur,
            ),
            confidence = if (newTitle.isNotBlank()) MetadataConfidence.HIGH else cleaned.confidence,
            pollutionDetected = if (override.title != null) false else cleaned.pollutionDetected,
        )
    }

    fun onNativePublisherActive(packageName: String, title: String, artist: String) {
        trackEpochSeq.incrementAndGet()
        cancelAllCaptures()
        resetPluginTrackState()
        activePackage = packageName
        lastMatchedIdentity = null
        lastMatchedDoc = null
        latestCleaned = null
        bluetoothOffsetLocked = false
        bluetoothAligner.reset(null)
        offsetSmoother.reset()
        publishStatus(
            EngineStatusSnapshot(
                activePackage = packageName,
                resolutionState = EngineResolutionState.NATIVE_API,
                pollutionDetected = false,
                lyricSource = EngineLyricSource.NATIVE_API,
                offsetMs = 0L,
                title = title,
                artist = artist,
                updatedAtMs = wallClockMs(),
            )
        )
    }

    fun onPlaybackPausedOrStopped(packageName: String) {
        if (activePackage == packageName) {
            // Release audio capture immediately on pause/stop, but keep trackEpoch intact
            // so in-flight metadata lyric fetches (often interleaved with transient PAUSED
            // frames on track transitions) still complete and publish.
            cancelAllCaptures()
        }
    }

    fun onSessionCleared(packageName: String) {
        cleaner.reset(packageName)
        if (activePackage == packageName) {
            trackEpochSeq.incrementAndGet()
            cancelAllCaptures()
            resetPluginTrackState()
            activePackage = ""
            lastMatchedIdentity = null
            lastMatchedDoc = null
            latestCleaned = null
            latestRawSnapshot = null
            latestArtHash = 0L
            bluetoothOffsetLocked = false
            bluetoothAligner.reset(null)
            offsetSmoother.reset()
            publishStatus(EngineStatusSnapshot(updatedAtMs = wallClockMs()))
        }
    }

    fun onMediaSnapshot(snapshot: MediaSnapshot) {
        val pkg = snapshot.packageName
        if (callback.isNativePublisher(pkg)) {
            onNativePublisherActive(pkg, snapshot.title.orEmpty(), snapshot.artist.orEmpty())
            return
        }

        val cleaned = cleaner.onSnapshot(snapshot)
        latestRawSnapshot = snapshot
        latestArtHash = snapshot.artHash
        val switchedPackage = activePackage != pkg
        if (switchedPackage || cleaned.trackChanged) {
            val trackEpoch = trackEpochSeq.incrementAndGet()
            cancelAllCaptures()
            resetPluginTrackState()
            activePackage = pkg
            lastMatchedIdentity = null
            lastMatchedDoc = null
            latestCleaned = cleaned
            bluetoothOffsetLocked = false
            bluetoothAligner.reset(null)
            offsetSmoother.reset()
            callback.onEngineTrackChanged(pkg)
            SlxLog.d(
                SlxLog.DIAG_TAG,
                "Track switched: pkg=$pkg title=\"${cleaned.title}\" artist=\"${cleaned.artist}\"" +
                    " dur=${cleaned.durationMs}ms conf=${cleaned.confidence} polluted=${cleaned.pollutionDetected}",
            )
            triggerResolution(trackEpoch, cleaned, snapshot.artHash)
            return
        }

        latestCleaned = cleaned
        currentTrackSnapshot()?.let { pluginGateway?.notifyPlaybackState(it) }

        // Deterministic zero-capture offset calibration from incoming Bluetooth/AVRCP lyrics.
        if (lastMatchedDoc != null && settingsProvider().offsetCalibrationEnabled) {
            val livePosMs = callback.currentPlaybackPositionMs(pkg).takeIf { it > 0L } ?: snapshot.positionMs
            if (livePosMs >= 0L) {
                val alignedOffset = bluetoothAligner.onLyricFrame(snapshot.title, livePosMs)
                if (alignedOffset != null) {
                    val smoothed = offsetSmoother.update(alignedOffset, highConfidence = true)
                    if (smoothed != null) {
                        bluetoothOffsetLocked = true
                        cancelAllCaptures()
                        SlxLog.i(
                            SlxLog.DIAG_TAG,
                            "Bluetooth lyric timeline aligned: pkg=$pkg offsetMs=$smoothed (raw=${alignedOffset}ms)",
                        )
                        callback.onEngineOffsetCalibrated(pkg, smoothed)
                        publishStatus(currentStatus.copy(offsetMs = smoothed, updatedAtMs = wallClockMs()))
                    }
                }
            }
        }

        // Same track, and Bluetooth lyric pollution was just detected on a later frame.
        if (cleaned.pollutionDetected && !currentStatus.pollutionDetected) {
            publishStatus(currentStatus.copy(pollutionDetected = true, updatedAtMs = wallClockMs()))
            val state = currentStatus.resolutionState
            val hasCleanMetadataPipeline =
                activePluginOwnerId != null ||
                    state == EngineResolutionState.PLUGIN_RESOLVING ||
                    state == EngineResolutionState.PLUGIN_HOLDING ||
                    state == EngineResolutionState.RESOLVING_METADATA ||
                    state == EngineResolutionState.MATCHED ||
                    state == EngineResolutionState.NO_LYRICS
            if (hasCleanMetadataPipeline) {
                // Keep the in-flight first-frame metadata fetch or already-matched lyrics intact.
                // If an in-flight metadata fetch fails, it automatically falls back to audio recognition.
                SlxLog.i(
                    SlxLog.DIAG_TAG,
                    "Bluetooth lyric pollution detected for $pkg while $state; preserving clean metadata pipeline",
                )
            } else if (state != EngineResolutionState.AUDIO_CAPTURING) {
                val trackEpoch = trackEpochSeq.incrementAndGet()
                cancelAllCaptures()
                SlxLog.i(SlxLog.DIAG_TAG, "Bluetooth lyric pollution detected for $pkg; launching audio recognition")
                triggerAudioRecognition(
                    trackEpoch = trackEpoch,
                    cleaned = cleaned,
                    artHash = snapshot.artHash,
                    existingDoc = lastMatchedDoc,
                    metadataAlreadyTried = false,
                )
            }
        }
    }

    private fun triggerResolution(trackEpoch: Long, cleaned: CleanedMetadata, artHash: Long) {
        val pkg = cleaned.packageName
        val gateway = pluginGateway
        if (gateway != null && gateway.hasResolverForPackage(pkg)) {
            val trackSnap = currentTrackSnapshot()
            if (trackSnap != null) {
                publishStatus(
                    EngineStatusSnapshot(
                        activePackage = pkg,
                        resolutionState = EngineResolutionState.PLUGIN_RESOLVING,
                        pollutionDetected = cleaned.pollutionDetected,
                        lyricSource = EngineLyricSource.PLUGIN,
                        offsetMs = 0L,
                        title = cleaned.title,
                        artist = cleaned.artist,
                        updatedAtMs = wallClockMs(),
                    )
                )
                executor.execute {
                    if (trackEpochSeq.get() != trackEpoch || callback.isNativePublisher(pkg)) return@execute
                    val outcome = try {
                        gateway.resolveTrack(trackEpoch, trackSnap)
                    } catch (t: Throwable) {
                        SlxLog.w(SlxLog.DIAG_TAG, "Plugin dispatch error for $pkg; proceeding to core", t)
                        com.hchen.superlyricx.service.plugin.PluginResolveOutcome(ResolveResult.Proceed())
                    }
                    if (trackEpochSeq.get() != trackEpoch || callback.isNativePublisher(pkg)) return@execute
                    when (val res = outcome.result) {
                        is ResolveResult.Handled -> {
                            onPluginSubmittedLyric(
                                packageName = pkg,
                                pluginId = outcome.pluginId,
                                pluginName = outcome.pluginName,
                                priority = gateway.priorityOf(outcome.pluginId),
                                doc = res.doc,
                                options = res.options,
                            )
                        }
                        is ResolveResult.ExplicitNoLyrics -> {
                            onPluginSubmittedPureMusic(
                                packageName = pkg,
                                pluginId = outcome.pluginId,
                                pluginName = outcome.pluginName,
                                priority = gateway.priorityOf(outcome.pluginId),
                                title = cleaned.title,
                                artist = cleaned.artist,
                                durationMs = cleaned.durationMs,
                                placeholderText = res.placeholderText,
                            )
                        }
                        is ResolveResult.Hold -> {
                            onPluginHoldTrack(
                                packageName = pkg,
                                pluginId = outcome.pluginId,
                                pluginName = outcome.pluginName,
                                priority = gateway.priorityOf(outcome.pluginId),
                                timeoutMs = res.timeoutMs,
                                timeoutPolicy = res.timeoutPolicy,
                            )
                        }
                        is ResolveResult.Proceed -> {
                            val effective = applyTrackOverride(cleaned, res.overrideTrack)
                            latestCleaned = effective
                            if (activePluginOwnerId == null) {
                                runBuiltInResolution(trackEpoch, effective, artHash)
                            }
                        }
                    }
                }
                return
            }
        }
        runBuiltInResolution(trackEpoch, cleaned, artHash)
    }

    private fun runBuiltInResolution(trackEpoch: Long, cleaned: CleanedMetadata, artHash: Long) {
        val pkg = cleaned.packageName
        synchronized(pluginArbitrationLock) {
            if (activePluginOwnerId != null || activePluginHoldEpoch == trackEpoch) return
        }
        if (cleaned.confidence == MetadataConfidence.HIGH && !cleaned.pollutionDetected) {
            publishStatus(
                EngineStatusSnapshot(
                    activePackage = pkg,
                    resolutionState = EngineResolutionState.RESOLVING_METADATA,
                    pollutionDetected = false,
                    lyricSource = EngineLyricSource.NONE,
                    offsetMs = 0L,
                    title = cleaned.title,
                    artist = cleaned.artist,
                    updatedAtMs = wallClockMs(),
                )
            )

            executor.execute {
                if (trackEpochSeq.get() != trackEpoch || callback.isNativePublisher(pkg)) return@execute
                val outcome = try {
                    lyricFetcher.fetch(cleaned.identity) { trackEpochSeq.get() != trackEpoch }
                } catch (t: Throwable) {
                    SlxLog.e(SlxLog.DIAG_TAG, "Unexpected error during lyric fetch for \"${cleaned.title}\"", t)
                    LyricOutcome.TransientFailure(t)
                }
                if (trackEpochSeq.get() != trackEpoch || callback.isNativePublisher(pkg)) {
                    SlxLog.d(SlxLog.DIAG_TAG, "Discarding stale fetch outcome for \"${cleaned.title}\" (trackEpoch=$trackEpoch)")
                    return@execute
                }
                when (outcome) {
                    is LyricOutcome.Success -> {
                        lastMatchedIdentity = cleaned.identity
                        lastMatchedDoc = outcome.doc
                        bluetoothAligner.reset(outcome.doc)
                        callback.onEngineLyricResolved(pkg, outcome.doc, 0L, EngineLyricSource.METADATA_ONLINE)
                        publishStatus(
                            EngineStatusSnapshot(
                                activePackage = pkg,
                                resolutionState = EngineResolutionState.MATCHED,
                                pollutionDetected = currentStatus.pollutionDetected || cleaned.pollutionDetected,
                                lyricSource = EngineLyricSource.METADATA_ONLINE,
                                offsetMs = 0L,
                                title = cleaned.title,
                                artist = cleaned.artist,
                                updatedAtMs = wallClockMs(),
                            )
                        )
                        // Background offset calibration: prefers millisecond fingerprint offset, falls back to vocal-band envelope.
                        if (settingsProvider().offsetCalibrationEnabled && settingsProvider().privilegedCaptureEnabled) {
                            scheduleOffsetCalibration(trackEpoch, pkg, cleaned, outcome.doc)
                        }
                    }

                    is LyricOutcome.NoLyrics -> {
                        val pureDoc = PureMusicDoc.create(
                            title = cleaned.title,
                            artist = cleaned.artist,
                            album = cleaned.album,
                            durationMs = cleaned.durationMs,
                            lyricId = cleaned.identity.stableId,
                        )
                        lastMatchedDoc = pureDoc
                        callback.onEngineLyricResolved(pkg, pureDoc, 0L, EngineLyricSource.METADATA_ONLINE)
                        publishStatus(
                            EngineStatusSnapshot(
                                activePackage = pkg,
                                resolutionState = EngineResolutionState.NO_LYRICS,
                                pollutionDetected = currentStatus.pollutionDetected || cleaned.pollutionDetected,
                                lyricSource = EngineLyricSource.METADATA_ONLINE,
                                offsetMs = 0L,
                                title = cleaned.title,
                                artist = cleaned.artist,
                                updatedAtMs = wallClockMs(),
                            )
                        )
                    }

                    is LyricOutcome.TransientFailure, is LyricOutcome.Unsupported -> {
                        // Never fabricate instrumental placeholder; fall back to audio fingerprinting if enabled.
                        val settings = settingsProvider()
                        val effectiveCleaned = latestCleaned?.takeIf { it.packageName == pkg } ?: cleaned
                        if (settings.privilegedCaptureEnabled && settings.recognitionMode != RecognitionEngineMode.OFF) {
                            triggerAudioRecognition(
                                trackEpoch = trackEpoch,
                                cleaned = effectiveCleaned,
                                artHash = artHash,
                                existingDoc = null,
                                metadataAlreadyTried = true,
                            )
                        } else {
                            publishStatus(
                                EngineStatusSnapshot(
                                    activePackage = pkg,
                                    resolutionState = EngineResolutionState.TRANSIENT_FAILURE,
                                    pollutionDetected = currentStatus.pollutionDetected || effectiveCleaned.pollutionDetected,
                                    lyricSource = EngineLyricSource.NONE,
                                    offsetMs = 0L,
                                    title = effectiveCleaned.title,
                                    artist = effectiveCleaned.artist,
                                    updatedAtMs = wallClockMs(),
                                )
                            )
                        }
                    }
                }
            }
        } else {
            triggerAudioRecognition(
                trackEpoch = trackEpoch,
                cleaned = cleaned,
                artHash = artHash,
                existingDoc = null,
                metadataAlreadyTried = false,
            )
        }
    }

    private fun triggerAudioRecognition(
        trackEpoch: Long,
        cleaned: CleanedMetadata,
        artHash: Long,
        existingDoc: LyricDoc?,
        metadataAlreadyTried: Boolean,
    ) {
        val pkg = cleaned.packageName
        val settings = settingsProvider()
        if (!settings.privilegedCaptureEnabled || settings.recognitionMode == RecognitionEngineMode.OFF) {
            // Smooth fallback to restored metadata when recognition is disabled
            if (existingDoc == null && !metadataAlreadyTried && cleaned.title.isNotBlank()) {
                fallbackToMetadataFetch(trackEpoch, cleaned)
            }
            return
        }

        publishStatus(
            EngineStatusSnapshot(
                activePackage = pkg,
                resolutionState = EngineResolutionState.AUDIO_CAPTURING,
                pollutionDetected = currentStatus.pollutionDetected || cleaned.pollutionDetected,
                lyricSource = currentStatus.lyricSource,
                offsetMs = offsetSmoother.current(),
                title = cleaned.title,
                artist = cleaned.artist,
                updatedAtMs = wallClockMs(),
            )
        )

        audioExecutor.execute {
            if (trackEpochSeq.get() != trackEpoch || callback.isNativePublisher(pkg) || !callback.isPlaying(pkg)) return@execute
            val captureEpoch = captureEpochSeq.incrementAndGet()
            val uid = callback.uidForPackage(pkg)
            val source = audioSourceFactory(uid)
            if (source == null) {
                SlxLog.w(SlxLog.DIAG_TAG, "Audio capture unavailable for pkg=$pkg uid=$uid")
                val fallback = latestCleaned?.takeIf { it.packageName == pkg } ?: cleaned
                if (existingDoc == null && !metadataAlreadyTried && fallback.title.isNotBlank()) {
                    fallbackToMetadataFetch(trackEpoch, fallback)
                } else {
                    publishStatus(
                        currentStatus.copy(
                            resolutionState = if (existingDoc != null) EngineResolutionState.MATCHED else EngineResolutionState.TRANSIENT_FAILURE,
                            updatedAtMs = wallClockMs(),
                        )
                    )
                }
                return@execute
            }

            val cacheKey = if (artHash != 0L && cleaned.durationMs > 0L) {
                "${pkg}_${artHash}_${cleaned.durationMs / 1000L}"
            } else {
                null
            }

            var matched: RecognitionResult? = null
            var matchedWindowStartPosMs = 0L
            var matchedPcm: FloatArray? = null

            captureController.capture(
                epoch = captureEpoch,
                source = source,
                playbackPositionProvider = { callback.currentPlaybackPositionMs(pkg) },
            ) { window ->
                if (trackEpochSeq.get() != trackEpoch || captureEpochSeq.get() != captureEpoch || callback.isNativePublisher(pkg)) {
                    return@capture true
                }
                val bundle = AudioFingerprintEngine.extract(
                    pcmMono = window.pcmMono,
                    sampleRate = window.sampleRate,
                    includeShazam = settings.recognitionMode != RecognitionEngineMode.NETEASE_AFP,
                    includeNeteaseAfp = settings.recognitionMode != RecognitionEngineMode.SHAZAM,
                ) ?: return@capture false

                val req = RecognitionRequest(
                    pcmMono16k = window.pcmMono,
                    sampleRate = window.sampleRate,
                    bundle = bundle,
                    capturedPlaybackPositionMs = window.windowStartPlaybackPosMs,
                    captureStartWallMs = window.captureWallMs,
                    cacheKey = cacheKey,
                )
                val res = recognitionOrchestrator.recognize(settings.recognitionMode, req) {
                    trackEpochSeq.get() != trackEpoch || captureEpochSeq.get() != captureEpoch
                }
                if (res != null) {
                    matched = res
                    matchedWindowStartPosMs = window.windowStartPlaybackPosMs
                    matchedPcm = window.pcmMono
                    true
                } else {
                    false
                }
            }

            if (trackEpochSeq.get() != trackEpoch || callback.isNativePublisher(pkg)) return@execute
            val rec = matched
            if (rec == null) {
                // Keep any existing high-scoring result; if recognition missed and we have not yet
                // tried metadata search, fall back to cleaned/restored metadata before giving up.
                val fallback = latestCleaned?.takeIf { it.packageName == pkg } ?: cleaned
                if (existingDoc == null && !metadataAlreadyTried && fallback.title.isNotBlank()) {
                    SlxLog.d(
                        SlxLog.DIAG_TAG,
                        "Audio recognition missed for pkg=$pkg; falling back to metadata search for \"${fallback.title}\"",
                    )
                    fallbackToMetadataFetch(trackEpoch, fallback)
                } else {
                    publishStatus(
                        currentStatus.copy(
                            resolutionState = if (existingDoc != null) EngineResolutionState.MATCHED else EngineResolutionState.TRANSIENT_FAILURE,
                            updatedAtMs = wallClockMs(),
                        )
                    )
                }
                return@execute
            }

            val recognizedIdentity = TrackIdentity(
                source = pkg,
                stableId = rec.sourceTrackId?.let { "${rec.providerName.lowercase()}:$it" } ?: cleaned.identity.stableId,
                title = rec.title,
                artist = rec.artist,
                durationMs = if (rec.durationMs > 0L) rec.durationMs else cleaned.durationMs,
                catalogId = rec.toCatalogId(),
            )

            var calibratedOffset = 0L
            val recMatchOffsetMs = rec.matchOffsetMs
            if (settings.offsetCalibrationEnabled && recMatchOffsetMs != null && matchedWindowStartPosMs >= 0L) {
                val rawOffset = recMatchOffsetMs - matchedWindowStartPosMs
                calibratedOffset = offsetSmoother.update(rawOffset, highConfidence = true) ?: 0L
            }

            val lyricSource = when (rec.providerName) {
                "Shazam" -> EngineLyricSource.SHAZAM
                "NeteaseAFP" -> EngineLyricSource.NETEASE_AFP
                "AudD" -> EngineLyricSource.AUDD
                else -> EngineLyricSource.METADATA_ONLINE
            }

            when (val outcome = lyricFetcher.fetch(recognizedIdentity) { trackEpochSeq.get() != trackEpoch }) {
                is LyricOutcome.Success -> {
                    if (trackEpochSeq.get() != trackEpoch || callback.isNativePublisher(pkg)) return@execute
                    // If recognition didn't supply matchOffsetMs, try lightweight vocal-band envelope fallback
                    val pcm = matchedPcm
                    if (settings.offsetCalibrationEnabled && rec.matchOffsetMs == null && pcm != null) {
                        val est = EnvelopeOffsetEstimator.estimate(
                            pcmMono = pcm,
                            sampleRate = 16_000,
                            windowStartMs = matchedWindowStartPosMs,
                            doc = outcome.doc,
                        )
                        if (est.accepted) {
                            calibratedOffset = offsetSmoother.update(est.offsetMs, highConfidence = false) ?: 0L
                        }
                    }

                    lastMatchedIdentity = recognizedIdentity
                    lastMatchedDoc = outcome.doc
                    bluetoothAligner.reset(outcome.doc)
                    callback.onEngineLyricResolved(pkg, outcome.doc, calibratedOffset, lyricSource)
                    publishStatus(
                        EngineStatusSnapshot(
                            activePackage = pkg,
                            resolutionState = EngineResolutionState.MATCHED,
                            pollutionDetected = cleaned.pollutionDetected,
                            lyricSource = lyricSource,
                            offsetMs = calibratedOffset,
                            title = rec.title,
                            artist = rec.artist,
                            updatedAtMs = wallClockMs(),
                        )
                    )
                }

                is LyricOutcome.NoLyrics -> {
                    if (trackEpochSeq.get() != trackEpoch || callback.isNativePublisher(pkg)) return@execute
                    val pure = PureMusicDoc.create(
                        title = rec.title,
                        artist = rec.artist,
                        album = rec.album,
                        durationMs = recognizedIdentity.durationMs,
                        lyricId = recognizedIdentity.stableId,
                    )
                    lastMatchedDoc = pure
                    callback.onEngineLyricResolved(pkg, pure, 0L, lyricSource)
                    publishStatus(
                        EngineStatusSnapshot(
                            activePackage = pkg,
                            resolutionState = EngineResolutionState.NO_LYRICS,
                            pollutionDetected = cleaned.pollutionDetected,
                            lyricSource = lyricSource,
                            offsetMs = 0L,
                            title = rec.title,
                            artist = rec.artist,
                            updatedAtMs = wallClockMs(),
                        )
                    )
                }

                is LyricOutcome.TransientFailure, is LyricOutcome.Unsupported -> {
                    if (trackEpochSeq.get() != trackEpoch || callback.isNativePublisher(pkg)) return@execute
                    publishStatus(
                        currentStatus.copy(
                            resolutionState = if (existingDoc != null) EngineResolutionState.MATCHED else EngineResolutionState.TRANSIENT_FAILURE,
                            title = rec.title,
                            artist = rec.artist,
                            updatedAtMs = wallClockMs(),
                        )
                    )
                }
            }
        }
    }

    private fun fallbackToMetadataFetch(trackEpoch: Long, cleaned: CleanedMetadata) {
        val pkg = cleaned.packageName
        executor.execute {
            if (trackEpochSeq.get() != trackEpoch || callback.isNativePublisher(pkg)) return@execute
            val outcome = try {
                lyricFetcher.fetch(cleaned.identity) { trackEpochSeq.get() != trackEpoch }
            } catch (t: Throwable) {
                SlxLog.e(SlxLog.DIAG_TAG, "Unexpected error during metadata fallback for \"${cleaned.title}\"", t)
                LyricOutcome.TransientFailure(t)
            }
            if (trackEpochSeq.get() != trackEpoch || callback.isNativePublisher(pkg)) return@execute
            when (outcome) {
                is LyricOutcome.Success -> {
                    lastMatchedIdentity = cleaned.identity
                    lastMatchedDoc = outcome.doc
                    bluetoothAligner.reset(outcome.doc)
                    callback.onEngineLyricResolved(pkg, outcome.doc, 0L, EngineLyricSource.METADATA_ONLINE)
                    publishStatus(
                        EngineStatusSnapshot(
                            activePackage = pkg,
                            resolutionState = EngineResolutionState.MATCHED,
                            pollutionDetected = currentStatus.pollutionDetected || cleaned.pollutionDetected,
                            lyricSource = EngineLyricSource.METADATA_ONLINE,
                            offsetMs = 0L,
                            title = cleaned.title,
                            artist = cleaned.artist,
                            updatedAtMs = wallClockMs(),
                        )
                    )
                    if (settingsProvider().offsetCalibrationEnabled && settingsProvider().privilegedCaptureEnabled) {
                        scheduleOffsetCalibration(trackEpoch, pkg, cleaned, outcome.doc)
                    }
                }

                is LyricOutcome.NoLyrics -> {
                    val pureDoc = PureMusicDoc.create(
                        title = cleaned.title,
                        artist = cleaned.artist,
                        album = cleaned.album,
                        durationMs = cleaned.durationMs,
                        lyricId = cleaned.identity.stableId,
                    )
                    lastMatchedDoc = pureDoc
                    callback.onEngineLyricResolved(pkg, pureDoc, 0L, EngineLyricSource.METADATA_ONLINE)
                    publishStatus(
                        EngineStatusSnapshot(
                            activePackage = pkg,
                            resolutionState = EngineResolutionState.NO_LYRICS,
                            pollutionDetected = currentStatus.pollutionDetected || cleaned.pollutionDetected,
                            lyricSource = EngineLyricSource.METADATA_ONLINE,
                            offsetMs = 0L,
                            title = cleaned.title,
                            artist = cleaned.artist,
                            updatedAtMs = wallClockMs(),
                        )
                    )
                }

                is LyricOutcome.TransientFailure, is LyricOutcome.Unsupported -> {
                    publishStatus(
                        EngineStatusSnapshot(
                            activePackage = pkg,
                            resolutionState = EngineResolutionState.TRANSIENT_FAILURE,
                            pollutionDetected = currentStatus.pollutionDetected || cleaned.pollutionDetected,
                            lyricSource = EngineLyricSource.NONE,
                            offsetMs = 0L,
                            title = cleaned.title,
                            artist = cleaned.artist,
                            updatedAtMs = wallClockMs(),
                        )
                    )
                }
            }
        }
    }

    private fun scheduleOffsetCalibration(
        trackEpoch: Long,
        pkg: String,
        cleaned: CleanedMetadata,
        doc: LyricDoc,
    ) {
        audioExecutor.execute {
            if (trackEpochSeq.get() != trackEpoch || callback.isNativePublisher(pkg) || bluetoothOffsetLocked) return@execute
            // Wait briefly if playback is still buffering right after a track switch.
            var waited = 0
            while (!callback.isPlaying(pkg) && waited < 2_500) {
                if (trackEpochSeq.get() != trackEpoch || callback.isNativePublisher(pkg) || bluetoothOffsetLocked) return@execute
                try {
                    Thread.sleep(250L)
                } catch (_: InterruptedException) {
                    return@execute
                }
                waited += 250
            }
            if (trackEpochSeq.get() != trackEpoch || callback.isNativePublisher(pkg) || !callback.isPlaying(pkg) || bluetoothOffsetLocked) {
                return@execute
            }

            // Skip instrumental/credit intros without holding AudioRecord open: wait until playback
            // nears the earliest vocal/silence transition window in the lyric document.
            val currentPos = callback.currentPlaybackPositionMs(pkg).coerceAtLeast(0L)
            val targetWindowStart = EnvelopeOffsetEstimator.findCalibrationWindowStartMs(
                doc = doc,
                fromPosMs = currentPos,
                windowMs = 6_000L,
            )
            if (targetWindowStart != null && targetWindowStart > currentPos + 1_500L) {
                val maxWaitMs = (targetWindowStart - currentPos).coerceAtMost(MAX_INTRO_WAIT_MS)
                SlxLog.d(
                    SlxLog.DIAG_TAG,
                    "Deferring offset calibration capture during intro: pkg=$pkg pos=${currentPos}ms target=${targetWindowStart}ms",
                )
                var introWaited = 0L
                while (introWaited < maxWaitMs) {
                    if (trackEpochSeq.get() != trackEpoch || callback.isNativePublisher(pkg) || bluetoothOffsetLocked) {
                        return@execute
                    }
                    val livePos = callback.currentPlaybackPositionMs(pkg)
                    if (livePos >= targetWindowStart - 500L) break
                    try {
                        Thread.sleep(500L)
                    } catch (_: InterruptedException) {
                        return@execute
                    }
                    introWaited += 500L
                }
            }
            if (trackEpochSeq.get() != trackEpoch || callback.isNativePublisher(pkg) || !callback.isPlaying(pkg) || bluetoothOffsetLocked) {
                return@execute
            }

            val captureEpoch = captureEpochSeq.incrementAndGet()
            val settings = settingsProvider()
            val uid = callback.uidForPackage(pkg)
            val source = audioSourceFactory(uid)
            if (source == null) {
                SlxLog.d(SlxLog.DIAG_TAG, "Offset calibration skipped: audio capture unavailable for pkg=$pkg uid=$uid")
                return@execute
            }

            val useRecognition = settings.recognitionMode != RecognitionEngineMode.OFF
            val milestones = if (useRecognition) longArrayOf(3_500L, 6_000L) else longArrayOf(6_000L)
            val calController = ProgressiveCaptureController(windowMilestonesMs = milestones)
            activeCalibrationController = calController
            var calibrated = false

            try {
                calController.capture(
                    epoch = captureEpoch,
                    source = source,
                    playbackPositionProvider = { callback.currentPlaybackPositionMs(pkg) },
                ) { window ->
                    if (trackEpochSeq.get() != trackEpoch || captureEpochSeq.get() != captureEpoch || callback.isNativePublisher(pkg)) {
                        return@capture true
                    }

                    // Stage A: millisecond-accurate offset via live audio fingerprint recognition
                    if (useRecognition) {
                        val bundle = AudioFingerprintEngine.extract(
                            pcmMono = window.pcmMono,
                            sampleRate = window.sampleRate,
                            includeShazam = settings.recognitionMode != RecognitionEngineMode.NETEASE_AFP,
                            includeNeteaseAfp = settings.recognitionMode != RecognitionEngineMode.SHAZAM,
                        )
                        if (bundle != null) {
                            val req = RecognitionRequest(
                                pcmMono16k = window.pcmMono,
                                sampleRate = window.sampleRate,
                                bundle = bundle,
                                capturedPlaybackPositionMs = window.windowStartPlaybackPosMs,
                                captureStartWallMs = window.captureWallMs,
                                cacheKey = null,
                            )
                            val rec = recognitionOrchestrator.recognize(
                                mode = settings.recognitionMode,
                                request = req,
                                allowCache = false,
                            ) { trackEpochSeq.get() != trackEpoch || captureEpochSeq.get() != captureEpoch }
                            val matchOffset = rec?.matchOffsetMs
                            if (rec != null && matchOffset != null) {
                                val titleSim = LyricScorer.calculateTitleSimilarity(cleaned.title, rec.title)
                                SlxLog.d(
                                    SlxLog.DIAG_TAG,
                                    "Offset calibration recognition (${rec.providerName}): rec=\"${rec.title}\"" +
                                        " titleSim=$titleSim matchOffset=${matchOffset}ms" +
                                        " windowStart=${window.windowStartPlaybackPosMs}ms",
                                )
                                if (titleSim >= 0.65 || cleaned.title.isBlank()) {
                                    val rawOffset = matchOffset - window.windowStartPlaybackPosMs
                                    if (abs(rawOffset) < 250L) {
                                        calibrated = true
                                        return@capture true
                                    }
                                    if (abs(rawOffset) <= MAX_FINGERPRINT_CALIBRATION_OFFSET_MS) {
                                        val smoothed = offsetSmoother.update(rawOffset, highConfidence = true)
                                        if (smoothed != null && trackEpochSeq.get() == trackEpoch && !callback.isNativePublisher(pkg)) {
                                            calibrated = true
                                            callback.onEngineOffsetCalibrated(pkg, smoothed)
                                            publishStatus(currentStatus.copy(offsetMs = smoothed, updatedAtMs = wallClockMs()))
                                            return@capture true
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Stage B: strict vocal-band envelope 1D cross-correlation fallback on the longest window
                    if (window.stageIndex == milestones.lastIndex) {
                        val est = EnvelopeOffsetEstimator.estimate(
                            pcmMono = window.pcmMono,
                            sampleRate = window.sampleRate,
                            windowStartMs = window.windowStartPlaybackPosMs,
                            doc = doc,
                            maxShiftMs = EnvelopeOffsetEstimator.DEFAULT_MAX_SHIFT_MS,
                        )
                        SlxLog.d(
                            SlxLog.DIAG_TAG,
                            "Envelope offset estimate: accepted=${est.accepted} offsetMs=${est.offsetMs}" +
                                " corr=${"%.3f".format(est.peakCorrelation)} prom=${"%.2f".format(est.prominenceRatio)}" +
                                " windowStart=${window.windowStartPlaybackPosMs}ms",
                        )
                        if (est.accepted &&
                            abs(est.offsetMs) in MIN_ENVELOPE_CALIBRATION_OFFSET_MS..EnvelopeOffsetEstimator.DEFAULT_MAX_SHIFT_MS &&
                            trackEpochSeq.get() == trackEpoch &&
                            !callback.isNativePublisher(pkg)
                        ) {
                            val smoothed = offsetSmoother.update(est.offsetMs, highConfidence = false)
                            if (smoothed != null) {
                                calibrated = true
                                callback.onEngineOffsetCalibrated(pkg, smoothed)
                                publishStatus(currentStatus.copy(offsetMs = smoothed, updatedAtMs = wallClockMs()))
                            }
                        }
                        return@capture true
                    }
                    false
                }
            } finally {
                if (activeCalibrationController === calController) {
                    activeCalibrationController = null
                }
            }
            if (!calibrated) {
                SlxLog.d(SlxLog.DIAG_TAG, "Offset calibration finished without confident lock for pkg=$pkg")
            }
        }
    }

    private companion object {
        const val MAX_FINGERPRINT_CALIBRATION_OFFSET_MS = 12_000L
        const val MIN_ENVELOPE_CALIBRATION_OFFSET_MS = 300L
        const val MAX_INTRO_WAIT_MS = 45_000L
    }

    private fun publishStatus(snapshot: EngineStatusSnapshot) {
        currentStatus = snapshot
        callback.onStatusUpdated(snapshot)
    }
}
