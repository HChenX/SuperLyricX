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

import android.annotation.SuppressLint
import android.content.Context
import android.os.IBinder
import android.os.Parcel
import androidx.core.content.edit
import com.hchen.hooktool.util.prefs.PrefsTool
import com.hchen.superlyricx.network.cache.LyricCacheStore
import com.hchen.superlyricx.network.recognition.RecognitionEngineMode
import com.hchen.superlyricx.service.config.EngineSettings
import com.hchen.superlyricx.service.config.EngineStatusSnapshot
import com.hchen.superlyricx.service.config.SlxPrefs
import com.hchen.superlyricx.ui.Application

/**
 * Module-side IPC client for `super_lyric.x.status` (live engine state + cache clear + config reload).
 */
object EngineStatusClient {

    @SuppressLint("PrivateApi")
    private fun getStatusBinder(): IBinder? = try {
        val sm = Class.forName("android.os.ServiceManager")
        val getService = sm.getMethod("getService", String::class.java)
        getService.invoke(null, SlxPrefs.STATUS_SERVICE_NAME) as? IBinder
    } catch (_: Throwable) {
        null
    }

    fun fetchStatus(): EngineStatusSnapshot? {
        val binder = getStatusBinder() ?: return null
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            if (!binder.transact(SlxPrefs.TX_GET_STATUS_JSON, data, reply, 0)) return null
            reply.readException()
            EngineStatusSnapshot.fromJson(reply.readString())
        } catch (_: Throwable) {
            null
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    fun clearRemoteAndLocalCaches(context: Context): Boolean {
        var remoteOk = true
        val binder = getStatusBinder()
        if (binder != null) {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                if (binder.transact(SlxPrefs.TX_CLEAR_CACHE, data, reply, 0)) {
                    reply.readException()
                    remoteOk = reply.readInt() == 1
                }
            } catch (_: Throwable) {
                remoteOk = false
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
        val localOk = LyricCacheStore(context.cacheDir).clearAll()
        return remoteOk && localOk
    }

    fun notifyConfigReload(configJson: String? = null) {
        val binder = getStatusBinder() ?: return
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            if (configJson != null) {
                data.writeString(configJson)
            }
            if (binder.transact(SlxPrefs.TX_RELOAD_CONFIG, data, reply, 0)) {
                reply.readException()
            }
        } catch (_: Throwable) {
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    fun notifyPluginsReload(registryJson: String? = null) {
        val binder = getStatusBinder() ?: return
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            if (registryJson != null) {
                data.writeString(registryJson)
            }
            if (binder.transact(SlxPrefs.TX_RELOAD_PLUGINS, data, reply, 0)) {
                reply.readException()
            }
        } catch (_: Throwable) {
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    fun fetchPluginRuntimeStatesJson(): String {
        val binder = getStatusBinder() ?: return "[]"
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            if (!binder.transact(SlxPrefs.TX_GET_PLUGIN_RUNTIME_STATES, data, reply, 0)) return "[]"
            reply.readException()
            reply.readString().orEmpty().ifBlank { "[]" }
        } catch (_: Throwable) {
            "[]"
        } finally {
            data.recycle()
            reply.recycle()
        }
    }
}

object SettingsRepository {
    fun loadSettings(context: Context): EngineSettings {
        val prefs = Application.getRemotePreferences() ?: PrefsTool.prefs(context, SlxPrefs.PREFS_NAME)
        val mode = runCatching {
            RecognitionEngineMode.valueOf(
                prefs.getString(SlxPrefs.KEY_RECOGNITION_MODE, RecognitionEngineMode.DUAL.name)
                    ?: RecognitionEngineMode.DUAL.name
            )
        }.getOrDefault(RecognitionEngineMode.DUAL)
        return EngineSettings(
            privilegedCaptureEnabled = prefs.getBoolean(SlxPrefs.KEY_PRIVILEGED_CAPTURE, true),
            hookCaptureBypassEnabled = prefs.getBoolean(SlxPrefs.KEY_HOOK_CAPTURE_BYPASS, true),
            recognitionMode = mode,
            auddApiKey = prefs.getString(SlxPrefs.KEY_AUDD_API_KEY, "").orEmpty(),
            offsetCalibrationEnabled = prefs.getBoolean(SlxPrefs.KEY_OFFSET_CALIBRATION, true),
            blacklistedPackages = SlxPrefs.decodePackageSet(prefs.getString(SlxPrefs.KEY_BLACKLISTED_PACKAGES, "")),
        )
    }

    fun loadLogLevel(context: Context): Int {
        val prefs = Application.getRemotePreferences() ?: PrefsTool.prefs(context, SlxPrefs.PREFS_NAME)
        return prefs.getInt(SlxPrefs.KEY_LOG_LEVEL, 0)
    }

    fun saveSettings(context: Context, settings: EngineSettings) {
        fun writeTo(prefs: android.content.SharedPreferences?) {
            prefs?.edit(commit = true) {
                putBoolean(SlxPrefs.KEY_PRIVILEGED_CAPTURE, settings.privilegedCaptureEnabled)
                putBoolean(SlxPrefs.KEY_HOOK_CAPTURE_BYPASS, settings.hookCaptureBypassEnabled)
                putString(SlxPrefs.KEY_RECOGNITION_MODE, settings.recognitionMode.name)
                putString(SlxPrefs.KEY_AUDD_API_KEY, settings.auddApiKey)
                putBoolean(SlxPrefs.KEY_OFFSET_CALIBRATION, settings.offsetCalibrationEnabled)
                putString(SlxPrefs.KEY_BLACKLISTED_PACKAGES, SlxPrefs.encodePackageSet(settings.blacklistedPackages))
            }
        }
        writeTo(PrefsTool.prefs(context, SlxPrefs.PREFS_NAME))
        writeTo(Application.getRemotePreferences())
        EngineStatusClient.notifyConfigReload(settings.toJson(loadLogLevel(context)))
    }

    fun saveLogLevel(context: Context, levelIndex: Int) {
        PrefsTool.prefs(context, SlxPrefs.PREFS_NAME).edit(commit = true) { putInt(SlxPrefs.KEY_LOG_LEVEL, levelIndex) }
        Application.getRemotePreferences()?.edit(commit = true) { putInt(SlxPrefs.KEY_LOG_LEVEL, levelIndex) }
        EngineStatusClient.notifyConfigReload(loadSettings(context).toJson(levelIndex))
    }
}
