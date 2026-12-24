package com.hchen.superlyricx.network.lyric

import com.hchen.superlyricx.kernel.catalog.CatalogIds
import com.hchen.superlyricx.kernel.catalog.LyricCatalog
import com.hchen.superlyricx.kernel.decode.PayloadBytes
import com.hchen.superlyricx.kernel.decode.QrcCipher
import com.hchen.superlyricx.kernel.identity.TrackIdentity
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

interface OnlineLyricProvider {
    val name: String
    val catalog: LyricCatalog
    fun fetch(identity: TrackIdentity, cache: LyricCacheStore?): LyricOutcome
}

/**
 * Multi-source online lyric recall with strict scoring and non-falsifying outcome semantics.
 *
 * Never turns a search miss, network error, or parse failure into [LyricOutcome.NoLyrics].
 */
class MultiSourceLyricFetcher(
    private val providers: List<OnlineLyricProvider> = defaultProviders(),
    private val cache: LyricCacheStore? = null,
) {
    fun fetch(identity: TrackIdentity, isCancelled: () -> Boolean = { false }): LyricOutcome {
        if (identity.title.isBlank() && identity.catalogId == null) {
            return LyricOutcome.Unsupported("empty identity")
        }

        // Prioritize the provider matching a known catalogId (e.g., from NetEase AFP recognition).
        val preferredCatalog = identity.catalogId?.catalog
        val ordered = if (preferredCatalog != null) {
            providers.sortedByDescending { it.catalog == preferredCatalog }
        } else {
            providers
        }

        var explicitNoLyrics: LyricOutcome.NoLyrics? = null
        var lastFailure: Throwable? = null

        for (provider in ordered) {
            if (isCancelled()) return LyricOutcome.TransientFailure(null)
            when (val outcome = runCatching { provider.fetch(identity, cache) }
                .getOrElse { LyricOutcome.TransientFailure(it) }) {
                is LyricOutcome.Success -> return outcome
                is LyricOutcome.NoLyrics -> {
                    if (explicitNoLyrics == null) explicitNoLyrics = outcome
                }

                is LyricOutcome.TransientFailure -> {
                    outcome.cause?.let { lastFailure = it }
                }

                is LyricOutcome.Unsupported -> Unit
            }
        }

        // Only return NoLyrics if at least one provider explicitly confirmed instrumental/no-lyrics
        // and no transient failure masked another source, or if all tried providers agreed.
        if (explicitNoLyrics != null && lastFailure == null) {
            return explicitNoLyrics
        }
        return LyricOutcome.TransientFailure(lastFailure)
    }

    companion object {
        @JvmStatic
        fun createDefault(cache: LyricCacheStore? = null): MultiSourceLyricFetcher =
            MultiSourceLyricFetcher(defaultProviders(HttpClients.standard), cache)

        fun defaultProviders(client: OkHttpClient = HttpClients.standard): List<OnlineLyricProvider> = listOf(
            NeteaseLyricProvider(client),
            KuGouLyricProvider(client),
            QqLyricProvider(client),
            LrcLibLyricProvider(client),
        )
    }
}

class NeteaseLyricProvider(
    private val client: OkHttpClient = HttpClients.standard,
) : OnlineLyricProvider {
    override val name: String = "Netease"
    override val catalog: LyricCatalog = LyricCatalog.NETEASE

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
            val main = lyricText(payload, "yrc").ifBlank { lyricText(payload, "lrc") }
            if (main.isBlank()) continue
            val trans = lyricText(payload, "ytlrc").ifBlank { lyricText(payload, "tlyric") }
            val roma = lyricText(payload, "yromalrc").ifBlank { lyricText(payload, "romalrc") }

            val doc = runCatching {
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
            }.getOrNull()

            if (doc != null && !doc.isEmpty) {
                return LyricOutcome.Success(doc)
            }
        }
        return if (sawNoLyrics) {
            LyricOutcome.NoLyrics("netease: nolyric")
        } else {
            LyricOutcome.TransientFailure(null)
        }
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
        val encoded = URLEncoder.encode(kw, StandardCharsets.UTF_8.name())
        val json = getJson("$URL_SEARCH?s=$encoded&type=1&limit=8") ?: return emptyList()
        val songs = json.optJSONObject("result")?.optJSONArray("songs") ?: return emptyList()

        val scored = ArrayList<Pair<Long, Double>>()
        for (i in 0 until songs.length()) {
            val song = songs.optJSONObject(i) ?: continue
            val id = song.optLong("id", 0L)
            if (id <= 0L) continue
            val candTitle = song.optString("name", "")
            val candArtist = joinArtists(song.optJSONArray("artists"))
            val candDur = song.optLong("duration", 0L)
            val score = LyricScorer.scoreCandidate(
                identity.title,
                identity.artist,
                identity.durationMs,
                candTitle,
                candArtist,
                candDur,
            )
            if (score > LyricScorer.MIN_ACCEPT_SCORE) {
                scored += id to score
            }
        }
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
        const val USER_AGENT = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36"
        val FORM_MEDIA = "application/x-www-form-urlencoded; charset=utf-8".toMediaType()
    }
}

