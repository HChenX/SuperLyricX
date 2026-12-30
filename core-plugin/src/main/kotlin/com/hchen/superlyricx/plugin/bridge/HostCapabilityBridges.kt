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

package com.hchen.superlyricx.plugin.bridge

import android.content.SharedPreferences
import android.util.Log
import com.hchen.superlyricx.kernel.merge.SidecarChannel
import com.hchen.superlyricx.kernel.merge.TimeText
import com.hchen.superlyricx.kernel.merge.TranslationMerger
import com.hchen.superlyricx.kernel.model.LyricDoc
import com.hchen.superlyricx.kernel.model.LyricLine
import com.hchen.superlyricx.kernel.model.LyricWord
import com.hchen.superlyricx.kernel.pipeline.LyricFormat
import com.hchen.superlyricx.kernel.pipeline.LyricPipeline
import com.hchen.superlyricx.kernel.pipeline.LyricRequest
import com.hchen.superlyricx.network.cache.LyricCacheStore
import com.hchen.superlyricx.network.http.HttpClients
import com.hchen.superlyricx.network.http.readBytesBounded
import com.hchen.superlyricx.plugin.api.LyricFormatHint
import com.hchen.superlyricx.plugin.api.PluginCache
import com.hchen.superlyricx.plugin.api.PluginConfig
import com.hchen.superlyricx.plugin.api.PluginDexCache
import com.hchen.superlyricx.plugin.api.PluginDexKitProvider
import com.hchen.superlyricx.plugin.api.PluginHttpClient
import com.hchen.superlyricx.plugin.api.PluginHttpRequest
import com.hchen.superlyricx.plugin.api.PluginHttpResponse
import com.hchen.superlyricx.plugin.api.PluginLogger
import com.hchen.superlyricx.plugin.api.PluginLyricDoc
import com.hchen.superlyricx.plugin.api.PluginLyricLine
import com.hchen.superlyricx.plugin.api.PluginLyricParser
import com.hchen.superlyricx.plugin.api.PluginLyricWord
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.luckypray.dexkit.DexKitBridge
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.Properties
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

object PluginDocConverter {
    @JvmStatic
    fun toKernel(doc: PluginLyricDoc): LyricDoc = LyricDoc(
        lines = doc.lines.map { line ->
            LyricLine(
                startMs = line.startMs,
                endMs = line.endMs,
                text = line.text,
                translation = line.translation,
                phonetic = line.phonetic,
                words = line.words.map { w -> LyricWord(w.text, w.startMs, w.endMs) },
            )
        },
        title = doc.title,
        artist = doc.artist,
        album = doc.album,
        durationMs = doc.durationMs,
        lyricId = doc.lyricId,
    )

    @JvmStatic
    fun fromKernel(doc: LyricDoc): PluginLyricDoc = PluginLyricDoc(
        lines = doc.lines.map { line ->
            PluginLyricLine(
                startMs = line.startMs,
                endMs = line.endMs,
                text = line.text,
                translation = line.translation,
                phonetic = line.phonetic,
                words = line.words.map { w -> PluginLyricWord(w.text, w.startMs, w.endMs) },
            )
        },
        title = doc.title,
        artist = doc.artist,
        album = doc.album,
        durationMs = doc.durationMs,
        lyricId = doc.lyricId,
    )
}

class OkHttpPluginHttpClient(
    private val baseClient: OkHttpClient = HttpClients.standard,
) : PluginHttpClient {
    override fun execute(request: PluginHttpRequest): PluginHttpResponse {
        val timeout = request.timeoutMs.coerceIn(1_000L, 30_000L)
        val client = if (timeout == 12_000L) {
            baseClient
        } else {
            baseClient.newBuilder()
                .callTimeout(timeout, TimeUnit.MILLISECONDS)
                .readTimeout(timeout, TimeUnit.MILLISECONDS)
                .build()
        }
        val builder = Request.Builder().url(request.url)
        for ((k, v) in request.headers) {
            builder.header(k, v)
        }
        val method = request.method.uppercase()
        val body = request.body?.toRequestBody(request.contentType?.toMediaTypeOrNull())
        if (method == "GET" || method == "HEAD") {
            builder.method(method, null)
        } else {
            builder.method(method, body ?: ByteArray(0).toRequestBody(null))
        }
        client.newCall(builder.build()).execute().use { resp ->
            val bytes = resp.body.readBytesBounded(MAX_PLUGIN_HTTP_BYTES)
            val respHeaders = LinkedHashMap<String, String>()
            for (name in resp.headers.names()) {
                respHeaders[name] = resp.headers[name].orEmpty()
            }
            return PluginHttpResponse(
                code = resp.code,
                headers = respHeaders,
                bodyBytes = bytes,
            )
        }
    }

    companion object {
        private const val MAX_PLUGIN_HTTP_BYTES = 8 * 1024 * 1024
    }
}

