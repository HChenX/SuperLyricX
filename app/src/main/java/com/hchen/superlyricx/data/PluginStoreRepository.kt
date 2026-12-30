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

package com.hchen.superlyricx.data

import android.content.Context
import androidx.core.content.edit
import com.hchen.superlyricx.network.http.HttpClients
import com.hchen.superlyricx.network.http.readBytesBounded
import com.hchen.superlyricx.network.http.readTextBounded
import com.hchen.superlyricx.plugin.format.PluginKind
import com.hchen.superlyricx.plugin.format.SlxpArchiveValidator
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

data class StorePluginItem(
    val id: String,
    val name: String,
    val version: String,
    val versionCode: Int,
    val apiVersion: Int,
    val minHostVersionCode: Int,
    val kind: PluginKind,
    val targetPackages: List<String>,
    val author: String,
    val description: String,
    val repoUrl: String,
    val downloadUrl: String,
    val sha256: String,
    val sizeBytes: Long,
    val permissions: List<String>,
    val updatedAt: String,
    val iconUrl: String = "",
    val changelog: String = "",
)

data class StoreIndexResult(
    val disclaimer: String,
    val plugins: List<StorePluginItem>,
    val sourceUrl: String,
)

/**
 * Fetches the community plugin store registry (`index.json`) from GitHub (or mirror/custom source)
 * and downloads `.slxp` archives with parallel mirror racing, fallback, and mandatory SHA-256 verification.
 */
