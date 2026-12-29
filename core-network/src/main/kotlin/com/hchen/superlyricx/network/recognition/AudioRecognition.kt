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

package com.hchen.superlyricx.network.recognition

import com.hchen.superlyricx.fingerprint.FingerprintBundle
import com.hchen.superlyricx.fingerprint.dsp.AudioPcmUtils
import com.hchen.superlyricx.kernel.catalog.CatalogId
import com.hchen.superlyricx.kernel.catalog.LyricCatalog
import com.hchen.superlyricx.network.cache.LyricCacheStore
import com.hchen.superlyricx.network.http.HttpClients
import com.hchen.superlyricx.network.http.NetworkDiag
import com.hchen.superlyricx.network.http.readTextBounded
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.min

enum class RecognitionEngineMode {
    SHAZAM,
    NETEASE_AFP,
    DUAL,
    OFF,
}

data class RecognitionRequest(
    val pcmMono16k: FloatArray,
    val sampleRate: Int = 16_000,
    val bundle: FingerprintBundle,
    val capturedPlaybackPositionMs: Long,
    val captureStartWallMs: Long,
    val cacheKey: String? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is RecognitionRequest) return false
        return sampleRate == other.sampleRate &&
            bundle == other.bundle &&
            capturedPlaybackPositionMs == other.capturedPlaybackPositionMs &&
            captureStartWallMs == other.captureStartWallMs &&
            cacheKey == other.cacheKey &&
            pcmMono16k.contentEquals(other.pcmMono16k)
    }

    override fun hashCode(): Int {
        var result = pcmMono16k.contentHashCode()
        result = 31 * result + sampleRate
        result = 31 * result + bundle.hashCode()
        result = 31 * result + capturedPlaybackPositionMs.hashCode()
        result = 31 * result + captureStartWallMs.hashCode()
        result = 31 * result + (cacheKey?.hashCode() ?: 0)
        return result
    }
}

data class RecognitionResult(
    val title: String,
    val artist: String,
    val album: String = "",
    val durationMs: Long = 0L,
    val sourceTrackId: String? = null,
    val sourceCatalog: LyricCatalog? = null,
    val matchOffsetMs: Long? = null,
    val confidence: Double = 1.0,
    val providerName: String = "",
) {
    fun toCatalogId(): CatalogId? {
        val id = sourceTrackId?.takeIf { it.isNotBlank() } ?: return null
        val cat = sourceCatalog ?: return null
        return CatalogId(cat, id)
    }

    fun toJsonString(): String = JSONObject().apply {
        put("title", title)
        put("artist", artist)
        put("album", album)
        put("durationMs", durationMs)
        if (sourceTrackId != null) put("sourceTrackId", sourceTrackId)
        if (sourceCatalog != null) put("sourceCatalog", sourceCatalog.name)
        if (matchOffsetMs != null) put("matchOffsetMs", matchOffsetMs)
        put("confidence", confidence)
        put("providerName", providerName)
    }.toString()

    companion object {
        fun fromJsonString(raw: String): RecognitionResult? = runCatching {
            val obj = JSONObject(raw)
            val title = obj.optString("title", "")
            if (title.isBlank()) return null
            val catName = obj.optString("sourceCatalog", "")
            val cat = catName.takeIf { it.isNotBlank() }?.let { runCatching { LyricCatalog.valueOf(it) }.getOrNull() }
            RecognitionResult(
                title = title,
                artist = obj.optString("artist", ""),
                album = obj.optString("album", ""),
                durationMs = obj.optLong("durationMs", 0L),
                sourceTrackId = obj.optString("sourceTrackId", "").ifBlank { null },
                sourceCatalog = cat,
                matchOffsetMs = if (obj.has("matchOffsetMs")) obj.optLong("matchOffsetMs") else null,
                confidence = obj.optDouble("confidence", 1.0),
                providerName = obj.optString("providerName", ""),
            )
        }.getOrNull()
    }
}

interface AudioRecognitionProvider {
    val name: String
    fun isConfigured(): Boolean = true
    fun recognize(request: RecognitionRequest): RecognitionResult?
}

/**
 * Per-provider circuit breaker with exponential backoff so unstable unofficial endpoints
 * never spam network requests or block playback.
 */