object KernelPluginLyricParser : PluginLyricParser {
    override fun parse(
        rawText: String,
        format: LyricFormatHint,
        title: String,
        artist: String,
        album: String,
        durationMs: Long,
        lyricId: String?,
    ): PluginLyricDoc? {
        if (rawText.isBlank()) return null
        if (format == LyricFormatHint.PLAIN) {
            val lines = rawText.lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .toList()
            if (lines.isEmpty()) return null
            val step = if (durationMs > 0L) (durationMs / lines.size).coerceAtLeast(1_500L) else 3_000L
            return PluginLyricDoc(
                lines = lines.mapIndexed { idx, text ->
                    PluginLyricLine(
                        startMs = idx * step,
                        endMs = (idx + 1) * step,
                        text = text,
                    )
                },
                title = title,
                artist = artist,
                album = album,
                durationMs = durationMs,
                lyricId = lyricId,
            )
        }
        val parsed = runCatching {
            LyricPipeline.parse(
                LyricRequest(
                    format = mapFormat(format),
                    text = rawText,
                    title = title,
                    artist = artist,
                    album = album,
                    durationMs = durationMs,
                    lyricId = lyricId,
                )
            )
        }.getOrNull() ?: return null
        return PluginDocConverter.fromKernel(parsed)
    }

    override fun parseBytes(
        rawBytes: ByteArray,
        format: LyricFormatHint,
        title: String,
        artist: String,
        album: String,
        durationMs: Long,
        lyricId: String?,
    ): PluginLyricDoc? {
        if (rawBytes.isEmpty()) return null
        val parsed = runCatching {
            LyricPipeline.parse(
                LyricRequest(
                    format = mapFormat(format),
                    bytes = rawBytes,
                    title = title,
                    artist = artist,
                    album = album,
                    durationMs = durationMs,
                    lyricId = lyricId,
                )
            )
        }.getOrNull() ?: return null
        return PluginDocConverter.fromKernel(parsed)
    }

    override fun mergeTranslation(
        primary: PluginLyricDoc,
        translation: PluginLyricDoc,
    ): PluginLyricDoc {
        if (primary.isEmpty || translation.isEmpty) return primary
        val primaryKernel = PluginDocConverter.toKernel(primary)
        val entries = translation.lines.map { TimeText(it.startMs, it.text) }
        val merged = TranslationMerger.attach(primaryKernel, entries, SidecarChannel.TRANSLATION)
        return PluginDocConverter.fromKernel(merged)
    }

    private fun mapFormat(hint: LyricFormatHint): LyricFormat = when (hint) {
        LyricFormatHint.QRC -> LyricFormat.QRC
        LyricFormatHint.KRC -> LyricFormat.KRC
        LyricFormatHint.TTML -> LyricFormat.TTML
        LyricFormatHint.LRC, LyricFormatHint.YRC, LyricFormatHint.VTT -> LyricFormat.GENERAL
        LyricFormatHint.AUTO, LyricFormatHint.PLAIN -> LyricFormat.AUTO
    }
}

/**
 * Lazily loads `libdexkit.so` on first [open] call so apps & plugins not using DexKit pay zero cost.
 */