class PluginStoreRepository(
    private val context: Context,
) {
    private val prefs = context.getSharedPreferences(STORE_PREFS, Context.MODE_PRIVATE)
    private val iconCacheDir = File(context.cacheDir, "plugin_store_icons").apply { mkdirs() }

    /**
     * Dedicated HTTP client for plugin archive downloads with generous read/call timeouts
     * (unlike [HttpClients.standard]'s short 12s call timeout intended for lyrics JSON APIs).
     */
    private val downloadClient: OkHttpClient by lazy {
        HttpClients.standard.newBuilder()
            .connectTimeout(7, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .callTimeout(60, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    fun fetchStoreIconFile(pluginId: String, iconUrl: String, cacheVersion: String = ""): File? {
        if (iconUrl.isBlank() || !iconUrl.startsWith("http")) return null
        val safeId = pluginId.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val keyHash = "$iconUrl|$cacheVersion".hashCode().toUInt().toString(16)
        val cached = File(iconCacheDir, "${safeId}_$keyHash.img")
        if (cached.isFile && cached.length() in 1..SlxpArchiveValidator.MAX_ICON_BYTES) {
            return cached
        }
        val candidates = buildIconCandidateUrls(iconUrl)
        for (url in candidates) {
            val file = try {
                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", "SuperLyricX-PluginStore")
                    .build()
                HttpClients.standard.newCall(request).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val bytes = resp.body.readBytesBounded(SlxpArchiveValidator.MAX_ICON_BYTES)
                    if (bytes.isEmpty()) return@use null
                    val tmp = File(iconCacheDir, "${cached.name}.tmp")
                    tmp.writeBytes(bytes)
                    if (!tmp.renameTo(cached)) {
                        tmp.copyTo(cached, overwrite = true)
                        tmp.delete()
                    }
                    cached
                }
            } catch (_: Throwable) {
                null
            }
            if (file != null) return file
        }
        return null
    }

    fun getRegistryUrl(): String =
        prefs.getString(KEY_REGISTRY_URL, DEFAULT_GITHUB_INDEX_URL)
            ?.takeIf { it.isNotBlank() }
            ?: DEFAULT_GITHUB_INDEX_URL

    fun setRegistryUrl(url: String) {
        val cleaned = url.trim().ifEmpty { DEFAULT_GITHUB_INDEX_URL }
        prefs.edit { putString(KEY_REGISTRY_URL, cleaned) }
    }

    fun fetchStoreIndex(): Result<StoreIndexResult> {
        val primaryUrl = getRegistryUrl()
        val urlsToTry = if (primaryUrl == DEFAULT_GITHUB_INDEX_URL) {
            // Try GitHub Pages first: fast in mainland China and updated immediately on workflow sync.
            listOf(GITHUB_PAGES_INDEX_URL, DEFAULT_GITHUB_INDEX_URL, JSDELIVR_MIRROR_INDEX_URL)
        } else {
            listOf(primaryUrl)
        }

        var lastError: Throwable? = null
        for (url in urlsToTry) {
            try {
                val request = Request.Builder()
                    .url(url)
                    .header("Accept", "application/json")
                    .header("User-Agent", "SuperLyricX-PluginStore")
                    .build()
                HttpClients.standard.newCall(request).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IOException("HTTP ${resp.code} from $url")
                    }
                    val body = resp.body.readTextBounded(2 * 1024 * 1024)
                    val parsed = parseIndex(body, url)
                    prefs.edit { putString(KEY_CACHED_INDEX_JSON, body) }
                    return Result.success(parsed)
                }
            } catch (t: Throwable) {
                lastError = t
            }
        }

        val cached = prefs.getString(KEY_CACHED_INDEX_JSON, null)
        if (!cached.isNullOrBlank()) {
            runCatching { parseIndex(cached, primaryUrl) }.getOrNull()?.let {
                return Result.success(it)
            }
        }
        return Result.failure(lastError ?: IOException("Failed to fetch plugin store index"))
    }

    fun downloadPluginArchive(
        item: StorePluginItem,
        onConnecting: () -> Unit = {},
        onProgress: (Float) -> Unit = {},
    ): Result<File> {
        val staged = File(context.cacheDir, "store_${item.id.replace('.', '_')}_${item.versionCode}.slxp")
        val candidates = buildDownloadCandidates(item.downloadUrl)
        var lastError: Throwable? = null
        val triedUrls = LinkedHashSet<String>()

        onConnecting()

        // First wave: race up to 3 candidates (fastest CN mirrors + direct GitHub) so both
        // mainland China users without VPN and direct/VPN users get the fastest healthy route.
        val firstWave = selectFirstRaceWave(candidates)
        if (firstWave.size > 1) {
            val raceResult = raceConnect(firstWave)
            val winner = raceResult.winner
            if (winner != null) {
                triedUrls.add(winner.url)
                val streamResult = try {
                    streamAndVerify(winner.response, staged, item, onProgress)
                } finally {
                    try {
                        winner.response.close()
                    } catch (_: Throwable) {
                    }
                }
                if (streamResult.isSuccess) {
                    rememberMirrorPrefix(winner.mirrorPrefix)
                    return streamResult
                }
                lastError = streamResult.exceptionOrNull()
                staged.delete()
                onConnecting()
            } else {
                firstWave.forEach { triedUrls.add(it.second) }
                lastError = raceResult.lastError
            }
        }

        // Fallback wave: try any remaining candidates sequentially (including candidates that lost
        // the initial header race if the winner dropped mid-stream or failed SHA-256).
        val remaining = candidates.filter { (_, url) -> url !in triedUrls }
        for ((mirrorPrefix, url) in remaining) {
            onConnecting()
            val attempt = downloadSingleUrl(url, staged, item, onProgress)
            if (attempt.isSuccess) {
                rememberMirrorPrefix(mirrorPrefix)
                return attempt
            }
            lastError = attempt.exceptionOrNull()
            staged.delete()
        }

        return Result.failure(lastError ?: IOException("Failed to download ${item.name}"))
    }

    private data class RaceWinner(
        val mirrorPrefix: String,
        val url: String,
        val response: Response,
    )

    private data class RaceOutcome(
        val winner: RaceWinner?,
        val lastError: Throwable?,
    )

    private fun raceConnect(wave: List<Pair<String, String>>): RaceOutcome {
        val winnerRef = AtomicReference<RaceWinner?>(null)
        val lastErrorRef = AtomicReference<Throwable?>(null)
        val latch = CountDownLatch(1)
        val remaining = AtomicInteger(wave.size)
        val calls = wave.map { (_, url) ->
            downloadClient.newCall(
                Request.Builder()
                    .url(url)
                    .header("User-Agent", "SuperLyricX-PluginStore")
                    .build()
            )
        }
        val executor = Executors.newFixedThreadPool(wave.size)
        try {
            wave.forEachIndexed { idx, (prefix, url) ->
                val call = calls[idx]
                executor.execute {
                    try {
                        val resp = call.execute()
                        if (!isValidArchiveResponse(resp)) {
                            val code = resp.code
                            val ct = resp.header("Content-Type").orEmpty()
                            resp.close()
                            lastErrorRef.compareAndSet(null, IOException("HTTP $code ($ct) from $url"))
                            return@execute
                        }
                        if (winnerRef.compareAndSet(null, RaceWinner(prefix, url, resp))) {
                            latch.countDown()
                            calls.forEachIndexed { otherIdx, otherCall ->
                                if (otherIdx != idx) {
                                    try {
                                        otherCall.cancel()
                                    } catch (_: Throwable) {
                                    }
                                }
                            }
                        } else {
                            resp.close()
                        }
                    } catch (t: Throwable) {
                        if (winnerRef.get() == null) {
                            lastErrorRef.set(t)
                        }
                    } finally {
                        if (remaining.decrementAndGet() == 0) {
                            latch.countDown()
                        }
                    }
                }
            }
            if (!latch.await(15, TimeUnit.SECONDS) && winnerRef.get() == null) {
                calls.forEach { call ->
                    try {
                        call.cancel()
                    } catch (_: Throwable) {
                    }
                }
            }
        } catch (t: Throwable) {
            lastErrorRef.compareAndSet(null, t)
        } finally {
            executor.shutdownNow()
        }
        return RaceOutcome(winnerRef.get(), lastErrorRef.get())
    }

    private fun downloadSingleUrl(
        url: String,
        staged: File,
        item: StorePluginItem,
        onProgress: (Float) -> Unit,
    ): Result<File> {
        return try {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "SuperLyricX-PluginStore")
                .build()
            downloadClient.newCall(request).execute().use { resp ->
                if (!isValidArchiveResponse(resp)) {
                    throw IOException("HTTP ${resp.code} downloading ${item.name}")
                }
                streamAndVerify(resp, staged, item, onProgress)
            }
        } catch (t: Throwable) {
            staged.delete()
            Result.failure(t)
        }
    }

    private fun isValidArchiveResponse(resp: Response): Boolean {
        if (!resp.isSuccessful) return false
        val contentType = resp.header("Content-Type").orEmpty()
        if (contentType.contains("text/html", ignoreCase = true)) return false
        return true
    }

    private fun streamAndVerify(
        resp: Response,
        staged: File,
        item: StorePluginItem,
        onProgress: (Float) -> Unit,
    ): Result<File> {
        return try {
            val expectedBytes = resp.body.contentLength().takeIf { it > 0L }
                ?: item.sizeBytes.takeIf { it > 0L }
                ?: -1L
            onProgress(0f)
            resp.body.byteStream().use { input ->
                FileOutputStream(staged).use { output ->
                    val buf = ByteArray(8192)
                    var total = 0L
                    var lastReported = -1f
                    while (true) {
                        val r = input.read(buf)
                        if (r <= 0) break
                        total += r
                        if (total > SlxpArchiveValidator.MAX_ARCHIVE_BYTES) {
                            throw IOException("Downloaded archive exceeds 20 MB limit")
                        }
                        output.write(buf, 0, r)
                        val progress = if (expectedBytes > 0L) {
                            (total.toFloat() / expectedBytes.toFloat()).coerceIn(0f, 1f)
                        } else {
                            (total.toFloat() / (512f * 1024f)).coerceIn(0f, 0.95f)
                        }
                        if (lastReported < 0f || progress - lastReported >= 0.02f || progress >= 1f) {
                            lastReported = progress
                            onProgress(progress)
                        }
                    }
                    if (total <= 0L) {
                        throw IOException("Downloaded archive is empty")
                    }
                }
            }
            if (item.sha256.isNotBlank()) {
                val actual = SlxpArchiveValidator.computeFileSha256(staged)
                if (!actual.equals(item.sha256.trim(), ignoreCase = true)) {
                    staged.delete()
                    return Result.failure(IOException("SHA-256 verification failed"))
                }
            }
            onProgress(1f)
            Result.success(staged)
        } catch (t: Throwable) {
            staged.delete()
            Result.failure(t)
        }
    }

    private fun buildDownloadCandidates(rawUrl: String): List<Pair<String, String>> {
        if (!rawUrl.startsWith("https://github.com/")) {
            return listOf("" to rawUrl)
        }
        val orderedPrefixes = LinkedHashSet<String>()
        val lastGood = prefs.getString(KEY_LAST_GOOD_MIRROR, null)
        if (lastGood != null && (lastGood.isEmpty() || lastGood in GITHUB_RELEASE_MIRRORS)) {
            orderedPrefixes.add(lastGood)
        }
        orderedPrefixes.addAll(GITHUB_RELEASE_MIRRORS)
        orderedPrefixes.add("")
        return orderedPrefixes.map { prefix ->
            prefix to if (prefix.isEmpty()) rawUrl else prefix + rawUrl
        }
    }

    private fun selectFirstRaceWave(candidates: List<Pair<String, String>>): List<Pair<String, String>> {
        if (candidates.size <= 3) return candidates
        val wave = LinkedHashMap<String, String>()
        // Include top 2 preferred mirrors + direct GitHub in the initial 3-way race.
        for ((prefix, url) in candidates) {
            if (wave.size < 2) {
                wave[prefix] = url
            }
        }
        candidates.firstOrNull { it.first.isEmpty() }?.let { (prefix, url) ->
            wave[prefix] = url
        }
        for ((prefix, url) in candidates) {
            if (wave.size >= 3) break
            if (prefix !in wave) wave[prefix] = url
        }
        return wave.entries.map { it.key to it.value }
    }

    private fun rememberMirrorPrefix(prefix: String) {
        prefs.edit { putString(KEY_LAST_GOOD_MIRROR, prefix) }
    }

    private fun buildIconCandidateUrls(iconUrl: String): List<String> {
        val prefixes = listOf(GITHUB_PAGES_PREFIX, GITHUB_RAW_PREFIX, JSDELIVR_PREFIX)
        val relative = prefixes.firstNotNullOfOrNull { p ->
            if (iconUrl.startsWith(p)) iconUrl.removePrefix(p) else null
        } ?: return listOf(iconUrl)
        return buildList {
            add(iconUrl)
            for (p in prefixes) {
                val alt = p + relative
                if (alt !in this) add(alt)
            }
        }
    }

    private fun parseIndex(raw: String, sourceUrl: String): StoreIndexResult {
        val root = JSONObject(raw)
        val disclaimer = root.optString("disclaimer", "")
        val arr = root.optJSONArray("plugins") ?: JSONArray()
        val items = buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id", "").trim()
                val name = o.optString("name", "").trim()
                val downloadUrl = o.optString("downloadUrl", "").trim()
                if (id.isEmpty() || name.isEmpty() || downloadUrl.isEmpty()) continue
                val kind = runCatching {
                    PluginKind.valueOf(o.optString("kind", PluginKind.RESOLVER.name).uppercase())
                }.getOrDefault(PluginKind.RESOLVER)
                add(
                    StorePluginItem(
                        id = id,
                        name = name,
                        version = o.optString("version", "1.0.0"),
                        versionCode = o.optInt("versionCode", 1),
                        apiVersion = o.optInt("apiVersion", 1),
                        minHostVersionCode = o.optInt("minHostVersionCode", 100),
                        kind = kind,
                        targetPackages = readStringList(o.optJSONArray("targetPackages")),
                        author = o.optString("author", ""),
                        description = o.optString("description", ""),
                        repoUrl = o.optString("repoUrl", ""),
                        downloadUrl = downloadUrl,
                        sha256 = o.optString("sha256", ""),
                        sizeBytes = o.optLong("sizeBytes", 0L),
                        permissions = readStringList(o.optJSONArray("permissions")),
                        updatedAt = o.optString("updatedAt", ""),
                        iconUrl = rewriteMirrorUrl(o.optString("iconUrl", "").trim(), sourceUrl),
                        changelog = o.optString("changelog", "").trim(),
                    )
                )
            }
        }
        return StoreIndexResult(
            disclaimer = disclaimer,
            plugins = items,
            sourceUrl = sourceUrl,
        )
    }

    private fun rewriteMirrorUrl(rawIconUrl: String, sourceUrl: String): String {
        if (rawIconUrl.isBlank()) return ""
        if (!rawIconUrl.startsWith(GITHUB_RAW_PREFIX)) return rawIconUrl
        val relative = rawIconUrl.removePrefix(GITHUB_RAW_PREFIX)
        return when {
            sourceUrl.startsWith(GITHUB_PAGES_PREFIX) -> GITHUB_PAGES_PREFIX + relative
            sourceUrl.startsWith(JSDELIVR_PREFIX) -> JSDELIVR_PREFIX + relative
            else -> rawIconUrl
        }
    }

    private fun readStringList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val s = arr.optString(i, "").trim()
                if (s.isNotEmpty()) add(s)
            }
        }
    }

    companion object {
        private const val GITHUB_RAW_PREFIX =
            "https://raw.githubusercontent.com/SuperLyricX-Plugins/submission/main/"
        private const val GITHUB_PAGES_PREFIX =
            "https://superlyricx-plugins.github.io/submission/"
        private const val JSDELIVR_PREFIX =
            "https://cdn.jsdelivr.net/gh/SuperLyricX-Plugins/submission@main/"

        const val DEFAULT_GITHUB_INDEX_URL = "${GITHUB_RAW_PREFIX}index.json"
        const val GITHUB_PAGES_INDEX_URL = "${GITHUB_PAGES_PREFIX}index.json"
        const val JSDELIVR_MIRROR_INDEX_URL = "${JSDELIVR_PREFIX}index.json"

        private val GITHUB_RELEASE_MIRRORS = listOf(
            "https://hk.gh-proxy.org/",
            "https://gh-proxy.org/",
            "https://gh-proxy.com/",
            "https://ghfile.geekertao.top/",
        )

        private const val STORE_PREFS = "superlyricx_plugin_store"
        private const val KEY_REGISTRY_URL = "registry_url"
        private const val KEY_CACHED_INDEX_JSON = "cached_index_json"
        private const val KEY_LAST_GOOD_MIRROR = "last_good_release_mirror"
    }
}