class ProviderCircuitBreaker(
    private val failureThreshold: Int = 3,
    private val baseCooldownMs: Long = 30_000L,
    private val maxCooldownMs: Long = 300_000L,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private data class State(
        var consecutiveFailures: Int = 0,
        var openUntilMs: Long = 0L,
    )

    private val states = ConcurrentHashMap<String, State>()

    fun allowRequest(providerName: String): Boolean {
        val state = states[providerName] ?: return true
        synchronized(state) {
            return clockMs() >= state.openUntilMs
        }
    }

    fun recordSuccess(providerName: String) {
        val state = states[providerName] ?: return
        synchronized(state) {
            state.consecutiveFailures = 0
            state.openUntilMs = 0L
        }
    }

    fun recordFailure(providerName: String) {
        val state = states.computeIfAbsent(providerName) { State() }
        synchronized(state) {
            state.consecutiveFailures++
            if (state.consecutiveFailures >= failureThreshold) {
                val exponent = (state.consecutiveFailures - failureThreshold).coerceAtMost(4)
                val cooldown = min(maxCooldownMs, baseCooldownMs shl exponent)
                state.openUntilMs = clockMs() + cooldown
            }
        }
    }
}

/**
 * Shazam Discovery v2 recognition provider using pure Kotlin SongRec signatures.
 */
class ShazamRecognitionProvider(
    private val client: OkHttpClient = HttpClients.standard,
) : AudioRecognitionProvider {
    override val name: String = "Shazam"

    override fun recognize(request: RecognitionRequest): RecognitionResult? {
        val sig = request.bundle.shazam ?: return null
        val uuid1 = UUID.randomUUID().toString().uppercase()
        val uuid2 = UUID.randomUUID().toString().lowercase()
        val url = "https://amp.shazam.com/discovery/v5/en/US/android/-/tag/$uuid1/$uuid2" +
            "?sync=true&webv3=true&sampling=true&connected=&shazamapiversion=v3&sharehub=true&video=v3"

        val nowMs = System.currentTimeMillis()
        val payload = JSONObject().apply {
            put("geolocation", JSONObject().apply {
                put("altitude", 300)
                put("latitude", 45)
                put("longitude", 2)
            })
            put("timestamp", nowMs)
            put("timezone", "Europe/Paris")
            put("signature", JSONObject().apply {
                put("samplems", sig.sampleMs)
                put("timestamp", nowMs)
                put("uri", sig.uri)
            })
        }

        val req = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .header("User-Agent", "Dalvik/2.1.0 (Linux; U; Android 14; Pixel 8 Build/AP2A)")
            .header("Content-Language", "en_US")
            .build()

        val raw = client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("Shazam HTTP ${resp.code}")
            resp.body.readTextBounded()
        }
        return parseResponse(raw)
    }

    internal fun parseResponse(raw: String): RecognitionResult? {
        val root = JSONObject(raw)
        val track = root.optJSONObject("track") ?: return null
        val title = track.optString("title", "").trim()
        if (title.isEmpty()) return null
        val artist = track.optString("subtitle", "").trim()
        val key = track.optString("key", "").ifBlank { null }

        var album = ""
        val sections = track.optJSONArray("sections")
        if (sections != null) {
            for (i in 0 until sections.length()) {
                val sec = sections.optJSONObject(i) ?: continue
                val meta = sec.optJSONArray("metadata") ?: continue
                for (j in 0 until meta.length()) {
                    val m = meta.optJSONObject(j) ?: continue
                    if (m.optString("title", "").equals("Album", ignoreCase = true)) {
                        album = m.optString("text", "")
                        break
                    }
                }
            }
        }

        var matchOffsetMs: Long? = null
        val matches = root.optJSONArray("matches")
        if (matches != null && matches.length() > 0) {
            val firstMatch = matches.optJSONObject(0)
            if (firstMatch != null && firstMatch.has("offset")) {
                val offsetSec = firstMatch.optDouble("offset", Double.NaN)
                if (offsetSec.isFinite() && offsetSec >= 0.0) {
                    matchOffsetMs = (offsetSec * 1000.0).toLong()
                }
            }
        }

        return RecognitionResult(
            title = title,
            artist = artist,
            album = album,
            sourceTrackId = key,
            sourceCatalog = LyricCatalog.SHAZAM,
            matchOffsetMs = matchOffsetMs,
            confidence = 0.95,
            providerName = name,
        )
    }

    private companion object {
        val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }
}

/**
 * NetEase AFP audio recognition provider (pure Kotlin landmark payload, zero WASM).
 */
