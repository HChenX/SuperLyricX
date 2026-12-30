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

package com.hchen.superlyricx.network.lyric

import com.hchen.superlyricx.kernel.catalog.CatalogIds
import com.hchen.superlyricx.kernel.catalog.LyricCatalog
import com.hchen.superlyricx.kernel.decode.PayloadBytes
import com.hchen.superlyricx.kernel.decode.QrcCipher
import com.hchen.superlyricx.kernel.identity.TrackIdentity
import com.hchen.superlyricx.kernel.model.LyricDoc
import com.hchen.superlyricx.kernel.outcome.LyricOutcome
import com.hchen.superlyricx.kernel.pipeline.LyricFormat
import com.hchen.superlyricx.kernel.pipeline.LyricPipeline
import com.hchen.superlyricx.kernel.pipeline.LyricRequest
import com.hchen.superlyricx.network.cache.LyricCacheStore
import com.hchen.superlyricx.network.http.HttpClients
import com.hchen.superlyricx.network.http.NetworkDiag
import com.hchen.superlyricx.network.http.readTextBounded
import com.hchen.superlyricx.network.match.LyricScorer
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale

interface OnlineLyricProvider {
    val name: String
    val catalog: LyricCatalog
    val supportsWordTimed: Boolean get() = false
    fun fetch(identity: TrackIdentity, cache: LyricCacheStore?): LyricOutcome

    /**
     * Pure local disk-cache lookup by provider-specific key (0 network requests).
     * Returns `null` if the entry is absent, expired, or corrupt.
     */
    fun fetchFromCache(providerKey: String, identity: TrackIdentity, cache: LyricCacheStore): LyricDoc? = null

    /**
     * Extracts the cacheable provider key from a resolved [LyricDoc] produced by this provider,
     * or `null` if the result cannot be indexed for cache-only replay.
     */
    fun extractCacheKey(doc: LyricDoc, identity: TrackIdentity): String? = null
}

/**
 * Multi-source online lyric recall with strict scoring, word-by-word quality preference,
 * two-level local caching (in-memory LRU + metadata-to-provider track index), and
 * non-falsifying outcome semantics.
 *
 * Default priority favors word-by-word providers first (QQ QRC -> KuGou KRC -> NetEase -> LRCLIB).
 * Never turns a search miss, network error, or parse failure into [LyricOutcome.NoLyrics].
 */