class LazyDexKitProvider(
    private val pluginId: String,
    private val cachePrefsSupplier: () -> SharedPreferences? = { null },
    private val cacheDir: File? = null,
) : PluginDexKitProvider {

    override fun isAvailable(): Boolean = ensureLoaded()

    override fun open(apkPath: String): DexKitBridge {
        if (!ensureLoaded()) {
            throw IOException("DexKit native library could not be loaded")
        }
        return DexKitBridge.create(apkPath)
    }

    override fun cacheFor(packageName: String, versionCode: Long): PluginDexCache {
        if (cacheDir != null) {
            return FilePluginDexCache(
                cacheDir = cacheDir,
                pluginId = pluginId,
                packageName = packageName,
                versionCode = versionCode,
            )
        }
        return PrefsPluginDexCache(
            prefsSupplier = cachePrefsSupplier,
            prefix = "dex_${pluginId}_${packageName}_${versionCode}_",
            namespacePrefix = "dex_${pluginId}_${packageName}_",
            versionKey = "dexver_${pluginId}_${packageName}",
            versionCode = versionCode,
        )
    }

    companion object {
        private val attempted = AtomicBoolean(false)

        @Volatile
        private var loaded = false

        private fun ensureLoaded(): Boolean {
            if (loaded) return true
            if (attempted.compareAndSet(false, true)) {
                loaded = runCatching {
                    System.loadLibrary("dexkit")
                    true
                }.getOrDefault(false)
            }
            return loaded
        }
    }
}

private class PrefsPluginDexCache(
    private val prefsSupplier: () -> SharedPreferences?,
    private val prefix: String,
    private val namespacePrefix: String,
    private val versionKey: String,
    private val versionCode: Long,
) : PluginDexCache {

    private fun ensureVersionFresh(prefs: SharedPreferences) {
        val stored = prefs.getLong(versionKey, -1L)
        if (stored == versionCode) return
        val editor = prefs.edit()
        for (k in prefs.all.keys) {
            if (k.startsWith(namespacePrefix)) editor.remove(k)
        }
        editor.putLong(versionKey, versionCode).apply()
    }

    override fun getString(key: String): String? {
        val prefs = prefsSupplier() ?: return null
        ensureVersionFresh(prefs)
        return prefs.getString(prefix + key, null)
    }

    override fun putString(key: String, value: String) {
        val prefs = prefsSupplier() ?: return
        ensureVersionFresh(prefs)
        prefs.edit().putString(prefix + key, value).apply()
    }

    override fun remove(key: String) {
        val prefs = prefsSupplier() ?: return
        prefs.edit().remove(prefix + key).apply()
    }

    override fun clear() {
        val prefs = prefsSupplier() ?: return
        val editor = prefs.edit()
        for (k in prefs.all.keys) {
            if (k.startsWith(namespacePrefix)) editor.remove(k)
        }
        editor.apply()
    }
}

/**
 * File-backed [PluginDexCache] used inside target app processes where Xposed remote preferences
 * are read-only and `Context` may not be initialized yet during `handlePackageReady`.
 * Automatically clears cached entries whenever `versionCode` changes.
 */
class FilePluginDexCache(
    private val cacheDir: File,
    pluginId: String,
    packageName: String,
    private val versionCode: Long,
) : PluginDexCache {
    private val lock = Any()
    private val safeName = "${pluginId}_${packageName}".replace(Regex("[^a-zA-Z0-9._-]"), "_")
    private val storeFile = File(cacheDir, "dexcache_$safeName.properties")

    private fun loadLocked(): Properties {
        val props = Properties()
        if (storeFile.isFile) {
            try {
                FileInputStream(storeFile).use { props.load(it) }
            } catch (_: Throwable) {
            }
        }
        val storedVersion = props.getProperty(KEY_VERSION)?.toLongOrNull()
        if (storedVersion != versionCode) {
            props.clear()
            props.setProperty(KEY_VERSION, versionCode.toString())
        }
        return props
    }

    private fun saveLocked(props: Properties) {
        try {
            if (!cacheDir.isDirectory) cacheDir.mkdirs()
            val tmp = File(cacheDir, "${storeFile.name}.tmp")
            FileOutputStream(tmp).use { props.store(it, "SuperLyricX DexKit cache") }
            if (!tmp.renameTo(storeFile)) {
                tmp.copyTo(storeFile, overwrite = true)
                tmp.delete()
            }
        } catch (_: Throwable) {
        }
    }

    override fun getString(key: String): String? = synchronized(lock) {
        if (key == KEY_VERSION) return null
        loadLocked().getProperty(KEY_ENTRY_PREFIX + key)
    }

    override fun putString(key: String, value: String) {
        if (key == KEY_VERSION) return
        synchronized(lock) {
            val props = loadLocked()
            props.setProperty(KEY_VERSION, versionCode.toString())
            props.setProperty(KEY_ENTRY_PREFIX + key, value)
            saveLocked(props)
        }
    }

    override fun remove(key: String) {
        if (key == KEY_VERSION) return
        synchronized(lock) {
            val props = loadLocked()
            if (props.remove(KEY_ENTRY_PREFIX + key) != null) {
                saveLocked(props)
            }
        }
    }

    override fun clear() {
        synchronized(lock) {
            try {
                if (storeFile.isFile) storeFile.delete()
            } catch (_: Throwable) {
            }
        }
    }

    companion object {
        private const val KEY_VERSION = "__version__"
        private const val KEY_ENTRY_PREFIX = "k."
    }
}