class NeteaseAfpRecognitionProvider(
    private val client: OkHttpClient = HttpClients.standard,
) : AudioRecognitionProvider {
    override val name: String = "NeteaseAFP"

    override fun recognize(request: RecognitionRequest): RecognitionResult? {
        val sig = request.bundle.neteaseAfp ?: return null
        val form = "sessionId=${UUID.randomUUID()}" +
            "&algorithmCode=shazam_v2" +
            "&duration=${sig.durationSec}" +
            "&rawdata=${URLEncoder.encode(sig.encoded, StandardCharsets.UTF_8.name())}" +
            "&times=2&decrypt=1"

        val req = Request.Builder()
            .url("https://interface.music.163.com/api/music/audio/match")
            .post(form.toRequestBody(FORM_MEDIA))
            .header("Accept", "*/*")
            .header("Accept-Language", "zh-CN,zh-TW;q=0.9,zh;q=0.8")
            .header("Cache-Control", "no-cache")
            .header("Pragma", "no-cache")
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
            .header("Referer", "https://music.163.com")
            .build()

        val raw = client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("NeteaseAFP HTTP ${resp.code}")
            resp.body.readTextBounded()
        }
        return parseResponse(raw)
    }

    internal fun parseResponse(raw: String): RecognitionResult? {
        val root = JSONObject(raw)
        val resultArr = root.optJSONObject("data")?.optJSONArray("result") ?: return null
        if (resultArr.length() == 0) return null
        val best = resultArr.optJSONObject(0) ?: return null
        val song = best.optJSONObject("song") ?: return null

        val title = song.optString("name", "").trim()
        if (title.isEmpty()) return null
        val id = song.optLong("id", 0L).takeIf { it > 0L }?.toString()
        val durationMs = song.optLong("duration", 0L).takeIf { it > 0L } ?: song.optLong("dt", 0L)
        val album = song.optJSONObject("album")?.optString("name", "").orEmpty()
            .ifBlank { song.optJSONObject("al")?.optString("name", "").orEmpty() }

        val artists = song.optJSONArray("artists") ?: song.optJSONArray("ar")
        val artistNames = ArrayList<String>()
        if (artists != null) {
            for (i in 0 until artists.length()) {
                artists.optJSONObject(i)?.optString("name", "")?.takeIf { it.isNotBlank() }?.let { artistNames += it }
            }
        }

        val startTimeMs = if (best.has("startTime")) best.optLong("startTime", -1L).takeIf { it >= 0L } else null

        return RecognitionResult(
            title = title,
            artist = artistNames.joinToString("/"),
            album = album,
            durationMs = durationMs,
            sourceTrackId = id,
            sourceCatalog = if (id != null) LyricCatalog.NETEASE else null,
            matchOffsetMs = startTimeMs,
            confidence = 0.92,
            providerName = name,
        )
    }

    private companion object {
        val FORM_MEDIA = "application/x-www-form-urlencoded; charset=utf-8".toMediaType()
    }
}

/**
 * Optional official REST fallback recognition provider using a user-supplied AudD API key.
 * Encodes captured PCM into an in-memory WAV buffer (zero disk writes).
 */
class AudDRecognitionProvider(
    private val apiKeySupplier: () -> String,
    private val client: OkHttpClient = HttpClients.standard,
) : AudioRecognitionProvider {
    override val name: String = "AudD"

    override fun isConfigured(): Boolean = apiKeySupplier().trim().isNotEmpty()

    override fun recognize(request: RecognitionRequest): RecognitionResult? {
        val apiKey = apiKeySupplier().trim()
        if (apiKey.isEmpty()) return null

        val shorts = AudioPcmUtils.floatToShort(request.pcmMono16k)
        val wavBytes = AudioPcmUtils.encodeWavMono16Bit(shorts, request.sampleRate)

        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("api_token", apiKey)
            .addFormDataPart("return", "timecode")
            .addFormDataPart("file", "sample.wav", wavBytes.toRequestBody(WAV_MEDIA))
            .build()

        val req = Request.Builder()
            .url("https://api.audd.io/")
            .post(multipart)
            .build()

        val raw = client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("AudD HTTP ${resp.code}")
            resp.body.readTextBounded()
        }
        return parseResponse(raw)
    }

    internal fun parseResponse(raw: String): RecognitionResult? {
        val root = JSONObject(raw)
        if (root.optString("status", "") != "success") return null
        val res = root.optJSONObject("result") ?: return null
        val title = res.optString("title", "").trim()
        if (title.isEmpty()) return null
        val artist = res.optString("artist", "").trim()
        val album = res.optString("album", "").trim()
        val offsetMs = parseTimecodeToMs(res.optString("timecode", ""))
        return RecognitionResult(
            title = title,
            artist = artist,
            album = album,
            matchOffsetMs = offsetMs,
            confidence = 0.90,
            providerName = name,
        )
    }

    internal fun parseTimecodeToMs(timecode: String): Long? {
        val parts = timecode.trim().split(":")
        if (parts.size != 2) return null
        val min = parts[0].toLongOrNull() ?: return null
        val sec = parts[1].toLongOrNull() ?: return null
        return (min * 60L + sec) * 1000L
    }

    private companion object {
        val WAV_MEDIA = "audio/wav".toMediaType()
    }
}