class MultiSourceLyricFetcher(
    private val providers: List<OnlineLyricProvider> = defaultProviders(),
    private val cache: LyricCacheStore? = null,
) {
    private val memoryCacheLock = Any()
    private val memoryCache = object : LinkedHashMap<String, LyricDoc>(24, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, LyricDoc>?): Boolean =
            size > MEMORY_CACHE_MAX_ENTRIES
    }

    fun clearMemoryCache() {
        synchronized(memoryCacheLock) {
            memoryCache.clear()
        }
    }

    fun fetch(identity: TrackIdentity, isCancelled: () -> Boolean = { false }): LyricOutcome {
        if (identity.title.isBlank() && identity.catalogId == null) {
            return LyricOutcome.Unsupported("empty identity")
        }

        val trackKey = trackIndexKey(identity)
        val memKey = memoryLookupKey(identity, trackKey)

        // 1. Hot in-memory LRU cache (0 disk I/O, 0 crypto, 0 network).
        if (memKey != null) {
            getFromMemoryCache(memKey)?.let { cachedDoc ->
                NetworkDiag.d(
                    TAG,
                    "Memory LRU cache hit: title=\"${identity.title}\" lines=${cachedDoc.lines.size}",
                )
                return LyricOutcome.Success(cachedDoc)
            }
        }

        // 2. Local disk track-index lookup before any network search (0 network, works offline).
        val diskCache = cache
        if (diskCache != null) {
            val directCatalog = identity.catalogId
            if (directCatalog != null) {
                val directProvider = providers.firstOrNull { it.catalog == directCatalog.catalog }
                val directDoc = directProvider?.let {
                    runCatching { it.fetchFromCache(directCatalog.rawId, identity, diskCache) }.getOrNull()
                }
                if (directDoc != null && !directDoc.isEmpty) {
                    NetworkDiag.d(
                        TAG,
                        "Direct catalog disk cache hit: provider=${directProvider.name} id=${directCatalog.rawId} lines=${directDoc.lines.size}",
                    )
                    putInMemoryCache(memKey, trackKey, directDoc)
                    if (trackKey != null) {
                        diskCache.putTrackIndex(trackKey, directCatalog.catalog.name, directCatalog.rawId)
                    }
                    return LyricOutcome.Success(directDoc)
                }
            } else if (trackKey != null) {
                val indexed = diskCache.getTrackIndex(trackKey)
                if (indexed != null) {
                    val indexedProvider = providers.firstOrNull { it.catalog.name == indexed.catalog }
                    val cachedDoc = indexedProvider?.let {
                        runCatching { it.fetchFromCache(indexed.providerKey, identity, diskCache) }.getOrNull()
                    }
                    if (cachedDoc != null && !cachedDoc.isEmpty) {
                        NetworkDiag.d(
                            TAG,
                            "TrackIndex disk cache hit (0 network): provider=${indexedProvider.name} key=${indexed.providerKey} lines=${cachedDoc.lines.size}",
                        )
                        putInMemoryCache(memKey, trackKey, cachedDoc)
                        return LyricOutcome.Success(cachedDoc)
                    }
                    // Underlying lyric cache expired, evicted, or corrupted; drop stale index and re-search.
                    diskCache.deleteTrackIndex(trackKey)
                }
            }
        }

        val preferredCatalog = identity.catalogId?.catalog
        val ordered = if (preferredCatalog != null) {
            providers.sortedByDescending { it.catalog == preferredCatalog }
        } else {
            providers
        }

        NetworkDiag.d(
            TAG,
            "Fetch start: title=\"${identity.title}\" artist=\"${identity.artist}\"" +
                " dur=${identity.durationMs}ms order=${ordered.joinToString(",") { it.name }}",
        )

        var explicitNoLyrics: LyricOutcome.NoLyrics? = null
        var lastFailure: Throwable? = null
        var lineOnlyFallback: Pair<OnlineLyricProvider, LyricOutcome.Success>? = null

        for (idx in ordered.indices) {
            if (isCancelled()) return LyricOutcome.TransientFailure(null)
            val provider = ordered[idx]
            val outcome = runCatching { provider.fetch(identity, cache) }
                .getOrElse { LyricOutcome.TransientFailure(it) }
            when (outcome) {
                is LyricOutcome.Success -> {
                    val hasWords = outcome.doc.lines.any { it.words.isNotEmpty() }
                    NetworkDiag.d(
                        TAG,
                        "Provider ${provider.name} matched: lines=${outcome.doc.lines.size} wordTimed=$hasWords",
                    )
                    if (hasWords) {
                        recordResolvedSuccess(provider, outcome.doc, memKey, trackKey, identity)
                        return outcome
                    }
                    if (lineOnlyFallback == null) lineOnlyFallback = provider to outcome
                    val hasMoreWordProviders = ordered.drop(idx + 1).any { it.supportsWordTimed }
                    if (!hasMoreWordProviders) {
                        val (winner, fallbackOutcome) = lineOnlyFallback
                        recordResolvedSuccess(winner, fallbackOutcome.doc, memKey, trackKey, identity)
                        return fallbackOutcome
                    }
                }

                is LyricOutcome.NoLyrics -> {
                    NetworkDiag.d(TAG, "Provider ${provider.name} reported NoLyrics: $outcome")
                    if (explicitNoLyrics == null) explicitNoLyrics = outcome
                }

                is LyricOutcome.TransientFailure -> {
                    NetworkDiag.d(TAG, "Provider ${provider.name} transient miss/failure: ${outcome.cause?.message ?: "no match"}")
                    outcome.cause?.let { lastFailure = it }
                }

                is LyricOutcome.Unsupported -> {
                    NetworkDiag.d(TAG, "Provider ${provider.name} unsupported: $outcome")
                }
            }
        }

        if (lineOnlyFallback != null) {
            val (winner, fallbackOutcome) = lineOnlyFallback
            recordResolvedSuccess(winner, fallbackOutcome.doc, memKey, trackKey, identity)
            return fallbackOutcome
        }

        if (explicitNoLyrics != null && lastFailure == null) {
            return explicitNoLyrics
        }
        return LyricOutcome.TransientFailure(lastFailure)
    }

    private fun recordResolvedSuccess(
        provider: OnlineLyricProvider,
        doc: LyricDoc,
        memKey: String?,
        trackKey: String?,
        identity: TrackIdentity,
    ) {
        putInMemoryCache(memKey, trackKey, doc)
        if (cache != null && trackKey != null) {
            val providerKey = provider.extractCacheKey(doc, identity)
            if (!providerKey.isNullOrBlank()) {
                cache.putTrackIndex(trackKey, provider.catalog.name, providerKey)
            }
        }
    }

    private fun getFromMemoryCache(key: String): LyricDoc? = synchronized(memoryCacheLock) {
        memoryCache[key]
    }

    private fun putInMemoryCache(memKey: String?, trackKey: String?, doc: LyricDoc) {
        if (doc.isEmpty) return
        synchronized(memoryCacheLock) {
            if (memKey != null) memoryCache[memKey] = doc
            if (trackKey != null) memoryCache["trk:$trackKey"] = doc
        }
    }

    companion object {
        private const val TAG = "LyricFetcher"
        private const val MEMORY_CACHE_MAX_ENTRIES = 16
        private val WHITESPACE_REGEX = Regex("\\s+")

        @JvmStatic
        fun createDefault(cache: LyricCacheStore? = null): MultiSourceLyricFetcher =
            MultiSourceLyricFetcher(defaultProviders(HttpClients.standard), cache)

        fun defaultProviders(client: OkHttpClient = HttpClients.standard): List<OnlineLyricProvider> = listOf(
            QqLyricProvider(client),
            KuGouLyricProvider(client),
            NeteaseLyricProvider(client),
            LrcLibLyricProvider(client),
        )

        internal fun trackIndexKey(identity: TrackIdentity): String? {
            val title = identity.title.trim().lowercase(Locale.ROOT).replace(WHITESPACE_REGEX, " ")
            if (title.isEmpty()) return null
            val artist = identity.artist.trim().lowercase(Locale.ROOT).replace(WHITESPACE_REGEX, " ")
            val durationBucket = if (identity.durationMs > 0L) (identity.durationMs + 1_000L) / 2_000L else 0L
            if (artist.isEmpty() && durationBucket == 0L) return null
            return "$title\u0000$artist\u0000$durationBucket"
        }

        private fun memoryLookupKey(identity: TrackIdentity, trackKey: String?): String? {
            val cat = identity.catalogId
            if (cat != null) return "cat:${cat.catalog.name}:${cat.rawId}"
            return trackKey?.let { "trk:$it" }
        }
    }
}

