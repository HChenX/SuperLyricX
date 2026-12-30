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

package com.hchen.superlyricx.plugin.host

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.Process
import android.util.Log
import com.hchen.superlyricx.network.cache.LyricCacheStore
import com.hchen.superlyricx.plugin.api.CoreEngineFacade
import com.hchen.superlyricx.plugin.api.CoreFetchQuery
import com.hchen.superlyricx.plugin.api.CoreFetchResult
import com.hchen.superlyricx.plugin.api.LyricFormatHint
import com.hchen.superlyricx.plugin.api.LyricResolverPlugin
import com.hchen.superlyricx.plugin.api.PluginCache
import com.hchen.superlyricx.plugin.api.PluginConfig
import com.hchen.superlyricx.plugin.api.PluginHttpClient
import com.hchen.superlyricx.plugin.api.PluginLogger
import com.hchen.superlyricx.plugin.api.PluginLyricDoc
import com.hchen.superlyricx.plugin.api.PluginLyricParser
import com.hchen.superlyricx.plugin.api.ResolveResult
import com.hchen.superlyricx.plugin.api.ResolverPluginContext
import com.hchen.superlyricx.plugin.api.SubmitOptions
import com.hchen.superlyricx.plugin.api.TrackResolveContext
import com.hchen.superlyricx.plugin.api.TrackSnapshot
import com.hchen.superlyricx.plugin.bridge.AndroidPluginLogger
import com.hchen.superlyricx.plugin.bridge.KernelPluginLyricParser
import com.hchen.superlyricx.plugin.bridge.LyricStorePluginCache
import com.hchen.superlyricx.plugin.bridge.OkHttpPluginHttpClient
import com.hchen.superlyricx.plugin.bridge.PrefsPluginConfig
import com.hchen.superlyricx.plugin.fault.PluginCircuitBreaker
import com.hchen.superlyricx.plugin.fault.PluginRuntimeState
import com.hchen.superlyricx.plugin.format.InstalledPluginRecord
import com.hchen.superlyricx.plugin.format.SlxpArchiveValidator
import com.hchen.superlyricx.plugin.ipc.PluginIpcProtocol
import com.hchen.superlyricx.plugin.ipc.PluginIpcProtocol.CoreCallbackTx
import com.hchen.superlyricx.plugin.ipc.PluginIpcProtocol.HostServiceTx
import com.hchen.superlyricx.plugin.loader.SlxpClassLoaderFactory
import java.io.File
import java.io.InputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Isolated plugin host service executing in `com.hchen.superlyricx:plugin`.
 *
 * Security & fault-isolation guarantees:
 * - Only `system_server` (UID 1000) and `com.hchen.superlyricx` (own UID) may bind or transact.
 * - Any plugin crash / OOM / exception is strictly isolated from `system_server`.
 * - Each plugin call is time-bounded and guarded by [PluginCircuitBreaker].
 * - Plugins never publish directly to SuperLyricApi; they only submit results/decisions back
 *   to `system_server` via the authenticated core callback Binder.
 */
class PluginHostService : Service() {

    private data class LoadedResolverEntry(
        val record: InstalledPluginRecord,
        val instance: LyricResolverPlugin,
        val loadedSlxp: SlxpClassLoaderFactory.LoadedSlxp,
        val config: PluginConfig,
        val cache: PluginCache,
        val logger: PluginLogger,
    )

    private val httpClient: PluginHttpClient = OkHttpPluginHttpClient()
    private val cacheStore: LyricCacheStore by lazy { LyricCacheStore(cacheDir) }
    private val circuitBreaker = PluginCircuitBreaker()
    private val loadedResolvers = CopyOnWriteArrayList<LoadedResolverEntry>()
    private val resolveExecutor: ExecutorService = Executors.newCachedThreadPool { r ->
        Thread(r, "SLX-PluginResolve").apply { isDaemon = true }
    }

    @Volatile
    private var latestCoreCallback: IBinder? = null