/**
 * Coordinates pluggable audio recognition providers with strategy selection,
 * circuit-breaker backoff, and track-identity caching.
 */
class RecognitionOrchestrator(
    private val shazam: AudioRecognitionProvider = ShazamRecognitionProvider(),
    private val neteaseAfp: AudioRecognitionProvider = NeteaseAfpRecognitionProvider(),
    private val audd: AudioRecognitionProvider? = null,
    private val breaker: ProviderCircuitBreaker = ProviderCircuitBreaker(),
    private val cache: LyricCacheStore? = null,
) {
    companion object {
        @JvmStatic
        fun createDefault(
            auddApiKeySupplier: () -> String,
            cache: LyricCacheStore? = null,
        ): RecognitionOrchestrator = RecognitionOrchestrator(
            shazam = ShazamRecognitionProvider(HttpClients.standard),
            neteaseAfp = NeteaseAfpRecognitionProvider(HttpClients.standard),
            audd = AudDRecognitionProvider(auddApiKeySupplier, HttpClients.standard),
            breaker = ProviderCircuitBreaker(),
            cache = cache,
        )
    }
    fun recognize(
        mode: RecognitionEngineMode,
        request: RecognitionRequest,
        allowCache: Boolean = true,
        acceptResult: (RecognitionResult) -> Boolean = { true },
        isCancelled: () -> Boolean = { false },
    ): RecognitionResult? {
        if (mode == RecognitionEngineMode.OFF) return null

        val safeCacheKey = request.cacheKey?.replace(Regex("[^A-Za-z0-9._-]"), "_")?.take(96)
        if (allowCache && safeCacheKey != null && cache != null) {
            cache.getText(LyricCacheStore.NS_RECOGNITION, safeCacheKey)?.let { cached ->
                // Never reuse a position-dependent matchOffsetMs from an earlier playback run.
                RecognitionResult.fromJsonString(cached)?.let { return it.copy(matchOffsetMs = null) }
            }
        }

        val ordered = buildList {
            when (mode) {
                RecognitionEngineMode.SHAZAM -> add(shazam)
                RecognitionEngineMode.NETEASE_AFP -> add(neteaseAfp)
                RecognitionEngineMode.DUAL -> {
                    add(neteaseAfp)
                    add(shazam)
                }

                RecognitionEngineMode.OFF -> Unit
            }
            if (audd != null && audd.isConfigured()) {
                add(audd)
            }
        }

        for (provider in ordered) {
            if (isCancelled()) return null
            if (!provider.isConfigured()) continue
            if (!breaker.allowRequest(provider.name)) {
                NetworkDiag.d("Recognition", "Skipping ${provider.name}: circuit breaker open")
                continue
            }
            try {
                val result = provider.recognize(request)
                breaker.recordSuccess(provider.name)
                if (result != null) {
                    if (!acceptResult(result)) {
                        NetworkDiag.d(
                            "Recognition",
                            "${provider.name} result rejected by validator: \"${result.title}\" / \"${result.artist}\"" +
                                " offset=${result.matchOffsetMs}ms; trying next provider",
                        )
                        continue
                    }
                    NetworkDiag.d(
                        "Recognition",
                        "${provider.name} matched: \"${result.title}\" / \"${result.artist}\"" +
                            " offset=${result.matchOffsetMs}ms rms=${"%.4f".format(request.bundle.rmsEnergy)}" +
                            " shazamPeaks=${request.bundle.shazam?.peakCount ?: 0}" +
                            " afpPeaks=${request.bundle.neteaseAfp?.landmarkCount ?: 0}",
                    )
                    if (safeCacheKey != null && cache != null) {
                        cache.putAsync(LyricCacheStore.NS_RECOGNITION, safeCacheKey, result.toJsonString())
                    }
                    return result
                } else {
                    NetworkDiag.d(
                        "Recognition",
                        "${provider.name} miss: dur=${request.bundle.durationMs}ms" +
                            " rms=${"%.4f".format(request.bundle.rmsEnergy)}" +
                            " shazamPeaks=${request.bundle.shazam?.peakCount ?: 0}" +
                            " afpPeaks=${request.bundle.neteaseAfp?.landmarkCount ?: 0}",
                    )
                }
            } catch (t: Throwable) {
                breaker.recordFailure(provider.name)
                NetworkDiag.w("Recognition", "${provider.name} failed: ${t.message}")
            }
        }
        return null
    }
}