class KuGouLyricProvider(
    private val client: OkHttpClient = HttpClients.standard,
) : OnlineLyricProvider {
    override val name: String = "KuGou"
    override val catalog: LyricCatalog = LyricCatalog.KUGOU

    override fun fetch(identity: TrackIdentity, cache: LyricCacheStore?): LyricOutcome {
        val hashes = ArrayList<String>()
        CatalogIds.lyricId(identity, LyricCatalog.KUGOU, CatalogIds::kugouHash)?.let { hashes += it }
        if (hashes.isEmpty()) {
            hashes += searchHashes(identity)
        }
        if (hashes.isEmpty()) return LyricOutcome.TransientFailure(null)

        var lastError: Throwable? = null
        for (hash in hashes) {
            val cached = cache?.getText(LyricCacheStore.NS_KUGOU, hash)
            try {
                val payload = cached ?: downloadKrc(hash, identity.durationMs) ?: continue
                val bytes = PayloadBytes.decode(payload)
                if (bytes.isEmpty()) continue
                val doc = LyricPipeline.parse(
                    LyricRequest(
                        format = LyricFormat.KRC,
                        bytes = bytes,
                        title = identity.title,
                        artist = identity.artist,
                        durationMs = identity.durationMs,
                        lyricId = "kugou:$hash",
                    )
                )
                if (doc != null && !doc.isEmpty) {
                    if (cached == null) cache?.putAsync(LyricCacheStore.NS_KUGOU, hash, payload)
                    return LyricOutcome.Success(doc)
                }
            } catch (t: Throwable) {
                lastError = t
                if (cached != null) cache.delete(LyricCacheStore.NS_KUGOU, hash)
            }
        }
        return LyricOutcome.TransientFailure(lastError)
    }

    private fun searchHashes(identity: TrackIdentity): List<String> {
        if (identity.title.isBlank()) return emptyList()
        val kw = if (identity.artist.isBlank()) identity.title else "${identity.title} ${identity.artist}"
        val url = "https://mobileservice.kugou.com/api/v3/search/song?format=json&page=1&pagesize=6&keyword=" +
            URLEncoder.encode(kw, StandardCharsets.UTF_8.name())
        val raw = getText(url) ?: return emptyList()
        val info = runCatching { JSONObject(raw).optJSONObject("data")?.optJSONArray("info") }.getOrNull()
            ?: return emptyList()

        val accepted = ArrayList<Pair<String, Double>>()
        for (i in 0 until info.length()) {
            val item = info.optJSONObject(i) ?: continue
            val hash = CatalogIds.kugouHash(item.optString("hash", "")) ?: continue
            val score = LyricScorer.scoreCandidate(
                identity.title,
                identity.artist,
                identity.durationMs,
                item.optString("songname", ""),
                item.optString("singername", ""),
                item.optLong("duration", 0L) * 1000L,
            )
            if (score > LyricScorer.MIN_ACCEPT_SCORE) {
                accepted += hash to score
            }
        }
        return accepted.sortedByDescending { it.second }.map { it.first }
    }

    private fun downloadKrc(hash: String, durationMs: Long): String? {
        val searchRaw = getText("https://krcs.kugou.com/search?ver=1&man=yes&client=mobi&keyword=&duration=$durationMs&hash=$hash")
            ?: return null
        val first = runCatching { JSONObject(searchRaw).optJSONArray("candidates")?.optJSONObject(0) }.getOrNull()
            ?: return null
        val id = first.optString("id", "")
        val key = first.optString("accesskey", "")
        if (id.isEmpty() || key.isEmpty()) return null
        val dlUrl = "https://krcs.kugou.com/download?ver=1&client=mobi" +
            "&id=${URLEncoder.encode(id, StandardCharsets.UTF_8.name())}" +
            "&accesskey=${URLEncoder.encode(key, StandardCharsets.UTF_8.name())}" +
            "&fmt=krc&charset=utf8"
        val dlRaw = getText(dlUrl) ?: return null
        return runCatching { JSONObject(dlRaw).optString("content", "").ifBlank { null } }.getOrNull()
    }

    private fun getText(url: String): String? = runCatching {
        val req = Request.Builder().url(url).header("User-Agent", "KuGou2012-7093-Android601").build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) null else resp.body.readTextBounded()
        }
    }.getOrNull()
}