    private val binder = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (!isAuthorizedCaller()) {
                Log.w(TAG, "Rejected unauthorized caller uid=${Binder.getCallingUid()}")
                return false
            }
            return when (code) {
                HostServiceTx.PING -> {
                    reply?.writeNoException()
                    reply?.writeInt(1)
                    true
                }

                HostServiceTx.RELOAD_PLUGINS -> {
                    val registryJson = data.readString()
                    val hostVersionCode = data.readInt()
                    reloadResolvers(registryJson, hostVersionCode)
                    reply?.writeNoException()
                    reply?.writeInt(loadedResolvers.size)
                    true
                }

                HostServiceTx.RESOLVE_TRACK -> {
                    val trackEpoch = data.readLong()
                    val trackJson = data.readString()
                    val callbackBinder = data.readStrongBinder()
                    if (callbackBinder != null) latestCoreCallback = callbackBinder
                    val outcome = handleResolveTrack(trackEpoch, trackJson, callbackBinder)
                    reply?.writeNoException()
                    reply?.writeString(outcome.result.toJsonString())
                    reply?.writeString(outcome.winningPluginId)
                    reply?.writeString(outcome.winningPluginName)
                    true
                }

                HostServiceTx.NOTIFY_PLAYBACK -> {
                    val trackJson = data.readString()
                    val snapshot = TrackSnapshot.fromJsonString(trackJson)
                    if (snapshot != null) {
                        notifyPlaybackAsync(snapshot)
                    }
                    true
                }

                HostServiceTx.GET_RUNTIME_STATES -> {
                    reply?.writeNoException()
                    reply?.writeString(PluginRuntimeState.encodeList(circuitBreaker.snapshot()))
                    true
                }

                HostServiceTx.DISPATCH_APP_HOOK_MESSAGE -> {
                    val pluginId = data.readString().orEmpty()
                    val pkg = data.readString().orEmpty()
                    val action = data.readString().orEmpty()
                    val payload = data.readString().orEmpty()
                    val callbackBinder = data.readStrongBinder()
                    if (callbackBinder != null) latestCoreCallback = callbackBinder
                    val accepted = dispatchAppHookMessageAsync(pluginId, pkg, action, payload)
                    reply?.writeNoException()
                    reply?.writeInt(if (accepted) 1 else 0)
                    true
                }

                else -> super.onTransact(code, data, reply, flags)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        val prefs = getSharedPreferences(PluginIpcProtocol.PLUGIN_PREFS_NAME, Context.MODE_PRIVATE)
        val registryJson = prefs.getString(PluginIpcProtocol.KEY_INSTALLED_REGISTRY_JSON, null)
        reloadResolvers(registryJson, resolveHostVersionCode())
    }

    override fun onBind(intent: Intent?): IBinder? {
        if (!isAuthorizedCaller()) {
            Log.w(TAG, "Blocked bind attempt from uid=${Binder.getCallingUid()}")
            return null
        }
        return binder
    }

