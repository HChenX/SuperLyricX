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

import org.json.JSONArray
import org.json.JSONObject

/**
 * Word-level timed syllable inside a [PluginLyricLine].
 */
data class PluginLyricWord(
    val text: String,
    val startMs: Long,
    val endMs: Long,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("t", text)
        put("s", startMs)
        put("e", endMs)
    }

    companion object {
        @JvmStatic
        fun fromJson(obj: JSONObject): PluginLyricWord = PluginLyricWord(
            text = obj.optString("t", ""),
            startMs = obj.optLong("s", 0L),
            endMs = obj.optLong("e", 0L),
        )
    }
}

/**
 * Single lyric line with optional translation, phonetic/romanization, and word-by-word syllables.
 */
data class PluginLyricLine @JvmOverloads constructor(
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val translation: String? = null,
    val phonetic: String? = null,
    val words: List<PluginLyricWord> = emptyList(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("s", startMs)
        put("e", endMs)
        put("t", text)
        if (!translation.isNullOrEmpty()) put("tr", translation)
        if (!phonetic.isNullOrEmpty()) put("ph", phonetic)
        if (words.isNotEmpty()) {
            val arr = JSONArray()
            for (w in words) arr.put(w.toJson())
            put("w", arr)
        }
    }

    companion object {
        @JvmStatic
        fun fromJson(obj: JSONObject): PluginLyricLine {
            val wordsArr = obj.optJSONArray("w")
            val words = if (wordsArr != null && wordsArr.length() > 0) {
                buildList(wordsArr.length()) {
                    for (i in 0 until wordsArr.length()) {
                        val item = wordsArr.optJSONObject(i) ?: continue
                        add(PluginLyricWord.fromJson(item))
                    }
                }
            } else {
                emptyList()
            }
            return PluginLyricLine(
                startMs = obj.optLong("s", 0L),
                endMs = obj.optLong("e", 0L),
                text = obj.optString("t", ""),
                translation = obj.optString("tr", "").takeIf { it.isNotEmpty() },
                phonetic = obj.optString("ph", "").takeIf { it.isNotEmpty() },
                words = words,
            )
        }
    }
}

/**
 * Structured lyric document submitted by a plugin to SuperLyricX.
 *
 * Plugins never publish directly to SuperLyricApi receivers; SuperLyricX arbitrates
 * priority/epochs and acts as the sole publisher.
 */
data class PluginLyricDoc @JvmOverloads constructor(
    val lines: List<PluginLyricLine>,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val durationMs: Long = 0L,
    val lyricId: String? = null,
) {
    val isEmpty: Boolean get() = lines.isEmpty()

    fun toJson(): JSONObject = JSONObject().apply {
        put("title", title)
        put("artist", artist)
        put("album", album)
        put("durationMs", durationMs)
        if (!lyricId.isNullOrBlank()) put("lyricId", lyricId)
        val arr = JSONArray()
        for (line in lines) arr.put(line.toJson())
        put("lines", arr)
    }

    fun toJsonString(): String = toJson().toString()

    companion object {
        @JvmStatic
        fun fromJson(obj: JSONObject): PluginLyricDoc {
            val linesArr = obj.optJSONArray("lines")
            val lines = if (linesArr != null && linesArr.length() > 0) {
                buildList(linesArr.length()) {
                    for (i in 0 until linesArr.length()) {
                        val item = linesArr.optJSONObject(i) ?: continue
                        add(PluginLyricLine.fromJson(item))
                    }
                }
            } else {
                emptyList()
            }
            return PluginLyricDoc(
                lines = lines,
                title = obj.optString("title", ""),
                artist = obj.optString("artist", ""),
                album = obj.optString("album", ""),
                durationMs = obj.optLong("durationMs", 0L),
                lyricId = obj.optString("lyricId", "").takeIf { it.isNotBlank() },
            )
        }

        @JvmStatic
        fun fromJsonString(raw: String?): PluginLyricDoc? {
            if (raw.isNullOrBlank()) return null
            return runCatching { fromJson(JSONObject(raw)) }.getOrNull()
        }
    }
}

/**
 * Format hint when requesting SuperLyricX's built-in lyric parser.
 */
enum class LyricFormatHint {
    AUTO,
    LRC,
    YRC,
    QRC,
    KRC,
    TTML,
    VTT,
    PLAIN,
}

/**
 * Immutable snapshot of the currently active media track and playback state.
 */
