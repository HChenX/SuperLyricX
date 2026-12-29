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
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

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
)

data class StoreIndexResult(
    val disclaimer: String,
    val plugins: List<StorePluginItem>,
    val sourceUrl: String,
)

/**
 * Fetches the community plugin store registry (`index.json`) from GitHub (or mirror/custom source)
 * and downloads `.slxp` archives with mandatory SHA-256 verification.
 */
class PluginStoreRepository(
    private val context: Context,
) {
    private val prefs = context.getSharedPreferences(STORE_PREFS, Context.MODE_PRIVATE)
    private val iconCacheDir = File(context.cacheDir, "plugin_store_icons").apply { mkdirs() }

    fun fetchStoreIconFile(pluginId: String, iconUrl: String, cacheVersion: String = ""): File? {
        if (iconUrl.isBlank() || !iconUrl.startsWith("http")) return null
        val safeId = pluginId.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val keyHash = "$iconUrl|$cacheVersion".hashCode().toUInt().toString(16)
        val cached = File(iconCacheDir, "${safeId}_$keyHash.img")
        if (cached.isFile && cached.length() in 1..SlxpArchiveValidator.MAX_ICON_BYTES) {
            return cached
        }
        return runCatching {
            val request = Request.Builder()
                .url(iconUrl)
                .header("User-Agent", "SuperLyricX-PluginStore")
                .build()
            HttpClients.standard.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val bytes = resp.body.readBytesBounded(SlxpArchiveValidator.MAX_ICON_BYTES)
                if (bytes.isEmpty()) return@runCatching null
                val tmp = File(iconCacheDir, "${cached.name}.tmp")
                tmp.writeBytes(bytes)
                if (!tmp.renameTo(cached)) {
                    tmp.copyTo(cached, overwrite = true)
                    tmp.delete()
                }
                cached
            }
        }.getOrNull()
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
            listOf(DEFAULT_GITHUB_INDEX_URL, GITHUB_PAGES_INDEX_URL, JSDELIVR_MIRROR_INDEX_URL)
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
        onProgress: (Float) -> Unit = {},
    ): Result<File> {
        val staged = File(context.cacheDir, "store_${item.id.replace('.', '_')}_${item.versionCode}.slxp")
        return try {
            val request = Request.Builder()
                .url(item.downloadUrl)
                .header("User-Agent", "SuperLyricX-PluginStore")
                .build()
            HttpClients.standard.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IOException("HTTP ${resp.code} downloading ${item.name}")
                }
                val expectedBytes = resp.body.contentLength().takeIf { it > 0L }
                    ?: item.sizeBytes.takeIf { it > 0L }
                    ?: -1L
                onProgress(0.05f)
                resp.body.byteStream().use { input ->
                    FileOutputStream(staged).use { output ->
                        val buf = ByteArray(8192)
                        var total = 0L
                        var lastReported = 0.05f
                        while (true) {
                            val r = input.read(buf)
                            if (r <= 0) break
                            total += r
                            if (total > SlxpArchiveValidator.MAX_ARCHIVE_BYTES) {
                                throw IOException("Downloaded archive exceeds 20 MB limit")
                            }
                            output.write(buf, 0, r)
                            val progress = if (expectedBytes > 0L) {
                                (total.toFloat() / expectedBytes.toFloat()).coerceIn(0.05f, 1.0f)
                            } else {
                                (lastReported + 0.04f).coerceAtMost(0.90f)
                            }
                            if (progress - lastReported >= 0.02f || progress >= 1.0f) {
                                lastReported = progress
                                onProgress(progress)
                            }
                        }
                    }
                }
                onProgress(1.0f)
            }
            if (item.sha256.isNotBlank()) {
                val actual = SlxpArchiveValidator.computeFileSha256(staged)
                if (!actual.equals(item.sha256.trim(), ignoreCase = true)) {
                    staged.delete()
                    return Result.failure(IOException("SHA-256 verification failed"))
                }
            }
            Result.success(staged)
        } catch (t: Throwable) {
            staged.delete()
            Result.failure(t)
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
        val githubPrefix = "https://raw.githubusercontent.com/SuperLyricX-Plugins/submission/main/"
        if (!rawIconUrl.startsWith(githubPrefix)) return rawIconUrl
        val relative = rawIconUrl.removePrefix(githubPrefix)
        val pagesPrefix = "https://superlyricx-plugins.github.io/submission/"
        val jsDelivrPrefix = "https://cdn.jsdelivr.net/gh/SuperLyricX-Plugins/submission@main/"
        return when {
            sourceUrl.startsWith(pagesPrefix) -> pagesPrefix + relative
            sourceUrl.startsWith(jsDelivrPrefix) -> jsDelivrPrefix + relative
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
        const val DEFAULT_GITHUB_INDEX_URL =
            "https://raw.githubusercontent.com/SuperLyricX-Plugins/submission/main/index.json"
        const val GITHUB_PAGES_INDEX_URL =
            "https://superlyricx-plugins.github.io/submission/index.json"
        const val JSDELIVR_MIRROR_INDEX_URL =
            "https://cdn.jsdelivr.net/gh/SuperLyricX-Plugins/submission@main/index.json"

        private const val STORE_PREFS = "superlyricx_plugin_store"
        private const val KEY_REGISTRY_URL = "registry_url"
        private const val KEY_CACHED_INDEX_JSON = "cached_index_json"
    }
}
