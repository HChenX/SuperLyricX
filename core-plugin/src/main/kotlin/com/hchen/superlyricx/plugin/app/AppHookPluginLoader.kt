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

package com.hchen.superlyricx.plugin.app

import android.annotation.SuppressLint
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.util.Log
import com.hchen.superlyricx.plugin.api.AppHookContext
import com.hchen.superlyricx.plugin.api.AppHookPlugin
import com.hchen.superlyricx.plugin.api.AppPluginBridge
import com.hchen.superlyricx.plugin.api.CoreFetchQuery
import com.hchen.superlyricx.plugin.api.CoreFetchResult
import com.hchen.superlyricx.plugin.api.LyricFormatHint
import com.hchen.superlyricx.plugin.api.PluginConfig
import com.hchen.superlyricx.plugin.api.PluginDexKitProvider
import com.hchen.superlyricx.plugin.api.PluginHttpClient
import com.hchen.superlyricx.plugin.api.PluginLogger
import com.hchen.superlyricx.plugin.api.PluginLyricDoc
import com.hchen.superlyricx.plugin.api.PluginLyricParser
import com.hchen.superlyricx.plugin.api.SubmitOptions
import com.hchen.superlyricx.plugin.api.TimeoutPolicy
import com.hchen.superlyricx.plugin.api.TrackOverride
import com.hchen.superlyricx.plugin.api.TrackSnapshot
import com.hchen.superlyricx.plugin.bridge.AndroidPluginLogger
import com.hchen.superlyricx.plugin.bridge.KernelPluginLyricParser
import com.hchen.superlyricx.plugin.bridge.LazyDexKitProvider
import com.hchen.superlyricx.plugin.bridge.OkHttpPluginHttpClient
import com.hchen.superlyricx.plugin.bridge.PrefsPluginConfig
import com.hchen.superlyricx.plugin.fault.PluginCircuitBreaker
import com.hchen.superlyricx.plugin.format.InstalledPluginRecord
import com.hchen.superlyricx.plugin.ipc.PluginIpcProtocol
import com.hchen.superlyricx.plugin.ipc.PluginIpcProtocol.AppBridgeTx
import com.hchen.superlyricx.plugin.loader.SlxpClassLoaderFactory
import io.github.libxposed.api.XposedInterface
import java.io.File
import java.io.FileInputStream
import java.io.InputStream

/**
 * Loads enabled `APP_HOOK` / `HYBRID` `.slxp` plugins inside a targeted music app process.
 *
 * Fast-path guarantee: if no enabled hook plugin declares `packageName` in `targetPackages`,
 * returns immediately with zero file I/O and zero native library loads.
 */
object AppHookPluginLoader {
    private const val TAG = "SLX-AppHookLoader"
    private val circuitBreaker = PluginCircuitBreaker()