data class TrackSnapshot @JvmOverloads constructor(
    val packageName: String,
    val mediaId: String? = null,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val durationMs: Long = 0L,
    val positionMs: Long = -1L,
    val isPlaying: Boolean = false,
    val artHash: Long = 0L,
    val notifTitle: String? = null,
    val notifText: String? = null,
    val pollutionDetected: Boolean = false,
    val timestampMs: Long = 0L,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("packageName", packageName)
        if (!mediaId.isNullOrEmpty()) put("mediaId", mediaId)
        put("title", title)
        put("artist", artist)
        put("album", album)
        put("durationMs", durationMs)
        put("positionMs", positionMs)
        put("isPlaying", isPlaying)
        put("artHash", artHash)
        if (!notifTitle.isNullOrEmpty()) put("notifTitle", notifTitle)
        if (!notifText.isNullOrEmpty()) put("notifText", notifText)
        put("pollutionDetected", pollutionDetected)
        put("timestampMs", timestampMs)
    }

    fun toJsonString(): String = toJson().toString()

    companion object {
        @JvmStatic
        fun fromJson(obj: JSONObject): TrackSnapshot = TrackSnapshot(
            packageName = obj.optString("packageName", ""),
            mediaId = obj.optString("mediaId", "").takeIf { it.isNotEmpty() },
            title = obj.optString("title", ""),
            artist = obj.optString("artist", ""),
            album = obj.optString("album", ""),
            durationMs = obj.optLong("durationMs", 0L),
            positionMs = obj.optLong("positionMs", -1L),
            isPlaying = obj.optBoolean("isPlaying", false),
            artHash = obj.optLong("artHash", 0L),
            notifTitle = obj.optString("notifTitle", "").takeIf { it.isNotEmpty() },
            notifText = obj.optString("notifText", "").takeIf { it.isNotEmpty() },
            pollutionDetected = obj.optBoolean("pollutionDetected", false),
            timestampMs = obj.optLong("timestampMs", 0L),
        )

        @JvmStatic
        fun fromJsonString(raw: String?): TrackSnapshot? {
            if (raw.isNullOrBlank()) return null
            return runCatching { fromJson(JSONObject(raw)) }.getOrNull()
        }
    }
}

/**
 * Optional metadata override provided by a plugin when delegating back to downstream plugins
 * or SuperLyricX's core pipeline (e.g. cleaning noisy title/artist extracted from an app).
 */
data class TrackOverride @JvmOverloads constructor(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val durationMs: Long? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        if (title != null) put("title", title)
        if (artist != null) put("artist", artist)
        if (album != null) put("album", album)
        if (durationMs != null) put("durationMs", durationMs)
    }

    fun toJsonString(): String = toJson().toString()

    companion object {
        @JvmStatic
        fun fromJson(obj: JSONObject): TrackOverride = TrackOverride(
            title = if (obj.has("title")) obj.optString("title") else null,
            artist = if (obj.has("artist")) obj.optString("artist") else null,
            album = if (obj.has("album")) obj.optString("album") else null,
            durationMs = if (obj.has("durationMs")) obj.optLong("durationMs") else null,
        )

        @JvmStatic
        fun fromJsonString(raw: String?): TrackOverride? {
            if (raw.isNullOrBlank()) return null
            return runCatching { fromJson(JSONObject(raw)) }.getOrNull()
        }
    }
}

/**
 * Options attached when a plugin submits a lyric document to SuperLyricX.
 */
data class SubmitOptions @JvmOverloads constructor(
    val offsetMs: Long = 0L,
    val enableCoreOffsetCalibration: Boolean = false,
    val sourceLabel: String? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("offsetMs", offsetMs)
        put("enableCoreOffsetCalibration", enableCoreOffsetCalibration)
        if (!sourceLabel.isNullOrBlank()) put("sourceLabel", sourceLabel)
    }

    fun toJsonString(): String = toJson().toString()

    companion object {
        @JvmStatic
        fun fromJson(obj: JSONObject): SubmitOptions = SubmitOptions(
            offsetMs = obj.optLong("offsetMs", 0L),
            enableCoreOffsetCalibration = obj.optBoolean("enableCoreOffsetCalibration", false),
            sourceLabel = obj.optString("sourceLabel", "").takeIf { it.isNotBlank() },
        )

        @JvmStatic
        fun fromJsonString(raw: String?): SubmitOptions {
            if (raw.isNullOrBlank()) return SubmitOptions()
            return runCatching { fromJson(JSONObject(raw)) }.getOrDefault(SubmitOptions())
        }
    }
}

/**
 * Query passed to [CoreEngineFacade.fetchOnlineLyrics] when a plugin dynamically invokes
 * SuperLyricX's built-in multi-source online lyric fetcher.
 */
data class CoreFetchQuery @JvmOverloads constructor(
    val title: String,
    val artist: String = "",
    val album: String = "",
    val durationMs: Long = 0L,
    val preferredCatalog: String? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("title", title)
        put("artist", artist)
        put("album", album)
        put("durationMs", durationMs)
        if (!preferredCatalog.isNullOrBlank()) put("preferredCatalog", preferredCatalog)
    }

    fun toJsonString(): String = toJson().toString()

    companion object {
        @JvmStatic
        fun fromJson(obj: JSONObject): CoreFetchQuery = CoreFetchQuery(
            title = obj.optString("title", ""),
            artist = obj.optString("artist", ""),
            album = obj.optString("album", ""),
            durationMs = obj.optLong("durationMs", 0L),
            preferredCatalog = obj.optString("preferredCatalog", "").takeIf { it.isNotBlank() },
        )

        @JvmStatic
        fun fromJsonString(raw: String?): CoreFetchQuery? {
            if (raw.isNullOrBlank()) return null
            return runCatching { fromJson(JSONObject(raw)) }.getOrNull()
        }
    }
}