class QqLyricProvider(
    private val client: OkHttpClient = HttpClients.standard,
) : OnlineLyricProvider {
    override val name: String = "QQMusic"
    override val catalog: LyricCatalog = LyricCatalog.QQ
    override val supportsWordTimed: Boolean = true

    override fun extractCacheKey(doc: LyricDoc, identity: TrackIdentity): String? =
        doc.lyricId?.removePrefix("qq:")?.takeIf { it.isNotBlank() }

    override fun fetchFromCache(providerKey: String, identity: TrackIdentity, cache: LyricCacheStore): LyricDoc? {
        val cached = cache.getText(LyricCacheStore.NS_QQ, providerKey) ?: return null
        return try {
            val data = JSONObject(cached)
            parseQqData(data, providerKey, identity) ?: run {
                cache.delete(LyricCacheStore.NS_QQ, providerKey)
                null
            }
        } catch (_: Throwable) {
            cache.delete(LyricCacheStore.NS_QQ, providerKey)
            null
        }
    }

    override fun fetch(identity: TrackIdentity, cache: LyricCacheStore?): LyricOutcome {
        val directMid = CatalogIds.lyricId(identity, LyricCatalog.QQ, CatalogIds::qqMid)
        val candidates = if (directMid != null) {
            listOf(directMid to 0L)
        } else {
            searchCandidates(identity)
        }
        if (candidates.isEmpty()) return LyricOutcome.TransientFailure(null)

        var lastError: Throwable? = null
        for ((mid, songId) in candidates) {
            val cached = cache?.getText(LyricCacheStore.NS_QQ, mid)
            try {
                val data = cached?.let { JSONObject(it) } ?: fetchLyricData(mid, songId) ?: continue
                val doc = parseQqData(data, mid, identity)
                if (doc != null) {
                    if (cached == null) cache?.putAsync(LyricCacheStore.NS_QQ, mid, data.toString())
                    return LyricOutcome.Success(doc)
                }
            } catch (t: Throwable) {
                lastError = t
                NetworkDiag.d(name, "QRC candidate mid=$mid failed: ${t.message}")
                if (cached != null) cache.delete(LyricCacheStore.NS_QQ, mid)
            }
        }
        return LyricOutcome.TransientFailure(lastError)
    }

    private fun parseQqData(data: JSONObject, mid: String, identity: TrackIdentity): LyricDoc? {
        val lyricRaw = data.optString("lyric", "")
        if (lyricRaw.isEmpty()) return null
        val mainText = decryptField(lyricRaw) ?: return null
        val transText = runCatching { decryptField(data.optString("trans", "")) }.getOrNull()
        val romaText = runCatching { decryptField(data.optString("roma", "")) }.getOrNull()
        return LyricPipeline.parse(
            LyricRequest(
                format = LyricFormat.QRC,
                text = mainText,
                translationText = transText,
                phoneticText = romaText,
                title = identity.title,
                artist = identity.artist,
                durationMs = identity.durationMs,
                lyricId = "qq:$mid",
            )
        )?.takeIf { !it.isEmpty }
    }

    private fun decryptField(raw: String): String? {
        if (raw.isEmpty()) return null
        val bytes = PayloadBytes.decode(raw)
        if (bytes.isEmpty()) return null
        return QrcCipher.decrypt(bytes)
    }

    private fun searchCandidates(identity: TrackIdentity): List<Pair<String, Long>> {
        if (identity.title.isBlank()) return emptyList()
        val kw = if (identity.artist.isBlank()) identity.title else "${identity.title} ${identity.artist}"
        val primary = searchViaClientSearchCp(kw, identity)
        if (primary.isNotEmpty()) return primary

        val smart = searchViaSmartbox(kw, identity)
        if (smart.isNotEmpty()) return smart

        val musicu = searchViaMusicu(kw, identity)
        if (musicu.isNotEmpty()) return musicu

        // Fallback to title-only search if combined query missed (still strictly scored against artist & duration).
        if (identity.artist.isNotBlank()) {
            val titleOnly = searchViaClientSearchCp(identity.title, identity)
            if (titleOnly.isNotEmpty()) return titleOnly
        }
        return emptyList()
    }

    private fun searchViaClientSearchCp(keyword: String, identity: TrackIdentity): List<Pair<String, Long>> {
        val encoded = URLEncoder.encode(keyword, StandardCharsets.UTF_8.name())
        val url = "https://c.y.qq.com/soso/fcgi-bin/client_search_cp?p=1&n=8&w=$encoded&format=json"
        val raw = getText(url) ?: return emptyList()
        val songs = runCatching {
            JSONObject(raw).optJSONObject("data")?.optJSONObject("song")?.optJSONArray("list")
        }.getOrNull() ?: return emptyList()
        return rankSongs(songs, identity, keyword, "client_search_cp")
    }

    private fun searchViaSmartbox(keyword: String, identity: TrackIdentity): List<Pair<String, Long>> {
        val encoded = URLEncoder.encode(keyword, StandardCharsets.UTF_8.name())
        val url = "https://c.y.qq.com/splcloud/fcgi-bin/smartbox_new.fcg?key=$encoded&format=json"
        val raw = getText(url) ?: return emptyList()
        val items = runCatching {
            JSONObject(raw).optJSONObject("data")?.optJSONObject("song")?.optJSONArray("itemlist")
        }.getOrNull() ?: return emptyList()
        return rankSongs(items, identity, keyword, "smartbox")
    }

    private fun searchViaMusicu(keyword: String, identity: TrackIdentity): List<Pair<String, Long>> {
        val payload = JSONObject().apply {
            put("comm", JSONObject().apply {
                put("ct", "11")
                put("cv", "1003006")
                put("v", "1003006")
                put("tmeAppID", "qqmusiclight")
            })
            put("req_0", JSONObject().apply {
                put("module", "music.search.SearchCgiService")
                put("method", "DoSearchForQQMusicLite")
                put("param", JSONObject().apply {
                    put("query", keyword)
                    put("search_type", 0)
                    put("num_per_page", 8)
                    put("page_num", 1)
                    put("grp", 1)
                })
            })
        }
        val raw = postJson(URL_PRIMARY, payload.toString(), UA_DESKTOP) ?: return emptyList()
        val body = runCatching {
            JSONObject(raw).optJSONObject("req_0")?.optJSONObject("data")?.optJSONObject("body")
        }.getOrNull() ?: return emptyList()
        val songs = body.optJSONArray("item_song")
            ?: body.optJSONObject("song")?.optJSONArray("list")
            ?: return emptyList()
        return rankSongs(songs, identity, keyword, "musicu")
    }

    private fun rankSongs(
        songs: JSONArray,
        identity: TrackIdentity,
        keyword: String,
        endpoint: String,
    ): List<Pair<String, Long>> {
        val scored = ArrayList<Triple<String, Long, Double>>()
        val debugList = ArrayList<String>(songs.length())
        for (i in 0 until songs.length()) {
            val item = songs.optJSONObject(i) ?: continue
            val mid = item.optString("songmid", item.optString("mid", ""))
            if (mid.isEmpty()) continue
            val songId = item.optLong("songid", item.optLong("id", 0L))
            val title = item.optString("songname", item.optString("title", item.optString("name", "")))
            val artist = readSingers(item)
            val durationMs = item.optLong("interval", 0L) * 1000L
            val score = LyricScorer.scoreCandidate(
                identity.title,
                identity.artist,
                identity.durationMs,
                title,
                artist,
                durationMs,
            )
            debugList += "\"$title\"/\"$artist\"/${durationMs / 1000}s=${formatScore(score)}"
            if (score > LyricScorer.MIN_ACCEPT_SCORE) {
                scored += Triple(mid, songId, score)
            }
        }
        NetworkDiag.d(
            name,
            "Search[$endpoint] \"$keyword\" -> accepted=${scored.size}/${songs.length()}: ${debugList.take(4).joinToString(" | ")}",
        )
        return scored.sortedByDescending { it.third }.map { it.first to it.second }
    }

    private fun fetchLyricData(mid: String, songId: Long): JSONObject? {
        for (url in listOf(URL_PRIMARY, URL_FALLBACK)) {
            for ((ct, cv, ua) in CLIENT_PROFILES) {
                val body = JSONObject().apply {
                    put("comm", JSONObject().apply {
                        put("ct", ct)
                        put("cv", cv)
                        put("uin", "0")
                    })
                    put("req_0", JSONObject().apply {
                        put("module", "music.musichallSong.PlayLyricInfo")
                        put("method", "GetPlayLyricInfo")
                        put("param", JSONObject().apply {
                            put("songMID", mid)
                            if (songId > 0L) put("songID", songId)
                            put("musicType", 0)
                            put("crypt", 1)
                            put("qrc", 1)
                            put("trans", 1)
                            put("roma", 1)
                        })
                    })
                }
                val raw = postJson(url, body.toString(), ua) ?: continue
                val root = runCatching { JSONObject(raw) }.getOrNull() ?: continue
                val req0 = root.optJSONObject("req_0")
                val code = req0?.optInt("code", 0) ?: root.optInt("code", 0)
                if (code != 0) continue
                val data = req0?.optJSONObject("data") ?: root.optJSONObject("data")
                if (data != null && data.optString("lyric", "").isNotEmpty()) return data
            }
        }
        return null
    }

    private fun readSingers(item: JSONObject): String {
        val value = item.opt("singer")
        if (value is JSONArray) return joinSingerArray(value)
        item.optJSONArray("singers")?.let { return joinSingerArray(it) }
        return if (value is String) value else item.optString("singername", "")
    }

    private fun joinSingerArray(arr: JSONArray): String {
        val names = ArrayList<String>(arr.length())
        for (i in 0 until arr.length()) {
            val name = when (val elem = arr.opt(i)) {
                is JSONObject -> elem.optString("name", "")
                is String -> elem
                else -> ""
            }
            if (name.isNotBlank()) names += name
        }
        return names.joinToString("/")
    }

    private fun getText(url: String): String? = runCatching {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", UA_BROWSER)
            .header("Referer", "https://y.qq.com/")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) null else resp.body.readTextBounded()
        }
    }.onFailure { NetworkDiag.d(name, "GET failed: ${it.message}") }.getOrNull()

    private fun postJson(url: String, body: String, userAgent: String): String? = runCatching {
        val req = Request.Builder()
            .url(url)
            .post(body.toRequestBody(JSON_MEDIA))
            .header("User-Agent", userAgent)
            .header("Referer", "https://y.qq.com/")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) null else resp.body.readTextBounded()
        }
    }.onFailure { NetworkDiag.d(name, "POST failed: ${it.message}") }.getOrNull()

    private companion object {
        const val URL_PRIMARY = "https://u.y.qq.com/cgi-bin/musicu.fcg"
        const val URL_FALLBACK = "https://shu6.y.qq.com/cgi-bin/musicu.fcg"
        const val UA_DESKTOP = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) QQMusic/18.73"
        const val UA_MOBILE = "QQMusic/12.0.0.0 (Android)"
        const val UA_BROWSER = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36"
        val CLIENT_PROFILES = listOf(
            Triple("19", "1873", UA_DESKTOP),
            Triple("11", "120000", UA_MOBILE),
        )
        val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }
}

