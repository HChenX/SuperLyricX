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

import org.luckypray.dexkit.DexKitBridge
import java.io.IOException

/**
 * Lightweight HTTP request model backed by SuperLyricX's bundled OkHttp + Brotli client.
 */
data class PluginHttpRequest @JvmOverloads constructor(
    val url: String,
    val method: String = "GET",
    val headers: Map<String, String> = emptyMap(),
    val body: ByteArray? = null,
    val contentType: String? = null,
    val timeoutMs: Long = 10_000L,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PluginHttpRequest) return false
        return url == other.url &&
            method == other.method &&
            headers == other.headers &&
            body.contentEquals(other.body) &&
            contentType == other.contentType &&
            timeoutMs == other.timeoutMs
    }

    override fun hashCode(): Int {
        var result = url.hashCode()
        result = 31 * result + method.hashCode()
        result = 31 * result + headers.hashCode()
        result = 31 * result + (body?.contentHashCode() ?: 0)
        result = 31 * result + (contentType?.hashCode() ?: 0)
        result = 31 * result + timeoutMs.hashCode()
        return result
    }
}

/**
 * Lightweight HTTP response model returned by [PluginHttpClient].
 */
data class PluginHttpResponse(
    val code: Int,
    val headers: Map<String, String>,
    val bodyBytes: ByteArray,
) {
    val isSuccessful: Boolean get() = code in 200..299

    fun bodyString(): String = bodyBytes.decodeToString()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PluginHttpResponse) return false
        return code == other.code && headers == other.headers && bodyBytes.contentEquals(other.bodyBytes)
    }

    override fun hashCode(): Int {
        var result = code
        result = 31 * result + headers.hashCode()
        result = 31 * result + bodyBytes.contentHashCode()
        return result
    }
}

/**
 * Host-provided HTTP client so plugins do not need to bundle OkHttp.
 */
interface PluginHttpClient {
    @Throws(IOException::class)
    fun execute(request: PluginHttpRequest): PluginHttpResponse

    @Throws(IOException::class)
    fun get(url: String, headers: Map<String, String> = emptyMap()): PluginHttpResponse =
        execute(PluginHttpRequest(url = url, method = "GET", headers = headers))
}

/**
 * Host-provided lyric parsing & translation merging utilities backed by SuperLyricX core-kernel
 * (LRC, YRC, QRC, KRC, TTML, VTT, and sidecar translation/phonetic merging).
 */
interface PluginLyricParser {
    fun parse(
        rawText: String,
        format: LyricFormatHint = LyricFormatHint.AUTO,
        title: String = "",
        artist: String = "",
        album: String = "",
        durationMs: Long = 0L,
        lyricId: String? = null,
    ): PluginLyricDoc?

    fun parseBytes(
        rawBytes: ByteArray,
        format: LyricFormatHint = LyricFormatHint.AUTO,
        title: String = "",
        artist: String = "",
        album: String = "",
        durationMs: Long = 0L,
        lyricId: String? = null,
    ): PluginLyricDoc?

    fun mergeTranslation(
        primary: PluginLyricDoc,
        translation: PluginLyricDoc,
    ): PluginLyricDoc
}

/**
 * Version-scoped key-value cache for DexKit descriptor lookup results.
 * Automatically invalidated when the target app's `versionCode` changes.
 */
interface PluginDexCache {
    fun getString(key: String): String?
    fun putString(key: String, value: String)
    fun remove(key: String)
    fun clear()
}

/**
 * Host-provided lazy DexKit provider.
 *
 * `libdexkit.so` is loaded lazily only when [open] is invoked, ensuring zero overhead when unused.
 */
interface PluginDexKitProvider {
    fun isAvailable(): Boolean
    fun open(apkPath: String): DexKitBridge
    fun cacheFor(packageName: String, versionCode: Long): PluginDexCache
}

/**
 * Scoped configuration storage for a plugin, synchronized with declarative `settingsSchema` UI.
 */
interface PluginConfig {
    fun getBoolean(key: String, defaultValue: Boolean = false): Boolean
    fun getInt(key: String, defaultValue: Int = 0): Int
    fun getLong(key: String, defaultValue: Long = 0L): Long
    fun getString(key: String, defaultValue: String = ""): String
    fun putBoolean(key: String, value: Boolean)
    fun putInt(key: String, value: Int)
    fun putLong(key: String, value: Long)
    fun putString(key: String, value: String)
}

