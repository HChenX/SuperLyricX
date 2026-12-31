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

package com.hchen.superlyricx.service.config

import com.hchen.hooktool.config.HookConfig
import com.hchen.hooktool.host.Host
import com.hchen.superlyricx.network.recognition.RecognitionEngineMode
import org.json.JSONObject

object SlxLog {
    const val DIAG_TAG = "SLXDiag"

    @JvmStatic
    fun d(tag: String, msg: String) = Host.get().log(HookConfig.LOG_D, tag, msg, null)

    @JvmStatic
    fun i(tag: String, msg: String) = Host.get().log(HookConfig.LOG_I, tag, msg, null)

    @JvmStatic
    fun w(tag: String, msg: String) = Host.get().log(HookConfig.LOG_W, tag, msg, null)

    @JvmStatic
    fun w(tag: String, msg: String, t: Throwable?) = Host.get().log(HookConfig.LOG_W, tag, msg, t)

    @JvmStatic
    fun e(tag: String, msg: String, t: Throwable? = null) = Host.get().log(HookConfig.LOG_E, tag, msg, t)
}

object SlxPrefs {
    const val PREFS_NAME = "superlyricx_prefs"

    const val KEY_LOG_LEVEL = "log_level"
    const val KEY_PRIVILEGED_CAPTURE = "audio_capture_privileged"
    const val KEY_HOOK_CAPTURE_BYPASS = "audio_capture_hook_bypass"
    const val KEY_RECOGNITION_MODE = "recognition_engine_mode"
    const val KEY_AUDD_API_KEY = "audd_api_key"
    const val KEY_OFFSET_CALIBRATION = "offset_calibration_enabled"
    const val KEY_BLACKLISTED_PACKAGES = "blacklisted_packages"
    const val KEY_CACHE_CLEAR_EPOCH = "cache_clear_epoch"

    val PROTECTED_CORE_PACKAGES: Set<String> = setOf(
        "android",
        "system",
        "com.android.systemui",
        "com.hchen.superlyricx",
    )

    @JvmStatic
    fun mapLogLevel(index: Int): Int = when (index) {
        1 -> HookConfig.LOG_W
        2 -> HookConfig.LOG_E
        3 -> HookConfig.LOG_D
        else -> HookConfig.LOG_I
    }

    @JvmStatic
    fun encodePackageSet(packages: Set<String>): String =
        packages.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && it !in PROTECTED_CORE_PACKAGES }
            .distinct()
            .sorted()
            .joinToString("\n")

    @JvmStatic
    fun decodePackageSet(raw: String?): Set<String> {
        if (raw.isNullOrBlank()) return emptySet()
        return raw.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && it !in PROTECTED_CORE_PACKAGES }
            .toCollection(LinkedHashSet())
    }

    const val STATUS_SERVICE_NAME = "super_lyric.x.status"
    const val TX_GET_STATUS_JSON = 1
    const val TX_CLEAR_CACHE = 2
    const val TX_RELOAD_CONFIG = 3
    const val TX_RELOAD_PLUGINS = 4
    const val TX_GET_PLUGIN_RUNTIME_STATES = 5
}

data class EngineSettings(
    val privilegedCaptureEnabled: Boolean = true,
    val hookCaptureBypassEnabled: Boolean = true,
    val recognitionMode: RecognitionEngineMode = RecognitionEngineMode.DUAL,
    val auddApiKey: String = "",
    val offsetCalibrationEnabled: Boolean = true,
    val blacklistedPackages: Set<String> = emptySet(),
) {
    fun toJson(logLevelIndex: Int? = null): String = JSONObject().apply {
        put(SlxPrefs.KEY_PRIVILEGED_CAPTURE, privilegedCaptureEnabled)
        put(SlxPrefs.KEY_HOOK_CAPTURE_BYPASS, hookCaptureBypassEnabled)
        put(SlxPrefs.KEY_RECOGNITION_MODE, recognitionMode.name)
        put(SlxPrefs.KEY_AUDD_API_KEY, auddApiKey)
        put(SlxPrefs.KEY_OFFSET_CALIBRATION, offsetCalibrationEnabled)
        put(SlxPrefs.KEY_BLACKLISTED_PACKAGES, SlxPrefs.encodePackageSet(blacklistedPackages))
        if (logLevelIndex != null) {
            put(SlxPrefs.KEY_LOG_LEVEL, logLevelIndex)
        }
    }.toString()

    companion object {
        fun fromJson(raw: String?): Pair<EngineSettings, Int?>? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val obj = JSONObject(raw)
                val mode = runCatching {
                    RecognitionEngineMode.valueOf(
                        obj.optString(SlxPrefs.KEY_RECOGNITION_MODE, RecognitionEngineMode.DUAL.name)
                    )
                }.getOrDefault(RecognitionEngineMode.DUAL)
                val settings = EngineSettings(
                    privilegedCaptureEnabled = obj.optBoolean(SlxPrefs.KEY_PRIVILEGED_CAPTURE, true),
                    hookCaptureBypassEnabled = obj.optBoolean(SlxPrefs.KEY_HOOK_CAPTURE_BYPASS, true),
                    recognitionMode = mode,
                    auddApiKey = obj.optString(SlxPrefs.KEY_AUDD_API_KEY, ""),
                    offsetCalibrationEnabled = obj.optBoolean(SlxPrefs.KEY_OFFSET_CALIBRATION, true),
                    blacklistedPackages = SlxPrefs.decodePackageSet(
                        obj.optString(SlxPrefs.KEY_BLACKLISTED_PACKAGES, "")
                    ),
                )
                val logLevel = if (obj.has(SlxPrefs.KEY_LOG_LEVEL)) obj.optInt(SlxPrefs.KEY_LOG_LEVEL, 0) else null
                settings to logLevel
            }.getOrNull()
        }
    }
}