class KuGouLyricProvider(
    private val client: OkHttpClient = HttpClients.standard,
) : OnlineLyricProvider {
    override val name: String = "KuGou"
    override val catalog: LyricCatalog = LyricCatalog.KUGOU
    override val supportsWordTimed: Boolean = true

    override fun extractCacheKey(doc: LyricDoc, identity: TrackIdentity): String? =
        doc.lyricId?.removePrefix("kugou:")?.takeIf { it.isNotBlank() && it != "kw" }

    override fun fetchFromCache(providerKey: String, identity: TrackIdentity, cache: LyricCacheStore): LyricDoc? {
        val cached = cache.getText(LyricCacheStore.NS_KUGOU, providerKey) ?: return null
        val parsed = tryParseKrc(cached, identity, "kugou:$providerKey")
        if (parsed == null) cache.delete(LyricCacheStore.NS_KUGOU, providerKey)
        return parsed
    }

    override fun fetch(identity: TrackIdentity, cache: LyricCacheStore?): LyricOutcome {
        val hashes = ArrayList<String>()
        CatalogIds.lyricId(identity, LyricCatalog.KUGOU, CatalogIds::kugouHash)?.let { hashes += it }
        if (hashes.isEmpty()) {
            hashes += searchHashes(identity)
        }

        var lastError: Throwable? = null
        for (hash in hashes) {
            val cached = cache?.getText(LyricCacheStore.NS_KUGOU, hash)
            if (cached != null) {
                val parsed = tryParseKrc(cached, identity, "kugou:$hash")
                if (parsed != null) return LyricOutcome.Success(parsed)
                cache.delete(LyricCacheStore.NS_KUGOU, hash)
            }
            val payloads = downloadKrcCandidates(hash, identity)
            for (payload in payloads) {
                try {
                    val doc = tryParseKrc(payload, identity, "kugou:$hash")
                    if (doc != null) {
                        cache?.putAsync(LyricCacheStore.NS_KUGOU, hash, payload)
                        return LyricOutcome.Success(doc)
                    }
                } catch (t: Throwable) {
                    lastError = t
                }
            }
        }

        // Fallback: keyword-only KRC search on krcs.kugou.com when song hash search misses.
        if (identity.title.isNotBlank()) {
            val fallbackPayloads = downloadKrcCandidates(hash = null, identity = identity)
            for (payload in fallbackPayloads) {
                try {
                    val doc = tryParseKrc(payload, identity, "kugou:kw")
                    if (doc != null) return LyricOutcome.Success(doc)
                } catch (t: Throwable) {
                    lastError = t
                }
            }
        }
        return LyricOutcome.TransientFailure(lastError)
    }

    private fun tryParseKrc(payload: String, identity: TrackIdentity, lyricId: String) =
        runCatching {
            val bytes = PayloadBytes.decode(payload)
            if (bytes.isEmpty()) null
            else LyricPipeline.parse(
                LyricRequest(
                    format = LyricFormat.KRC,
                    bytes = bytes,
                    title = identity.title,
                    artist = identity.artist,
                    durationMs = identity.durationMs,
                    lyricId = lyricId,
                )
            )?.takeIf { !it.isEmpty }
        }.getOrNull()

    private fun searchHashes(identity: TrackIdentity): List<String> {
        if (identity.title.isBlank()) return emptyList()
        val kw = if (identity.artist.isBlank()) identity.title else "${identity.title} ${identity.artist}"
        val primary = querySearchHashes(kw, identity)
        if (primary.isNotEmpty()) return primary
        if (identity.artist.isNotBlank()) {
            return querySearchHashes(identity.title, identity)
        }
        return emptyList()
    }

    private fun querySearchHashes(keyword: String, identity: TrackIdentity): List<String> {
        val url = "https://mobileservice.kugou.com/api/v3/search/song?format=json&page=1&pagesize=8&keyword=" +
            URLEncoder.encode(keyword, StandardCharsets.UTF_8.name())
        val raw = getText(url) ?: return emptyList()
        val info = runCatching { JSONObject(raw).optJSONObject("data")?.optJSONArray("info") }.getOrNull()
            ?: return emptyList()

        val accepted = ArrayList<Pair<String, Double>>()
        val debugList = ArrayList<String>(info.length())
        for (i in 0 until info.length()) {
            val item = info.optJSONObject(i) ?: continue
            val hash = CatalogIds.kugouHash(item.optString("hash", "")) ?: continue
            val candTitle = item.optString("songname", "")
            val candArtist = item.optString("singername", "")
            val candDur = item.optLong("duration", 0L) * 1000L
            val score = LyricScorer.scoreCandidate(
                identity.title,
                identity.artist,
                identity.durationMs,
                candTitle,
                candArtist,
                candDur,
            )
            debugList += "\"$candTitle\"/\"$candArtist\"/${candDur / 1000}s=${formatScore(score)}"
            if (score > LyricScorer.MIN_ACCEPT_SCORE) {
                accepted += hash to score
            }
        }
        NetworkDiag.d(
            name,
            "Search \"$keyword\" -> accepted=${accepted.size}/${info.length()}: ${debugList.take(4).joinToString(" | ")}",
        )
        return accepted.sortedByDescending { it.second }.map { it.first }
    }

    private fun downloadKrcCandidates(hash: String?, identity: TrackIdentity): List<String> {
        val kwRaw = if (identity.artist.isBlank()) identity.title else "${identity.artist} - ${identity.title}"
        val encodedKw = URLEncoder.encode(kwRaw, StandardCharsets.UTF_8.name())
        val hashParam = if (!hash.isNullOrBlank()) "&hash=$hash" else ""
        val durParam = if (identity.durationMs > 0L) "&duration=${identity.durationMs}" else ""
        val searchUrl = "https://krcs.kugou.com/search?ver=1&man=yes&client=mobi&keyword=$encodedKw$durParam$hashParam"
        val searchRaw = getText(searchUrl) ?: return emptyList()
        val candidates = runCatching { JSONObject(searchRaw).optJSONArray("candidates") }.getOrNull()
            ?: return emptyList()
        if (candidates.length() == 0) return emptyList()

        // Prefer word-by-word KRC (krctype == 1) and higher candidate score.
        val ranked = ArrayList<JSONObject>(candidates.length())
        for (i in 0 until candidates.length()) {
            candidates.optJSONObject(i)?.let { ranked += it }
        }
        ranked.sortWith(
            compareByDescending<JSONObject> { it.optInt("krctype", 0) == 1 }
                .thenByDescending { it.optInt("score", 0) }
        )

        val payloads = ArrayList<String>(3)
        for (cand in ranked.take(3)) {
            val id = cand.optString("id", "")
            val key = cand.optString("accesskey", "")
            if (id.isEmpty() || key.isEmpty()) continue
            val dlUrl = "https://krcs.kugou.com/download?ver=1&client=mobi" +
                "&id=${URLEncoder.encode(id, StandardCharsets.UTF_8.name())}" +
                "&accesskey=${URLEncoder.encode(key, StandardCharsets.UTF_8.name())}" +
                "&fmt=krc&charset=utf8"
            val dlRaw = getText(dlUrl) ?: continue
            val content = runCatching { JSONObject(dlRaw).optString("content", "").ifBlank { null } }.getOrNull()
            if (content != null) payloads += content
        }
        return payloads
    }

    private fun getText(url: String): String? = runCatching {
        val req = Request.Builder().url(url).header("User-Agent", "KuGou2012-7093-Android601").build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) null else resp.body.readTextBounded()
        }
    }.onFailure { NetworkDiag.d(name, "GET failed: ${it.message}") }.getOrNull()
}

