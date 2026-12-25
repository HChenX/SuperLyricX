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
    const val KEY_CACHE_CLEAR_EPOCH = "cache_clear_epoch"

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
)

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

data class EngineStatusSnapshot(
    val activePackage: String = "",
    val resolutionState: EngineResolutionState = EngineResolutionState.IDLE,
    val pollutionDetected: Boolean = false,
    val lyricSource: EngineLyricSource = EngineLyricSource.NONE,
    val offsetMs: Long = 0L,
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
        put("offsetMs", offsetMs)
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
                    offsetMs = obj.optLong("offsetMs", 0L),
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