class PrefsPluginConfig(
    private val pluginId: String,
    private val prefsSupplier: () -> SharedPreferences?,
    private val writable: Boolean = true,
) : PluginConfig {
    private val prefix = "cfg_${pluginId}_"

    override fun getBoolean(key: String, defaultValue: Boolean): Boolean =
        prefsSupplier()?.getBoolean(prefix + key, defaultValue) ?: defaultValue

    override fun getInt(key: String, defaultValue: Int): Int =
        prefsSupplier()?.getInt(prefix + key, defaultValue) ?: defaultValue

    override fun getLong(key: String, defaultValue: Long): Long =
        prefsSupplier()?.getLong(prefix + key, defaultValue) ?: defaultValue

    override fun getString(key: String, defaultValue: String): String =
        prefsSupplier()?.getString(prefix + key, defaultValue) ?: defaultValue

    override fun putBoolean(key: String, value: Boolean) {
        if (!writable) return
        prefsSupplier()?.edit()?.putBoolean(prefix + key, value)?.apply()
    }

    override fun putInt(key: String, value: Int) {
        if (!writable) return
        prefsSupplier()?.edit()?.putInt(prefix + key, value)?.apply()
    }

    override fun putLong(key: String, value: Long) {
        if (!writable) return
        prefsSupplier()?.edit()?.putLong(prefix + key, value)?.apply()
    }

    override fun putString(key: String, value: String) {
        if (!writable) return
        prefsSupplier()?.edit()?.putString(prefix + key, value)?.apply()
    }
}

class AndroidPluginLogger(
    private val pluginId: String,
    private val sink: ((Int, String, Throwable?) -> Unit)? = null,
) : PluginLogger {
    private val tag = "SLX-Plugin[$pluginId]"

    override fun d(message: String) {
        sink?.invoke(Log.DEBUG, "[$pluginId] $message", null) ?: Log.d(tag, message)
    }

    override fun i(message: String) {
        sink?.invoke(Log.INFO, "[$pluginId] $message", null) ?: Log.i(tag, message)
    }

    override fun w(message: String, throwable: Throwable?) {
        sink?.invoke(Log.WARN, "[$pluginId] $message", throwable) ?: Log.w(tag, message, throwable)
    }

    override fun e(message: String, throwable: Throwable?) {
        sink?.invoke(Log.ERROR, "[$pluginId] $message", throwable) ?: Log.e(tag, message, throwable)
    }
}

/**
 * Per-plugin isolated persistent cache backed by [LyricCacheStore] under `plugin_<pluginId>`.
 *
 * Arbitrary caller keys are SHA-256 hashed before hitting disk so plugins can freely compose
 * keys containing Unicode titles, URLs, query parameters, or config flags without path issues.
 * Writes are synchronous and atomic so read-your-writes always holds inside resolver worker threads.
 */
class LyricStorePluginCache(
    pluginId: String,
    private val store: LyricCacheStore,
) : PluginCache {
    private val namespace: String = LyricCacheStore.pluginNamespace(pluginId)

    override fun getString(key: String): String? {
        if (key.isBlank()) return null
        return store.getText(namespace, LyricCacheStore.hashKey(key))
    }

    override fun putString(key: String, value: String) {
        if (key.isBlank()) return
        store.putSync(namespace, LyricCacheStore.hashKey(key), value)
    }

    override fun getBytes(key: String): ByteArray? {
        if (key.isBlank()) return null
        return store.getBytes(namespace, LyricCacheStore.hashKey(key))
    }

    override fun putBytes(key: String, value: ByteArray) {
        if (key.isBlank() || value.isEmpty()) return
        store.putSync(namespace, LyricCacheStore.hashKey(key), value)
    }

    override fun remove(key: String) {
        if (key.isBlank()) return
        store.delete(namespace, LyricCacheStore.hashKey(key))
    }

    override fun clear() {
        store.clearNamespace(namespace)
    }
}