/**
 * Per-plugin isolated persistent key-value cache managed by SuperLyricX.
 *
 * Stored under SuperLyricX's own cache directory (isolated per `pluginId`), with atomic writes,
 * automatic expiration, size bounding, and automatic cleanup when the user clears module caches
 * or uninstalls the plugin.
 *
 * Keys may be any non-blank string (hashed internally by the host). Values are capped at the
 * host's per-entry payload limit (typically 512 KB).
 */
interface PluginCache {
    fun getString(key: String): String?
    fun putString(key: String, value: String)
    fun getBytes(key: String): ByteArray?
    fun putBytes(key: String, value: ByteArray)
    fun remove(key: String)
    fun clear()
}

/**
 * Unified diagnostic logger tagged with the plugin's ID.
 */
interface PluginLogger {
    fun d(message: String)
    fun i(message: String)
    fun w(message: String, throwable: Throwable? = null)
    fun e(message: String, throwable: Throwable? = null)
}

/**
 * Organic interaction facade exposed to plugins.
 *
 * Notice that plugins NEVER register as SuperLyricApi publishers or broadcast directly to
 * receivers; they submit results and policy decisions to SuperLyricX, which arbitrates
 * priority/epochs and remains the sole publisher.
 */
interface CoreEngineFacade {
    fun currentTrack(): TrackSnapshot?

    fun fetchOnlineLyrics(query: CoreFetchQuery): CoreFetchResult

    fun submitLyric(
        packageName: String,
        doc: PluginLyricDoc,
        options: SubmitOptions = SubmitOptions(),
    ): Boolean

    fun submitRawLyric(
        packageName: String,
        rawText: String,
        format: LyricFormatHint,
        meta: TrackSnapshot,
        options: SubmitOptions = SubmitOptions(),
    ): Boolean

    fun submitPureMusic(
        packageName: String,
        title: String,
        artist: String,
        durationMs: Long = 0L,
        placeholderText: String? = null,
    ): Boolean

    fun submitOffset(packageName: String, offsetMs: Long)

    fun withdrawLyric(packageName: String)
}

/**
 * Bridge available to [AppHookPlugin] instances running inside a target music app process.
 *
 * Communicates with SuperLyricX's coordinator in `system_server` over an authenticated Binder
 * channel (`super_lyric.x.plugin`). Never exposes SuperLyricApi v3/v4 publishing surfaces.
 */
interface AppPluginBridge : CoreEngineFacade {
    /**
     * Requests SuperLyricX's core engine to hold off online/audio resolution for the current track
     * while this hook waits for an asynchronous in-app lyric callback.
     */
    fun holdTrack(
        packageName: String,
        timeoutMs: Long = 3_500L,
        timeoutPolicy: TimeoutPolicy = TimeoutPolicy.FALLBACK_TO_CORE,
    ): Boolean

    /**
     * Releases an active hold or delegates the current track back to downstream plugins and
     * SuperLyricX's built-in online/audio pipeline, optionally supplying cleaned metadata.
     */
    fun releaseToCore(
        packageName: String,
        overrideTrack: TrackOverride? = null,
    ): Boolean

    /**
     * Dynamically configures whether SuperLyricX should automatically hold its built-in
     * online/audio pipeline on every track switch for [packageName] while waiting for this
     * `APP_HOOK` plugin to submit lyrics, without requiring a companion `RESOLVER` class.
     *
     * Overrides any static `appHookPolicy` declared in `manifest.json` for this process session.
     */
    fun setAutoHoldPolicy(
        packageName: String,
        enabled: Boolean,
        timeoutMs: Long = 3_500L,
        timeoutPolicy: TimeoutPolicy = TimeoutPolicy.FALLBACK_TO_CORE,
    ): Boolean

    /**
     * Forwards a structured message from this `HYBRID` plugin's [AppHookPlugin] (running inside
     * the target music app) to its companion [LyricResolverPlugin] running inside SuperLyricX's
     * isolated `:plugin` process, mediated and authenticated by `system_server`.
     *
     * Only permitted for `HYBRID` plugins and strictly routed to the same `pluginId`.
     */
    fun sendToResolver(
        packageName: String,
        action: String,
        payload: String = "",
    ): Boolean
}