class NeteaseLyricProvider(
    private val client: OkHttpClient = HttpClients.standard,
) : OnlineLyricProvider {
    override val name: String = "Netease"
    override val catalog: LyricCatalog = LyricCatalog.NETEASE
    override val supportsWordTimed: Boolean = false

    override fun extractCacheKey(doc: LyricDoc, identity: TrackIdentity): String? =
        doc.lyricId?.removePrefix("netease:")?.takeIf { it.isNotBlank() }

    override fun fetchFromCache(providerKey: String, identity: TrackIdentity, cache: LyricCacheStore): LyricDoc? {
        val cached = cache.getText(LyricCacheStore.NS_NETEASE, providerKey) ?: return null
        val payload = runCatching { JSONObject(cached) }.getOrNull()
        if (payload == null || !hasMainChannel(payload)) {
            cache.delete(LyricCacheStore.NS_NETEASE, providerKey)
            return null
        }
        val doc = parseNeteasePayload(payload, providerKey, identity)
        if (doc == null) cache.delete(LyricCacheStore.NS_NETEASE, providerKey)
        return doc
    }

    override fun fetch(identity: TrackIdentity, cache: LyricCacheStore?): LyricOutcome {
        val directId = CatalogIds.lyricId(identity, LyricCatalog.NETEASE, CatalogIds::neteaseSongId)
        val songIds = if (directId != null) {
            listOf(directId)
        } else {
            searchRankedSongIds(identity)
        }
        if (songIds.isEmpty()) return LyricOutcome.TransientFailure(null)

        var sawNoLyrics = false
        for (songId in songIds) {
            val payload = fetchPayload(songId, cache) ?: continue
            if (payload.optBoolean("nolyric", false)) {
                sawNoLyrics = true
                continue
            }
            val doc = parseNeteasePayload(payload, songId.toString(), identity)
            if (doc != null) {
                return LyricOutcome.Success(doc)
            }
        }
        return if (sawNoLyrics) {
            LyricOutcome.NoLyrics("netease: nolyric")
        } else {
            LyricOutcome.TransientFailure(null)
        }
    }

    private fun parseNeteasePayload(payload: JSONObject, songId: String, identity: TrackIdentity): LyricDoc? {
        val main = lyricText(payload, "yrc").ifBlank { lyricText(payload, "lrc") }
        if (main.isBlank()) return null
        val trans = lyricText(payload, "ytlrc").ifBlank { lyricText(payload, "tlyric") }
        val roma = lyricText(payload, "yromalrc").ifBlank { lyricText(payload, "romalrc") }
        return runCatching {
            LyricPipeline.parse(
                LyricRequest(
                    format = LyricFormat.GENERAL,
                    text = main,
                    translationText = trans.ifBlank { null },
                    phoneticText = roma.ifBlank { null },
                    title = identity.title,
                    artist = identity.artist,
                    durationMs = identity.durationMs,
                    lyricId = "netease:$songId",
                )
            )
        }.getOrNull()?.takeIf { !it.isEmpty }
    }

    private fun fetchPayload(songId: Long, cache: LyricCacheStore?): JSONObject? {
        cache?.getText(LyricCacheStore.NS_NETEASE, songId.toString())?.let { cached ->
            val obj = runCatching { JSONObject(cached) }.getOrNull()
            if (obj != null && hasMainChannel(obj)) return obj
            cache.delete(LyricCacheStore.NS_NETEASE, songId.toString())
        }

        val v1 = postForm(URL_V1, "id=$songId&cp=false&tv=0&lv=0&rv=0&kv=0&yv=0&ytv=0&yrv=0")
        if (v1 != null) {
            if (v1.optBoolean("nolyric", false)) return v1
            if (hasMainChannel(v1)) {
                cache?.putAsync(LyricCacheStore.NS_NETEASE, songId.toString(), v1.toString())
                return v1
            }
        }

        val legacy = getJson("$URL_LEGACY?id=$songId&lv=1&kv=1&tv=-1&rv=1")
        if (legacy != null) {
            if (legacy.optBoolean("nolyric", false)) return legacy
            if (hasMainChannel(legacy)) {
                cache?.putAsync(LyricCacheStore.NS_NETEASE, songId.toString(), legacy.toString())
                return legacy
            }
        }
        return legacy ?: v1
    }

    private fun searchRankedSongIds(identity: TrackIdentity): List<Long> {
        if (identity.title.isBlank()) return emptyList()
        val kw = if (identity.artist.isBlank()) identity.title else "${identity.title} ${identity.artist}"
        val primary = querySearch(URL_SEARCH, kw, identity)
        if (primary.isNotEmpty()) return primary
        val cloud = querySearch(URL_CLOUDSEARCH, kw, identity)
        if (cloud.isNotEmpty()) return cloud
        if (identity.artist.isNotBlank()) {
            return querySearch(URL_CLOUDSEARCH, identity.title, identity)
        }
        return emptyList()
    }

    private fun querySearch(baseUrl: String, keyword: String, identity: TrackIdentity): List<Long> {
        val encoded = URLEncoder.encode(keyword, StandardCharsets.UTF_8.name())
        val json = getJson("$baseUrl?s=$encoded&type=1&limit=8") ?: return emptyList()
        val songs = json.optJSONObject("result")?.optJSONArray("songs") ?: return emptyList()

        val scored = ArrayList<Pair<Long, Double>>()
        val debugList = ArrayList<String>(songs.length())
        for (i in 0 until songs.length()) {
            val song = songs.optJSONObject(i) ?: continue
            val id = song.optLong("id", 0L)
            if (id <= 0L) continue
            val candTitle = song.optString("name", "")
            val candArtist = joinArtists(song.optJSONArray("artists") ?: song.optJSONArray("ar"))
            val candDur = song.optLong("duration", song.optLong("dt", 0L))
            val score = LyricScorer.scoreCandidate(
                identity.title,
                identity.artist,
                identity.durationMs,
                candTitle,
                candArtist,
                candDur,
            )
            debugList += "\"$candTitle\"/\"$candArtist\"/${candDur / 1000}s=${formatScore(score)}"
            if (score > LyricScorer.MIN_ACCEPT_SCORE) {
                scored += id to score
            }
        }
        NetworkDiag.d(
            name,
            "Search \"$keyword\" -> accepted=${scored.size}/${songs.length()}: ${debugList.take(4).joinToString(" | ")}",
        )
        return scored.sortedByDescending { it.second }.map { it.first }
    }

    private fun joinArtists(arr: JSONArray?): String {
        if (arr == null) return ""
        val names = ArrayList<String>(arr.length())
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.optString("name", "")?.takeIf { it.isNotBlank() }?.let { names += it }
        }
        return names.joinToString("/")
    }

    private fun hasMainChannel(payload: JSONObject): Boolean =
        lyricText(payload, "yrc").isNotBlank() || lyricText(payload, "lrc").isNotBlank()

    private fun lyricText(payload: JSONObject, key: String): String =
        payload.optJSONObject(key)?.optString("lyric", "").orEmpty()

    private fun postForm(url: String, body: String): JSONObject? = runCatching {
        val req = Request.Builder()
            .url(url)
            .post(body.toRequestBody(FORM_MEDIA))
            .header("User-Agent", USER_AGENT)
            .header("Referer", "https://music.163.com")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) null else JSONObject(resp.body.readTextBounded())
        }
    }.onFailure { NetworkDiag.d(name, "POST failed: ${it.message}") }.getOrNull()

    private fun getJson(url: String): JSONObject? = runCatching {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Referer", "https://music.163.com")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) null else JSONObject(resp.body.readTextBounded())
        }
    }.onFailure { NetworkDiag.d(name, "GET failed: ${it.message}") }.getOrNull()

    private companion object {
        const val URL_V1 = "https://interface3.music.163.com/api/song/lyric/v1"
        const val URL_LEGACY = "https://music.163.com/api/song/lyric"
        const val URL_SEARCH = "https://music.163.com/api/search/get"
        const val URL_CLOUDSEARCH = "https://music.163.com/api/cloudsearch/pc"
        const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120.0.0.0 Safari/537.36"
        val FORM_MEDIA = "application/x-www-form-urlencoded; charset=utf-8".toMediaType()
    }
}