    @JvmStatic
    fun loadForPackage(
        xposed: XposedInterface,
        packageName: String,
        processName: String,
        appClassLoader: ClassLoader,
        applicationInfo: ApplicationInfo,
        hostClassLoader: ClassLoader,
        hostVersionCode: Int,
    ) {
        val registryPrefs: SharedPreferences = runCatching {
            xposed.getRemotePreferences(PluginIpcProtocol.PLUGIN_PREFS_NAME)
        }.getOrNull() ?: return

        val registryJson = registryPrefs.getString(PluginIpcProtocol.KEY_INSTALLED_REGISTRY_JSON, null)
        if (registryJson.isNullOrBlank()) return

        val matching = InstalledPluginRecord.decodeList(registryJson)
            .filter { record ->
                record.enabled &&
                    record.manifest.supportsAppHook &&
                    record.manifest.targetPackages.contains(packageName) &&
                    !record.manifest.appHookEntry.isNullOrBlank()
            }
            .sortedBy { it.priority }

        if (matching.isEmpty()) return

        val configPrefsSupplier = RemoteConfigPrefsSupplier(xposed)
        val httpClient = OkHttpPluginHttpClient()
        val logSink = XposedPluginLogSink(xposed)

        for (record in matching) {
            val id = record.manifest.id
            val entryClass = record.manifest.appHookEntry ?: continue
            if (circuitBreaker.isTripped(id)) {
                xposed.log(Log.WARN, TAG, "Skipping faulted APP_HOOK plugin $id in $packageName")
                continue
            }
            val remoteName = record.remoteFileName.ifBlank { InstalledPluginRecord.remoteFileNameFor(id) }
            try {
                val pfd: ParcelFileDescriptor = xposed.openRemoteFile(remoteName)
                val loaded = pfd.use { descriptor ->
                    FileInputStream(descriptor.fileDescriptor).use { fis ->
                        SlxpClassLoaderFactory.loadFromStream(fis, hostClassLoader)
                    }
                }
                val clazz = loaded.classLoader.loadClass(entryClass)
                val instance = clazz.getDeclaredConstructor().newInstance() as AppHookPlugin
                val config = PrefsPluginConfig(id, configPrefsSupplier, writable = false)
                val logger = AndroidPluginLogger(id, logSink)
                val dexCacheDir = applicationInfo.dataDir
                    ?.takeIf { it.isNotBlank() }
                    ?.let { File(it, "cache/slx_dexcache") }
                val dexKit = LazyDexKitProvider(id, cacheDir = dexCacheDir)
                val bridge = AppPluginBridgeClient(id)
                val ctx = LoadedAppHookContext(
                    pluginId = id,
                    hostVersionCode = hostVersionCode,
                    packageName = packageName,
                    processName = processName,
                    appClassLoader = appClassLoader,
                    applicationInfo = applicationInfo,
                    xposed = xposed,
                    dexKit = dexKit,
                    bridge = bridge,
                    http = httpClient,
                    parser = KernelPluginLyricParser,
                    config = config,
                    logger = logger,
                    assetOpener = loaded,
                )
                instance.onHookPackage(ctx)
                circuitBreaker.markLoaded(id)
                xposed.log(Log.INFO, TAG, "Loaded APP_HOOK plugin $id v${record.manifest.version} in $packageName")
            } catch (t: Throwable) {
                circuitBreaker.recordFailure(id, t)
                xposed.log(Log.ERROR, TAG, "Failed to load APP_HOOK plugin $id in $packageName", t)
            }
        }
    }

    /**
     * Explicit named classes instead of invokedynamic lambdas / anonymous objects so R8's
     * horizontal class merger never merges classes referencing compileOnly `XposedInterface`
     * (`HookEntrance` / `ModuleEntrance`) into normal app-process lambdas (e.g. `androidx.lifecycle`
     * or Compose).
     */
    private class RemoteConfigPrefsSupplier(
        private val xposed: XposedInterface,
    ) : () -> SharedPreferences? {
        override fun invoke(): SharedPreferences? =
            runCatching { xposed.getRemotePreferences(PluginIpcProtocol.PLUGIN_CONFIG_PREFS_NAME) }.getOrNull()
    }

    private class XposedPluginLogSink(
        private val xposed: XposedInterface,
    ) : (Int, String, Throwable?) -> Unit {
        override fun invoke(level: Int, msg: String, tr: Throwable?) {
            if (tr != null) xposed.log(level, TAG, msg, tr) else xposed.log(level, TAG, msg)
        }
    }

    private class LoadedAppHookContext(
        override val pluginId: String,
        override val hostVersionCode: Int,
        override val packageName: String,
        override val processName: String,
        override val appClassLoader: ClassLoader,
        override val applicationInfo: ApplicationInfo,
        override val xposed: XposedInterface,
        override val dexKit: PluginDexKitProvider,
        override val bridge: AppPluginBridge,
        override val http: PluginHttpClient,
        override val parser: PluginLyricParser,
        override val config: PluginConfig,
        override val logger: PluginLogger,
        private val assetOpener: SlxpClassLoaderFactory.LoadedSlxp,
    ) : AppHookContext {
        override fun openAsset(path: String): InputStream? = assetOpener.openAsset(path)
    }

