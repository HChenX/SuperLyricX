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

package com.hchen.superlyricx.ui.viewmodel

import android.content.Context
import android.content.SharedPreferences
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.hchen.superlyricx.data.EngineStatusClient
import com.hchen.superlyricx.data.InstalledAppRepository
import com.hchen.superlyricx.data.SettingsRepository
import com.hchen.superlyricx.network.recognition.RecognitionEngineMode
import com.hchen.superlyricx.service.config.EngineSettings
import com.hchen.superlyricx.service.config.EngineStatusSnapshot
import com.hchen.superlyricx.ui.Application
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.function.Consumer

class MainViewModel(
    private val appContext: Context,
) : ViewModel() {

    private val _settings = MutableStateFlow(SettingsRepository.loadSettings(appContext))
    val settings: StateFlow<EngineSettings> = _settings.asStateFlow()

    private val _logLevel = MutableStateFlow(SettingsRepository.loadLogLevel(appContext))
    val logLevel: StateFlow<Int> = _logLevel.asStateFlow()

    private val _engineStatus = MutableStateFlow(EngineStatusSnapshot())
    val engineStatus: StateFlow<EngineStatusSnapshot> = _engineStatus.asStateFlow()

    private val prefsListener = Consumer<SharedPreferences> {
        _settings.value = SettingsRepository.loadSettings(appContext)
        _logLevel.value = SettingsRepository.loadLogLevel(appContext)
    }

    init {
        Application.addPrefsReadyListener(prefsListener)
        refreshStatus()
        // Lazily pre-warm the launchable app cache off the critical startup path so opening
        // the Blacklist secondary screen renders instantaneously on frame 0.
        viewModelScope.launch(Dispatchers.IO) {
            delay(600L)
            InstalledAppRepository.warmUp(appContext)
        }
    }

    override fun onCleared() {
        Application.removePrefsReadyListener(prefsListener)
    }

    fun refreshStatus() {
        viewModelScope.launch {
            val status = withContext(Dispatchers.IO) { EngineStatusClient.fetchStatus() }
            if (status != null) {
                _engineStatus.value = status
            }
        }
    }

    fun setPrivilegedCapture(enabled: Boolean) {
        updateSettings(_settings.value.copy(privilegedCaptureEnabled = enabled))
    }

    fun setHookCaptureBypass(enabled: Boolean) {
        updateSettings(_settings.value.copy(hookCaptureBypassEnabled = enabled))
    }

    fun setRecognitionMode(mode: RecognitionEngineMode) {
        updateSettings(_settings.value.copy(recognitionMode = mode))
    }

    fun setAuddApiKey(key: String) {
        updateSettings(_settings.value.copy(auddApiKey = key.trim()))
    }

    fun setOffsetCalibration(enabled: Boolean) {
        updateSettings(_settings.value.copy(offsetCalibrationEnabled = enabled))
    }

    fun setPackageBlacklisted(packageName: String, blacklisted: Boolean) {
        val current = _settings.value.blacklistedPackages
        val updated = if (blacklisted) current + packageName else current - packageName
        if (updated == current) return
        updateSettings(_settings.value.copy(blacklistedPackages = updated))
    }

    fun clearBlacklist() {
        if (_settings.value.blacklistedPackages.isEmpty()) return
        updateSettings(_settings.value.copy(blacklistedPackages = emptySet()))
    }

    fun setLogLevel(levelIndex: Int) {
        _logLevel.value = levelIndex
        viewModelScope.launch(Dispatchers.IO) {
            SettingsRepository.saveLogLevel(appContext, levelIndex)
        }
    }

    fun clearCaches(onResult: (Boolean) -> Unit) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                EngineStatusClient.clearRemoteAndLocalCaches(appContext)
            }
            onResult(ok)
        }
    }

    private fun updateSettings(updated: EngineSettings) {
        _settings.value = updated
        viewModelScope.launch(Dispatchers.IO) {
            SettingsRepository.saveSettings(appContext, updated)
        }
    }
}

class MainViewModelFactory(
    private val appContext: Context,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = MainViewModel(appContext) as T
}