enum class EngineResolutionState {
    IDLE,
    NATIVE_API,
    PLUGIN_HOLDING,
    PLUGIN_RESOLVING,
    RESOLVING_METADATA,
    AUDIO_CAPTURING,
    MATCHED,
    NO_LYRICS,
    TRANSIENT_FAILURE,
}

enum class EngineLyricSource {
    NONE,
    NATIVE_API,
    PLUGIN,
    METADATA_ONLINE,
    SHAZAM,
    NETEASE_AFP,
    AUDD,
}

enum class OffsetCalibrationState {
    IDLE,
    DISABLED,
    WAITING_CHECKPOINT,
    PAUSED,
    CALIBRATING,
    NEED_CONFIRMATION,
    LOCKED,
    KEEP_ZERO,
    UNAVAILABLE,
}

enum class OffsetCalibrationMethod {
    NONE,
    CACHE,
    BLUETOOTH,
    RECOGNITION,
    FINGERPRINT,
    ENVELOPE,
    PLUGIN,
}

data class EngineStatusSnapshot(
    val activePackage: String = "",
    val resolutionState: EngineResolutionState = EngineResolutionState.IDLE,
    val pollutionDetected: Boolean = false,
    val lyricSource: EngineLyricSource = EngineLyricSource.NONE,
    val lyricProvider: String = "",
    val offsetMs: Long = 0L,
    val offsetCalibrationState: OffsetCalibrationState = OffsetCalibrationState.IDLE,
    val offsetCalibrationMethod: OffsetCalibrationMethod = OffsetCalibrationMethod.NONE,
    val offsetCheckpointIndex: Int = 0,
    val offsetCheckpointTotal: Int = 0,
    val offsetProvisionalMs: Long? = null,
    val title: String = "",
    val artist: String = "",
    val updatedAtMs: Long = 0L,
    val pluginId: String = "",
    val pluginName: String = "",
) {
    fun toJson(): String = JSONObject().apply {
        put("activePackage", activePackage)
        put("resolutionState", resolutionState.name)
        put("pollutionDetected", pollutionDetected)
        put("lyricSource", lyricSource.name)
        if (lyricProvider.isNotEmpty()) put("lyricProvider", lyricProvider)
        put("offsetMs", offsetMs)
        put("offsetCalibrationState", offsetCalibrationState.name)
        put("offsetCalibrationMethod", offsetCalibrationMethod.name)
        if (offsetCheckpointIndex > 0) put("offsetCheckpointIndex", offsetCheckpointIndex)
        if (offsetCheckpointTotal > 0) put("offsetCheckpointTotal", offsetCheckpointTotal)
        if (offsetProvisionalMs != null) put("offsetProvisionalMs", offsetProvisionalMs)
        put("title", title)
        put("artist", artist)
        put("updatedAtMs", updatedAtMs)
        if (pluginId.isNotEmpty()) put("pluginId", pluginId)
        if (pluginName.isNotEmpty()) put("pluginName", pluginName)
    }.toString()

    companion object {
        fun fromJson(raw: String?): EngineStatusSnapshot? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val obj = JSONObject(raw)
                EngineStatusSnapshot(
                    activePackage = obj.optString("activePackage", ""),
                    resolutionState = runCatching {
                        EngineResolutionState.valueOf(obj.optString("resolutionState", "IDLE"))
                    }.getOrDefault(EngineResolutionState.IDLE),
                    pollutionDetected = obj.optBoolean("pollutionDetected", false),
                    lyricSource = runCatching {
                        EngineLyricSource.valueOf(obj.optString("lyricSource", "NONE"))
                    }.getOrDefault(EngineLyricSource.NONE),
                    lyricProvider = obj.optString("lyricProvider", ""),
                    offsetMs = obj.optLong("offsetMs", 0L),
                    offsetCalibrationState = runCatching {
                        OffsetCalibrationState.valueOf(obj.optString("offsetCalibrationState", "IDLE"))
                    }.getOrDefault(OffsetCalibrationState.IDLE),
                    offsetCalibrationMethod = runCatching {
                        OffsetCalibrationMethod.valueOf(obj.optString("offsetCalibrationMethod", "NONE"))
                    }.getOrDefault(OffsetCalibrationMethod.NONE),
                    offsetCheckpointIndex = obj.optInt("offsetCheckpointIndex", 0),
                    offsetCheckpointTotal = obj.optInt("offsetCheckpointTotal", 0),
                    offsetProvisionalMs = if (obj.has("offsetProvisionalMs")) obj.optLong("offsetProvisionalMs") else null,
                    title = obj.optString("title", ""),
                    artist = obj.optString("artist", ""),
                    updatedAtMs = obj.optLong("updatedAtMs", 0L),
                    pluginId = obj.optString("pluginId", ""),
                    pluginName = obj.optString("pluginName", ""),
                )
            }.getOrNull()
        }
    }
}