    private class AppPluginBridgeClient(
        private val pluginId: String,
    ) : AppPluginBridge {

        @SuppressLint("PrivateApi")
        private fun getBridgeBinder(): IBinder? = try {
            val sm = Class.forName("android.os.ServiceManager")
            val getService = sm.getMethod("getService", String::class.java)
            getService.invoke(null, PluginIpcProtocol.PLUGIN_BRIDGE_SERVICE_NAME) as? IBinder
        } catch (_: Throwable) {
            null
        }

        override fun currentTrack(): TrackSnapshot? {
            val b = getBridgeBinder() ?: return null
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            return try {
                data.writeString(pluginId)
                if (!b.transact(AppBridgeTx.CURRENT_TRACK, data, reply, 0)) return null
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
            val b = getBridgeBinder() ?: return CoreFetchResult.Failure("plugin bridge unavailable")
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            return try {
                data.writeString(pluginId)
                data.writeString(query.toJsonString())
                if (!b.transact(AppBridgeTx.FETCH_CORE_ONLINE, data, reply, 0)) {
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
            val b = getBridgeBinder() ?: return false
            val docJson = doc.toJsonString()
            if (docJson.length > PluginIpcProtocol.MAX_IPC_JSON_BYTES) return false
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            return try {
                data.writeString(pluginId)
                data.writeString(packageName)
                data.writeString(docJson)
                data.writeString(options.toJsonString())
                if (!b.transact(AppBridgeTx.SUBMIT_LYRIC, data, reply, 0)) return false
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
            val b = getBridgeBinder() ?: return false
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            return try {
                data.writeString(pluginId)
                data.writeString(packageName)
                data.writeString(title)
                data.writeString(artist)
                data.writeLong(durationMs)
                data.writeString(placeholderText)
                if (!b.transact(AppBridgeTx.SUBMIT_PURE_MUSIC, data, reply, 0)) return false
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
            val b = getBridgeBinder() ?: return
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeString(pluginId)
                data.writeString(packageName)
                data.writeLong(offsetMs)
                b.transact(AppBridgeTx.SUBMIT_OFFSET, data, reply, 0)
                reply.readException()
            } catch (_: Throwable) {
            } finally {
                data.recycle()
                reply.recycle()
            }
        }

        override fun withdrawLyric(packageName: String) {
            val b = getBridgeBinder() ?: return
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeString(pluginId)
                data.writeString(packageName)
                b.transact(AppBridgeTx.WITHDRAW_LYRIC, data, reply, 0)
                reply.readException()
            } catch (_: Throwable) {
            } finally {
                data.recycle()
                reply.recycle()
            }
        }

        override fun holdTrack(
            packageName: String,
            timeoutMs: Long,
            timeoutPolicy: TimeoutPolicy,
        ): Boolean {
            val b = getBridgeBinder() ?: return false
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            return try {
                data.writeString(pluginId)
                data.writeString(packageName)
                data.writeLong(timeoutMs.coerceIn(300L, 30_000L))
                data.writeString(timeoutPolicy.name)
                if (!b.transact(AppBridgeTx.HOLD_TRACK, data, reply, 0)) return false
                reply.readException()
                reply.readInt() == 1
            } catch (_: Throwable) {
                false
            } finally {
                data.recycle()
                reply.recycle()
            }
        }

        override fun releaseToCore(packageName: String, overrideTrack: TrackOverride?): Boolean {
            val b = getBridgeBinder() ?: return false
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            return try {
                data.writeString(pluginId)
                data.writeString(packageName)
                data.writeString(overrideTrack?.toJsonString())
                if (!b.transact(AppBridgeTx.RELEASE_TO_CORE, data, reply, 0)) return false
                reply.readException()
                reply.readInt() == 1
            } catch (_: Throwable) {
                false
            } finally {
                data.recycle()
                reply.recycle()
            }
        }

        override fun setAutoHoldPolicy(
            packageName: String,
            enabled: Boolean,
            timeoutMs: Long,
            timeoutPolicy: TimeoutPolicy,
        ): Boolean {
            val b = getBridgeBinder() ?: return false
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            return try {
                data.writeString(pluginId)
                data.writeString(packageName)
                data.writeInt(if (enabled) 1 else 0)
                data.writeLong(timeoutMs.coerceIn(300L, 30_000L))
                data.writeString(timeoutPolicy.name)
                if (!b.transact(AppBridgeTx.SET_AUTO_HOLD_POLICY, data, reply, 0)) return false
                reply.readException()
                reply.readInt() == 1
            } catch (_: Throwable) {
                false
            } finally {
                data.recycle()
                reply.recycle()
            }
        }

        override fun sendToResolver(
            packageName: String,
            action: String,
            payload: String,
        ): Boolean {
            if (action.isBlank() || payload.length > PluginIpcProtocol.MAX_IPC_JSON_BYTES) return false
            val b = getBridgeBinder() ?: return false
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            return try {
                data.writeString(pluginId)
                data.writeString(packageName)
                data.writeString(action)
                data.writeString(payload)
                if (!b.transact(AppBridgeTx.SEND_TO_RESOLVER, data, reply, 0)) return false
                reply.readException()
                reply.readInt() == 1
            } catch (_: Throwable) {
                false
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
    }
}