class QqLyricProvider(
    private val client: OkHttpClient = HttpClients.standard,
) : OnlineLyricProvider {
    override val name: String = "QQMusic"
    override val catalog: LyricCatalog = LyricCatalog.QQ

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
                val lyricRaw = data.optString("lyric", "")
                if (lyricRaw.isEmpty()) continue
                val mainText = decryptField(lyricRaw) ?: continue
                val transText = runCatching { decryptField(data.optString("trans", "")) }.getOrNull()
                val romaText = runCatching { decryptField(data.optString("roma", "")) }.getOrNull()

                val doc = LyricPipeline.parse(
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
                )
                if (doc != null && !doc.isEmpty) {
                    if (cached == null) cache?.putAsync(LyricCacheStore.NS_QQ, mid, data.toString())
                    return LyricOutcome.Success(doc)
                }
            } catch (t: Throwable) {
                lastError = t
                if (cached != null) cache.delete(LyricCacheStore.NS_QQ, mid)
            }
        }
        return LyricOutcome.TransientFailure(lastError)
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
                    put("query", kw)
                    put("search_type", 0)
                    put("num_per_page", 6)
                    put("page_num", 1)
                    put("grp", 1)
                })
            })
        }
        val raw = postJson(URL_PRIMARY, payload.toString()) ?: return emptyList()
        val body = runCatching {
            JSONObject(raw).optJSONObject("req_0")?.optJSONObject("data")?.optJSONObject("body")
        }.getOrNull() ?: return emptyList()

        val songs = body.optJSONArray("item_song")
            ?: body.optJSONObject("song")?.optJSONArray("list")
            ?: return emptyList()

        val scored = ArrayList<Triple<String, Long, Double>>()
        for (i in 0 until songs.length()) {
            val item = songs.optJSONObject(i) ?: continue
            val mid = item.optString("mid", item.optString("songmid", ""))
            if (mid.isEmpty()) continue
            val songId = item.optLong("id", item.optLong("songid", 0L))
            val title = item.optString("title", item.optString("songname", ""))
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
            if (score > LyricScorer.MIN_ACCEPT_SCORE) {
                scored += Triple(mid, songId, score)
            }
        }
        return scored.sortedByDescending { it.third }.map { it.first to it.second }
    }

    private fun fetchLyricData(mid: String, songId: Long): JSONObject? {
        val body = JSONObject().apply {
            put("comm", JSONObject().apply {
                put("ct", "19")
                put("cv", "1873")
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
        val raw = postJson(URL_PRIMARY, body.toString()) ?: return null
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        val req0 = root.optJSONObject("req_0")
        val code = req0?.optInt("code", 0) ?: root.optInt("code", 0)
        if (code != 0) return null
        return req0?.optJSONObject("data") ?: root.optJSONObject("data")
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

    private fun postJson(url: String, body: String): String? = runCatching {
        val req = Request.Builder()
            .url(url)
            .post(body.toRequestBody(JSON_MEDIA))
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) QQMusic/18.73")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) null else resp.body.readTextBounded()
        }
    }.getOrNull()

    private companion object {
        const val URL_PRIMARY = "https://u.y.qq.com/cgi-bin/musicu.fcg"
        val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }
}

class LrcLibLyricProvider(
    private val client: OkHttpClient = HttpClients.standard,
) : OnlineLyricProvider {
    override val name: String = "LRCLIB"
    override val catalog: LyricCatalog = LyricCatalog.LRCLIB

    override fun fetch(identity: TrackIdentity, cache: LyricCacheStore?): LyricOutcome {
        if (identity.title.isBlank()) return LyricOutcome.Unsupported("lrclib: blank title")
        val cacheKey = "${identity.title}_${identity.artist}_${identity.durationMs / 1000L}"
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .take(80)

        cache?.getText(LyricCacheStore.NS_LRCLIB, cacheKey)?.let { cached ->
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
                            lyricId = "lrclib:$cacheKey",
                        )
                    )
                }.getOrNull()
                if (doc != null && !doc.isEmpty) return LyricOutcome.Success(doc)
            }
            cache.delete(LyricCacheStore.NS_LRCLIB, cacheKey)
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
}