    override fun onDestroy() {
        unloadAll()
        resolveExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun isAuthorizedCaller(): Boolean {
        val uid = Binder.getCallingUid()
        return uid == Process.SYSTEM_UID || uid == Process.myUid()
    }

    @Synchronized
    private fun unloadAll() {
        for (entry in loadedResolvers) {
            try {
                entry.instance.onUnload()
            } catch (_: Throwable) {
            }
        }
        loadedResolvers.clear()
    }

    @Synchronized
    private fun reloadResolvers(registryJson: String?, hostVersionCode: Int) {
        unloadAll()
        circuitBreaker.clear()

        val effectiveJson = registryJson ?: getSharedPreferences(
            PluginIpcProtocol.PLUGIN_PREFS_NAME,
            Context.MODE_PRIVATE,
        ).getString(PluginIpcProtocol.KEY_INSTALLED_REGISTRY_JSON, null)

        val records = InstalledPluginRecord.decodeList(effectiveJson)
            .filter { it.enabled && it.manifest.supportsResolver }
            .sortedBy { it.priority }

        val configPrefs = {
            getSharedPreferences(PluginIpcProtocol.PLUGIN_CONFIG_PREFS_NAME, Context.MODE_PRIVATE)
        }

        for (record in records) {
            val id = record.manifest.id
            val entryClass = record.manifest.resolverEntry ?: continue
            val slxpFile = File(record.localFilePath)
            if (!slxpFile.isFile) {
                circuitBreaker.recordFailureMessage(id, "Missing local .slxp file")
                continue
            }
            val validation = SlxpArchiveValidator.validateFile(
                file = slxpFile,
                hostVersionCode = hostVersionCode,
                expectedSha256 = record.sha256.takeIf { it.isNotBlank() },
            )
            if (validation is SlxpArchiveValidator.ValidationResult.Invalid) {
                circuitBreaker.recordFailureMessage(id, validation.reason)
                continue
            }
            try {
                val loaded = SlxpClassLoaderFactory.loadFromFile(slxpFile, classLoader)
                val clazz = loaded.classLoader.loadClass(entryClass)
                val instance = clazz.getDeclaredConstructor().newInstance() as LyricResolverPlugin
                val config = PrefsPluginConfig(id, configPrefs, writable = true)
                val cache = LyricStorePluginCache(id, cacheStore)
                val logger = AndroidPluginLogger(id)
                val facade = RemoteCoreEngineFacade(id) { latestCoreCallback }
                val ctx = object : ResolverPluginContext {
                    override val pluginId: String = id
                    override val hostVersionCode: Int = hostVersionCode
                    override val http: PluginHttpClient = httpClient
                    override val parser: PluginLyricParser = KernelPluginLyricParser
                    override val config: PluginConfig = config
                    override val cache: PluginCache = cache
                    override val logger: PluginLogger = logger
                    override val core: CoreEngineFacade = facade
                    override fun openAsset(path: String): InputStream? = loaded.openAsset(path)
                }
                instance.onLoad(ctx)
                loadedResolvers.add(
                    LoadedResolverEntry(
                        record = record,
                        instance = instance,
                        loadedSlxp = loaded,
                        config = config,
                        cache = cache,
                        logger = logger,
                    )
                )
                circuitBreaker.markLoaded(id)
                Log.i(TAG, "Loaded resolver plugin: $id v${record.manifest.version}")
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to load resolver plugin $id", t)
                circuitBreaker.recordFailure(id, t)
            }
        }
    }

    private data class ChainResolutionOutcome(
        val result: ResolveResult,
        val winningPluginId: String,
        val winningPluginName: String,
    )

    private fun handleResolveTrack(
        trackEpoch: Long,
        trackJson: String?,
        callbackBinder: IBinder?,
    ): ChainResolutionOutcome {
        var currentTrack = TrackSnapshot.fromJsonString(trackJson)
            ?: return ChainResolutionOutcome(ResolveResult.Proceed(), "", "")

        var accumulatedOverride: com.hchen.superlyricx.plugin.api.TrackOverride? = null

        for (entry in loadedResolvers) {
            val id = entry.record.manifest.id
            if (circuitBreaker.isTripped(id)) continue
            if (!entry.record.manifest.matchesPackage(currentTrack.packageName)) continue

            val facade = RemoteCoreEngineFacade(id) { callbackBinder ?: latestCoreCallback }
            val resolveCtx = object : TrackResolveContext {
                override val track: TrackSnapshot = currentTrack
                override val trackEpoch: Long = trackEpoch
                override val isCancelled: Boolean = false
                override val core: CoreEngineFacade = facade
                override val http: PluginHttpClient = httpClient
                override val parser: PluginLyricParser = KernelPluginLyricParser
                override val config: PluginConfig = entry.config
                override val cache: PluginCache = entry.cache
                override val logger: PluginLogger = entry.logger
            }

            val future = resolveExecutor.submit<ResolveResult> {
                entry.instance.resolve(resolveCtx)
            }
            val result: ResolveResult = try {
                val r = future.get(PER_PLUGIN_TIMEOUT_MS, TimeUnit.MILLISECONDS) ?: ResolveResult.Proceed()
                circuitBreaker.recordSuccess(id)
                r
            } catch (e: TimeoutException) {
                future.cancel(true)
                Log.w(TAG, "Resolver plugin $id timed out after ${PER_PLUGIN_TIMEOUT_MS}ms")
                circuitBreaker.recordFailure(id, e)
                ResolveResult.Proceed()
            } catch (t: Throwable) {
                Log.e(TAG, "Resolver plugin $id threw during resolve()", t)
                circuitBreaker.recordFailure(id, t.cause ?: t)
                ResolveResult.Proceed()
            }

            when (result) {
                is ResolveResult.Handled,
                is ResolveResult.ExplicitNoLyrics,
                is ResolveResult.Hold -> {
                    return ChainResolutionOutcome(
                        result = result,
                        winningPluginId = id,
                        winningPluginName = entry.record.manifest.name,
                    )
                }

                is ResolveResult.Proceed -> {
                    val ov = result.overrideTrack
                    if (ov != null) {
                        accumulatedOverride = ov
                        currentTrack = currentTrack.copy(
                            title = ov.title ?: currentTrack.title,
                            artist = ov.artist ?: currentTrack.artist,
                            album = ov.album ?: currentTrack.album,
                            durationMs = ov.durationMs ?: currentTrack.durationMs,
                        )
                    }
                }
            }
        }

        return ChainResolutionOutcome(
            result = ResolveResult.Proceed(accumulatedOverride),
            winningPluginId = "",
            winningPluginName = "",
        )
    }

    private fun notifyPlaybackAsync(snapshot: TrackSnapshot) {
        for (entry in loadedResolvers) {
            val id = entry.record.manifest.id
            if (circuitBreaker.isTripped(id)) continue
            if (!entry.record.manifest.matchesPackage(snapshot.packageName)) continue
            resolveExecutor.execute {
                try {
                    entry.instance.onPlaybackStateChanged(snapshot)
                } catch (t: Throwable) {
                    circuitBreaker.recordFailure(id, t)
                }
            }
        }
    }

    private fun dispatchAppHookMessageAsync(
        pluginId: String,
        packageName: String,
        action: String,
        payload: String,
    ): Boolean {
        if (pluginId.isBlank() || action.isBlank()) return false
        if (circuitBreaker.isTripped(pluginId)) return false
        val entry = loadedResolvers.firstOrNull {
            it.record.manifest.id == pluginId &&
                it.record.manifest.supportsAppHook &&
                it.record.manifest.supportsResolver &&
                it.record.manifest.matchesPackage(packageName)
        } ?: return false
        resolveExecutor.execute {
            try {
                entry.instance.onAppHookMessage(packageName, action, payload)
            } catch (t: Throwable) {
                circuitBreaker.recordFailure(pluginId, t)
                Log.w(TAG, "HYBRID plugin $pluginId threw in onAppHookMessage($action)", t)
            }
        }
        return true
    }

    private fun resolveHostVersionCode(): Int = runCatching {
        val info = packageManager.getPackageInfo(packageName, 0)
        info.longVersionCode.toInt()
    }.getOrDefault(100)

    private class RemoteCoreEngineFacade(
        private val pluginId: String,
        private val binderProvider: () -> IBinder?,
    ) : CoreEngineFacade {
        override fun currentTrack(): TrackSnapshot? {
            val b = binderProvider() ?: return null
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            return try {
                if (!b.transact(CoreCallbackTx.CURRENT_TRACK, data, reply, 0)) return null
                reply.readException()
                TrackSnapshot.fromJsonString(reply.readString())
            } catch (_: Throwable) {
                null
            } finally {
                data.recycle()
                reply.recycle()
            }
        }

        override fun fetchOnlineLyrics(query: CoreFetchQuery): CoreFetchResult {
            val b = binderProvider() ?: return CoreFetchResult.Failure("core bridge unavailable")
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            return try {
                data.writeString(pluginId)
                data.writeString(query.toJsonString())
                if (!b.transact(CoreCallbackTx.FETCH_CORE_ONLINE, data, reply, 0)) {
                    return CoreFetchResult.Failure("transaction failed")
                }
                reply.readException()
                CoreFetchResult.fromJsonString(reply.readString())
            } catch (t: Throwable) {
                CoreFetchResult.Failure(t.message ?: t.javaClass.simpleName)
            } finally {
                data.recycle()
                reply.recycle()
            }
        }

        override fun submitLyric(packageName: String, doc: PluginLyricDoc, options: SubmitOptions): Boolean {
            val b = binderProvider() ?: return false
            val docJson = doc.toJsonString()
            if (docJson.length > PluginIpcProtocol.MAX_IPC_JSON_BYTES) return false
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            return try {
                data.writeString(pluginId)
                data.writeString(packageName)
                data.writeString(docJson)
                data.writeString(options.toJsonString())
                if (!b.transact(CoreCallbackTx.SUBMIT_LYRIC, data, reply, 0)) return false
                reply.readException()
                reply.readInt() == 1
            } catch (_: Throwable) {
                false
            } finally {
                data.recycle()
                reply.recycle()
            }
        }

        override fun submitRawLyric(
            packageName: String,
            rawText: String,
            format: LyricFormatHint,
            meta: TrackSnapshot,
            options: SubmitOptions,
        ): Boolean {
            val parsed = KernelPluginLyricParser.parse(
                rawText = rawText,
                format = format,
                title = meta.title,
                artist = meta.artist,
                album = meta.album,
                durationMs = meta.durationMs,
            ) ?: return false
            return submitLyric(packageName, parsed, options)
        }

        override fun submitPureMusic(
            packageName: String,
            title: String,
            artist: String,
            durationMs: Long,
            placeholderText: String?,
        ): Boolean {
            val b = binderProvider() ?: return false
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            return try {
                data.writeString(pluginId)
                data.writeString(packageName)
                data.writeString(title)
                data.writeString(artist)
                data.writeLong(durationMs)
                data.writeString(placeholderText)
                if (!b.transact(CoreCallbackTx.SUBMIT_PURE_MUSIC, data, reply, 0)) return false
                reply.readException()
                reply.readInt() == 1
            } catch (_: Throwable) {
                false
            } finally {
                data.recycle()
                reply.recycle()
            }
        }

        override fun submitOffset(packageName: String, offsetMs: Long) {
            val b = binderProvider() ?: return
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeString(pluginId)
                data.writeString(packageName)
                data.writeLong(offsetMs)
                b.transact(CoreCallbackTx.SUBMIT_OFFSET, data, reply, 0)
                reply.readException()
            } catch (_: Throwable) {
            } finally {
                data.recycle()
                reply.recycle()
            }
        }

        override fun withdrawLyric(packageName: String) {
            val b = binderProvider() ?: return
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeString(pluginId)
                data.writeString(packageName)
                b.transact(CoreCallbackTx.WITHDRAW_LYRIC, data, reply, 0)
                reply.readException()
            } catch (_: Throwable) {
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
    }

    companion object {
        private const val TAG = "SLX-PluginHost"
        private const val PER_PLUGIN_TIMEOUT_MS = 8_000L
    }
}