/**
 * Result returned by [CoreEngineFacade.fetchOnlineLyrics].
 */
sealed class CoreFetchResult {
    data class Success(
        val doc: PluginLyricDoc,
        val providerName: String = "CoreOnline",
    ) : CoreFetchResult()

    data object NoLyrics : CoreFetchResult()

    data class Failure(
        val reason: String = "",
    ) : CoreFetchResult()

    fun toJsonString(): String = JSONObject().apply {
        when (this@CoreFetchResult) {
            is Success -> {
                put("kind", "SUCCESS")
                put("providerName", providerName)
                put("doc", doc.toJson())
            }
            NoLyrics -> put("kind", "NO_LYRICS")
            is Failure -> {
                put("kind", "FAILURE")
                put("reason", reason)
            }
        }
    }.toString()

    companion object {
        @JvmStatic
        fun fromJsonString(raw: String?): CoreFetchResult {
            if (raw.isNullOrBlank()) return Failure("empty response")
            return runCatching {
                val obj = JSONObject(raw)
                when (obj.optString("kind")) {
                    "SUCCESS" -> {
                        val docObj = obj.optJSONObject("doc") ?: return@runCatching Failure("missing doc")
                        Success(
                            doc = PluginLyricDoc.fromJson(docObj),
                            providerName = obj.optString("providerName", "CoreOnline"),
                        )
                    }
                    "NO_LYRICS" -> NoLyrics
                    else -> Failure(obj.optString("reason", ""))
                }
            }.getOrElse { Failure(it.message ?: "decode error") }
        }
    }
}

/**
 * Action taken if a plugin holds track resolution and the hold timeout elapses.
 */
enum class TimeoutPolicy {
    FALLBACK_TO_CORE,
    STAY_SILENT,
}

/**
 * Decision returned by [LyricResolverPlugin.resolve].
 *
 * The host never overrides the plugin's choice; the plugin freely selects exclusive handling,
 * explicit pure-music declaration, async hold, or delegation to downstream plugins / core engine.
 */
sealed class ResolveResult {
    data class Handled @JvmOverloads constructor(
        val doc: PluginLyricDoc,
        val options: SubmitOptions = SubmitOptions(),
    ) : ResolveResult()

    data class ExplicitNoLyrics @JvmOverloads constructor(
        val placeholderText: String? = null,
    ) : ResolveResult()

    data class Proceed @JvmOverloads constructor(
        val overrideTrack: TrackOverride? = null,
    ) : ResolveResult()

    data class Hold @JvmOverloads constructor(
        val timeoutMs: Long = 3_500L,
        val timeoutPolicy: TimeoutPolicy = TimeoutPolicy.FALLBACK_TO_CORE,
    ) : ResolveResult()

    fun toJsonString(): String = JSONObject().apply {
        when (this@ResolveResult) {
            is Handled -> {
                put("kind", "HANDLED")
                put("doc", doc.toJson())
                put("options", options.toJson())
            }
            is ExplicitNoLyrics -> {
                put("kind", "NO_LYRICS")
                if (!placeholderText.isNullOrEmpty()) put("placeholderText", placeholderText)
            }
            is Proceed -> {
                put("kind", "PROCEED")
                if (overrideTrack != null) put("overrideTrack", overrideTrack.toJson())
            }
            is Hold -> {
                put("kind", "HOLD")
                put("timeoutMs", timeoutMs)
                put("timeoutPolicy", timeoutPolicy.name)
            }
        }
    }.toString()

    companion object {
        @JvmStatic
        fun fromJsonString(raw: String?): ResolveResult {
            if (raw.isNullOrBlank()) return Proceed()
            return runCatching {
                val obj = JSONObject(raw)
                when (obj.optString("kind")) {
                    "HANDLED" -> {
                        val docObj = obj.optJSONObject("doc") ?: return@runCatching Proceed()
                        val optObj = obj.optJSONObject("options")
                        Handled(
                            doc = PluginLyricDoc.fromJson(docObj),
                            options = if (optObj != null) SubmitOptions.fromJson(optObj) else SubmitOptions(),
                        )
                    }
                    "NO_LYRICS" -> ExplicitNoLyrics(
                        placeholderText = obj.optString("placeholderText", "").takeIf { it.isNotEmpty() },
                    )
                    "HOLD" -> Hold(
                        timeoutMs = obj.optLong("timeoutMs", 3_500L).coerceIn(300L, 30_000L),
                        timeoutPolicy = runCatching {
                            TimeoutPolicy.valueOf(obj.optString("timeoutPolicy", TimeoutPolicy.FALLBACK_TO_CORE.name))
                        }.getOrDefault(TimeoutPolicy.FALLBACK_TO_CORE),
                    )
                    else -> Proceed(
                        overrideTrack = obj.optJSONObject("overrideTrack")?.let(TrackOverride::fromJson),
                    )
                }
            }.getOrDefault(Proceed())
        }
    }
}