class LrcLibLyricProvider(
    private val client: OkHttpClient = HttpClients.standard,
) : OnlineLyricProvider {
    override val name: String = "LRCLIB"
    override val catalog: LyricCatalog = LyricCatalog.LRCLIB
    override val supportsWordTimed: Boolean = false

    override fun extractCacheKey(doc: LyricDoc, identity: TrackIdentity): String? =
        if (identity.title.isBlank()) null else cacheKeyFor(identity)

    override fun fetchFromCache(providerKey: String, identity: TrackIdentity, cache: LyricCacheStore): LyricDoc? {
        val cached = cache.getText(LyricCacheStore.NS_LRCLIB, providerKey) ?: return null
        val obj = runCatching { JSONObject(cached) }.getOrNull()
        val synced = obj?.optString("syncedLyrics", "").orEmpty()
        if (synced.isNotBlank()) {
            val doc = runCatching {
                LyricPipeline.parse(
                    LyricRequest(
                        format = LyricFormat.GENERAL,
                        text = synced,
                        title = identity.title,
                        artist = identity.artist,
                        durationMs = identity.durationMs,
                        lyricId = "lrclib:$providerKey",
                    )
                )
            }.getOrNull()
            if (doc != null && !doc.isEmpty) return doc
        }
        cache.delete(LyricCacheStore.NS_LRCLIB, providerKey)
        return null
    }

    override fun fetch(identity: TrackIdentity, cache: LyricCacheStore?): LyricOutcome {
        if (identity.title.isBlank()) return LyricOutcome.Unsupported("lrclib: blank title")
        val cacheKey = cacheKeyFor(identity)

        cache?.let { store ->
            fetchFromCache(cacheKey, identity, store)?.let { return LyricOutcome.Success(it) }
        }

        val q = URLEncoder.encode(
            if (identity.artist.isBlank()) identity.title else "${identity.title} ${identity.artist}",
            StandardCharsets.UTF_8.name(),
        )
        val req = Request.Builder()
            .url("https://lrclib.net/api/search?q=$q")
            .header("User-Agent", "SuperLyricX/1.0 (Android)")
            .build()

        val raw = try {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
                resp.body.readTextBounded()
            }
        } catch (t: Throwable) {
            return LyricOutcome.TransientFailure(t)
        }

        val items = runCatching { JSONArray(raw) }.getOrNull() ?: return LyricOutcome.TransientFailure(null)
        val scored = ArrayList<Pair<JSONObject, Double>>()
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val candTitle = item.optString("trackName", "")
            val candArtist = item.optString("artistName", "")
            val candDur = (item.optDouble("duration", 0.0) * 1000.0).toLong()
            val score = LyricScorer.scoreCandidate(
                identity.title,
                identity.artist,
                identity.durationMs,
                candTitle,
                candArtist,
                candDur,
            )
            if (score > LyricScorer.MIN_ACCEPT_SCORE) {
                scored += item to score
            }
        }
        val ordered = scored.sortedByDescending { it.second }.map { it.first }
        for (item in ordered) {
            if (item.optBoolean("instrumental", false)) {
                return LyricOutcome.NoLyrics("lrclib: instrumental")
            }
            val synced = item.optString("syncedLyrics", "")
            if (synced.isBlank()) continue
            val doc = runCatching {
                LyricPipeline.parse(
                    LyricRequest(
                        format = LyricFormat.GENERAL,
                        text = synced,
                        title = identity.title,
                        artist = identity.artist,
                        durationMs = identity.durationMs,
                        lyricId = "lrclib:${item.optLong("id", 0L)}",
                    )
                )
            }.getOrNull()
            if (doc != null && !doc.isEmpty) {
                cache?.putAsync(LyricCacheStore.NS_LRCLIB, cacheKey, item.toString())
                return LyricOutcome.Success(doc)
            }
        }
        return LyricOutcome.TransientFailure(null)
    }

    private fun cacheKeyFor(identity: TrackIdentity): String =
        "${identity.title}_${identity.artist}_${identity.durationMs / 1000L}"
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .take(80)
}

private fun formatScore(score: Double): String = String.format(Locale.US, "%.1f", score)
