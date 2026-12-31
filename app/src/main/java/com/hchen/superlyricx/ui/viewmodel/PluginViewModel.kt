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
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.hchen.superlyricx.data.EngineStatusClient
import com.hchen.superlyricx.data.PluginRepository
import com.hchen.superlyricx.data.PluginStoreRepository
import com.hchen.superlyricx.data.StorePluginItem
import com.hchen.superlyricx.plugin.fault.PluginRuntimeState
import com.hchen.superlyricx.plugin.format.InstalledPluginRecord
import com.hchen.superlyricx.plugin.format.PluginKind
import com.hchen.superlyricx.plugin.format.PluginManifest
import com.hchen.superlyricx.plugin.format.ScopeConflictDetector
import com.hchen.superlyricx.plugin.format.SlxpArchiveValidator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

sealed class PendingPluginInstall {
    data class FromStore(
        val item: StorePluginItem,
        val conflicts: List<ScopeConflictDetector.ScopeConflict>,
        val installedVersion: String? = null,
    ) : PendingPluginInstall() {
        val isUpdate: Boolean get() = installedVersion != null
    }

    data class FromLocalFile(
        val stagedFile: File,
        val manifest: PluginManifest,
        val sha256: String,
        val conflicts: List<ScopeConflictDetector.ScopeConflict>,
        val iconBytes: ByteArray? = null,
    ) : PendingPluginInstall()
}

data class PendingScopePrompt(
    val pluginId: String,
    val pluginName: String,
    val missingPackages: List<String>,
    val enableAfterApproval: Boolean,
)

data class PendingConflictEnablePrompt(
    val record: InstalledPluginRecord,
    val conflicts: List<ScopeConflictDetector.ScopeConflict>,
)

enum class PluginInstallStage {
    CONNECTING,
    DOWNLOADING,
    VERIFYING,
}

data class PluginInstallProgress(
    val progress: Float,
    val stage: PluginInstallStage,
)

data class PluginUiState(
    val installed: List<InstalledPluginRecord> = emptyList(),
    val runtimeStates: Map<String, PluginRuntimeState> = emptyMap(),
    val activeScope: Set<String> = emptySet(),
    val conflictsByPluginId: Map<String, List<ScopeConflictDetector.ScopeConflict>> = emptyMap(),
    val storeItems: List<StorePluginItem> = emptyList(),
    val pinnedStoreUpdateIds: Set<String> = emptySet(),
    val storeRegistryUrl: String = PluginStoreRepository.DEFAULT_GITHUB_INDEX_URL,
    val isRefreshingInstalled: Boolean = false,
    val isLoadingStore: Boolean = false,
    val installingPlugins: Map<String, PluginInstallProgress> = emptyMap(),
    val storeError: String? = null,
    val pendingInstall: PendingPluginInstall? = null,
    val pendingScopePrompt: PendingScopePrompt? = null,
    val pendingConflictEnable: PendingConflictEnablePrompt? = null,
    val selectedKindFilter: PluginKind? = null,
) {
    val updatableStoreById: Map<String, StorePluginItem> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        if (installed.isEmpty() || storeItems.isEmpty()) {
            emptyMap()
        } else {
            val installedById = installed.associateBy { it.manifest.id }
            val result = LinkedHashMap<String, StorePluginItem>()
            for (item in storeItems) {
                val rec = installedById[item.id] ?: continue
                if (item.versionCode > rec.manifest.versionCode) {
                    result[item.id] = item
                }
            }
            result
        }
    }

    val updatableCount: Int
        get() = updatableStoreById.size
}

class PluginViewModel(
    appContext: Context,
) : ViewModel() {

    private val pluginRepo = PluginRepository(appContext)
    private val storeRepo = PluginStoreRepository(appContext)

    private val _state = MutableStateFlow(PluginUiState())
    val state: StateFlow<PluginUiState> = _state.asStateFlow()

    init {
        refreshInstalledAndRuntime()
        refreshStore()
    }

    fun refreshInstalledAndRuntime(showRefreshIndicator: Boolean = false) {
        if (showRefreshIndicator) {
            _state.value = _state.value.copy(isRefreshingInstalled = true)
        }
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val list = pluginRepo.listInstalled()
                val runtimeJson = EngineStatusClient.fetchPluginRuntimeStatesJson()
                val stateMap = PluginRuntimeState.decodeList(runtimeJson).associateBy { it.pluginId }
                val lspScope = pluginRepo.currentLspScope()
                val registryUrl = storeRepo.getRegistryUrl()
                InstalledSnapshot(list, stateMap, lspScope, registryUrl)
            }
            _state.value = _state.value.copy(
                installed = loaded.installed,
                runtimeStates = loaded.runtimeStates,
                activeScope = loaded.activeScope,
                storeRegistryUrl = loaded.storeRegistryUrl,
                conflictsByPluginId = computeConflictMap(loaded.installed),
                isRefreshingInstalled = false,
            )
        }
    }

    private data class InstalledSnapshot(
        val installed: List<InstalledPluginRecord>,
        val runtimeStates: Map<String, PluginRuntimeState>,
        val activeScope: Set<String>,
        val storeRegistryUrl: String,
    )

    fun refreshStore() {
        if (_state.value.isLoadingStore) return
        _state.value = _state.value.copy(isLoadingStore = true, storeError = null)
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) { storeRepo.fetchStoreIndex() }
            res.fold(
                onSuccess = { index ->
                    val installedById = _state.value.installed.associateBy { it.manifest.id }
                    val freshUpdatable = index.plugins
                        .filter { item ->
                            val rec = installedById[item.id]
                            rec != null && item.versionCode > rec.manifest.versionCode
                        }
                        .map { it.id }
                        .toSet()
                    _state.value = _state.value.copy(
                        storeItems = index.plugins,
                        pinnedStoreUpdateIds = freshUpdatable,
                        isLoadingStore = false,
                        storeError = null,
                    )
                },
                onFailure = { err ->
                    _state.value = _state.value.copy(
                        isLoadingStore = false,
                        storeError = err.message ?: err.javaClass.simpleName,
                    )
                },
            )
        }
    }

    fun selectKindFilter(kind: PluginKind?) {
        _state.value = _state.value.copy(selectedKindFilter = kind)
    }

    fun updateRegistryUrl(url: String) {
        storeRepo.setRegistryUrl(url)
        _state.value = _state.value.copy(storeRegistryUrl = storeRepo.getRegistryUrl())
        refreshStore()
    }

    fun prepareStoreInstall(item: StorePluginItem) {
        if (item.id in _state.value.installingPlugins) return
        val candidateManifest = PluginManifest(
            id = item.id,
            name = item.name,
            version = item.version,
            versionCode = item.versionCode,
            apiVersion = item.apiVersion,
            minHostVersionCode = item.minHostVersionCode,
            kind = item.kind,
            targetPackages = item.targetPackages,
        )
        val existing = _state.value.installed.firstOrNull { it.manifest.id == item.id }
        val installedVersion = if (existing != null && item.versionCode > existing.manifest.versionCode) {
            existing.manifest.version
        } else {
            null
        }
        val conflicts = ScopeConflictDetector.detectConflicts(
            candidate = candidateManifest,
            others = _state.value.installed,
            onlyEnabled = false,
        )
        _state.value = _state.value.copy(
            pendingInstall = PendingPluginInstall.FromStore(
                item = item,
                conflicts = conflicts,
                installedVersion = installedVersion,
            ),
        )
    }

    fun prepareLocalImport(uri: Uri, onError: (String) -> Unit) {
        viewModelScope.launch {
            val (file, result) = withContext(Dispatchers.IO) { pluginRepo.inspectLocalUri(uri) }
            when (result) {
                is SlxpArchiveValidator.ValidationResult.Valid -> {
                    if (file != null) {
                        val conflicts = ScopeConflictDetector.detectConflicts(
                            candidate = result.archive.manifest,
                            others = _state.value.installed,
                            onlyEnabled = false,
                        )
                        _state.value = _state.value.copy(
                            pendingInstall = PendingPluginInstall.FromLocalFile(
                                stagedFile = file,
                                manifest = result.archive.manifest,
                                sha256 = result.archive.sha256,
                                conflicts = conflicts,
                                iconBytes = result.archive.iconBytes,
                            )
                        )
                    }
                }
                is SlxpArchiveValidator.ValidationResult.Invalid -> onError(result.reason)
            }
        }
    }

    fun dismissPendingInstall() {
        val pending = _state.value.pendingInstall
        if (pending is PendingPluginInstall.FromLocalFile) {
            try {
                pending.stagedFile.delete()
            } catch (_: Throwable) {
            }
        }
        _state.value = _state.value.copy(pendingInstall = null)
    }

    private fun updateInstallProgress(pluginId: String, progress: Float, stage: PluginInstallStage) {
        val current = _state.value.installingPlugins
        _state.value = _state.value.copy(
            installingPlugins = current + (pluginId to PluginInstallProgress(progress.coerceIn(0f, 1f), stage)),
        )
    }

    fun confirmPendingInstall(onResult: (Boolean, String) -> Unit) {
        val pending = _state.value.pendingInstall ?: return
        val targetId = when (pending) {
            is PendingPluginInstall.FromStore -> pending.item.id
            is PendingPluginInstall.FromLocalFile -> pending.manifest.id
        }
        if (targetId in _state.value.installingPlugins) {
            dismissPendingInstall()
            return
        }
        val initialStage = if (pending is PendingPluginInstall.FromStore) {
            PluginInstallStage.CONNECTING
        } else {
            PluginInstallStage.VERIFYING
        }
        _state.value = _state.value.copy(
            pendingInstall = null,
            installingPlugins = _state.value.installingPlugins + (
                targetId to PluginInstallProgress(
                    progress = if (initialStage == PluginInstallStage.VERIFYING) 1f else 0f,
                    stage = initialStage,
                )
            ),
        )
        viewModelScope.launch {
            val outcome = try {
                withContext(Dispatchers.IO) {
                    val currentScope = pluginRepo.currentLspScope()
                    when (pending) {
                        is PendingPluginInstall.FromStore -> {
                            val needsScope = pending.item.kind != PluginKind.RESOLVER &&
                                pending.item.targetPackages.any { it != "*" && it !in currentScope }
                            val downloaded = storeRepo.downloadPluginArchive(
                                item = pending.item,
                                onConnecting = {
                                    updateInstallProgress(targetId, 0f, PluginInstallStage.CONNECTING)
                                },
                                onProgress = { p ->
                                    updateInstallProgress(targetId, p.coerceIn(0f, 1f), PluginInstallStage.DOWNLOADING)
                                },
                            )
                            downloaded.fold(
                                onSuccess = { staged ->
                                    try {
                                        updateInstallProgress(targetId, 1f, PluginInstallStage.VERIFYING)
                                        pluginRepo.installValidatedFile(
                                            stagedFile = staged,
                                            expectedSha256 = pending.item.sha256,
                                            sourceUrl = pending.item.repoUrl,
                                            initialEnabled = !needsScope,
                                        )
                                    } finally {
                                        staged.delete()
                                    }
                                },
                                onFailure = { Result.failure(it) },
                            )
                        }
                        is PendingPluginInstall.FromLocalFile -> {
                            val needsScope = pending.manifest.supportsAppHook &&
                                pending.manifest.targetPackages.any { it != "*" && it !in currentScope }
                            try {
                                updateInstallProgress(targetId, 1f, PluginInstallStage.VERIFYING)
                                pluginRepo.installValidatedFile(
                                    stagedFile = pending.stagedFile,
                                    expectedSha256 = pending.sha256,
                                    sourceUrl = "local",
                                    initialEnabled = !needsScope,
                                )
                            } finally {
                                pending.stagedFile.delete()
                            }
                        }
                    }
                }
            } finally {
                _state.value = _state.value.copy(
                    installingPlugins = _state.value.installingPlugins - targetId,
                )
            }
            refreshInstalledAndRuntime()
            outcome.fold(
                onSuccess = { rec ->
                    onResult(true, rec.manifest.name)
                    if (rec.manifest.supportsAppHook) {
                        val missing = missingScopesFor(rec)
                        if (missing.isNotEmpty()) {
                            _state.value = _state.value.copy(
                                pendingScopePrompt = PendingScopePrompt(
                                    pluginId = rec.manifest.id,
                                    pluginName = rec.manifest.name,
                                    missingPackages = missing,
                                    enableAfterApproval = true,
                                )
                            )
                        }
                    }
                },
                onFailure = { err -> onResult(false, err.message ?: err.javaClass.simpleName) },
            )
        }
    }

    /**
     * Handles user toggling a plugin switch:
     * - Enabling: checks duplicate scope conflicts first, then actively prompts for missing
     *   LSPosed scopes via libxposed 102 (`requestScope`) if the plugin uses `APP_HOOK`/`HYBRID`.
     * - Disabling: disables immediately and removes unused hook scopes via `removeScope` (ref-counted).
     */
    fun onTogglePluginEnabled(
        record: InstalledPluginRecord,
        enabled: Boolean,
        onScopeCleanup: (removed: List<String>, retained: List<String>) -> Unit,
    ) {
        if (!enabled) {
            viewModelScope.launch {
                val cleanup = withContext(Dispatchers.IO) { pluginRepo.setEnabled(record.manifest.id, false) }
                _state.value = _state.value.copy(
                    installed = cleanup.updatedRecords,
                    conflictsByPluginId = computeConflictMap(cleanup.updatedRecords),
                )
                refreshInstalledAndRuntime()
                if (cleanup.removedScopes.isNotEmpty() || cleanup.retainedScopes.isNotEmpty()) {
                    onScopeCleanup(cleanup.removedScopes, cleanup.retainedScopes)
                }
            }
            return
        }

        // Enabling: check conflict with currently enabled plugins
        val conflicts = ScopeConflictDetector.detectConflicts(
            candidate = record.manifest,
            others = _state.value.installed,
            onlyEnabled = true,
        )
        if (conflicts.isNotEmpty()) {
            _state.value = _state.value.copy(
                pendingConflictEnable = PendingConflictEnablePrompt(record, conflicts),
            )
            return
        }
        proceedEnableAfterConflictCheck(record)
    }

    fun dismissConflictEnablePrompt() {
        _state.value = _state.value.copy(pendingConflictEnable = null)
    }

    fun confirmConflictEnable() {
        val prompt = _state.value.pendingConflictEnable ?: return
        _state.value = _state.value.copy(pendingConflictEnable = null)
        proceedEnableAfterConflictCheck(prompt.record)
    }

    private fun proceedEnableAfterConflictCheck(record: InstalledPluginRecord) {
        if (record.manifest.supportsAppHook) {
            val missing = missingScopesFor(record)
            if (missing.isNotEmpty()) {
                _state.value = _state.value.copy(
                    pendingScopePrompt = PendingScopePrompt(
                        pluginId = record.manifest.id,
                        pluginName = record.manifest.name,
                        missingPackages = missing,
                        enableAfterApproval = true,
                    )
                )
                return
            }
        }
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) { pluginRepo.setEnabled(record.manifest.id, true) }
            _state.value = _state.value.copy(
                installed = res.updatedRecords,
                conflictsByPluginId = computeConflictMap(res.updatedRecords),
            )
            refreshInstalledAndRuntime()
        }
    }

    fun dismissScopePrompt() {
        _state.value = _state.value.copy(pendingScopePrompt = null)
    }

    fun confirmScopePrompt(onResult: (Boolean, String) -> Unit) {
        val prompt = _state.value.pendingScopePrompt ?: return
        _state.value = _state.value.copy(pendingScopePrompt = null)
        pluginRepo.requestScopeForPackages(prompt.missingPackages) { ok, info ->
            viewModelScope.launch {
                if (ok && prompt.enableAfterApproval) {
                    withContext(Dispatchers.IO) { pluginRepo.setEnabled(prompt.pluginId, true) }
                }
                refreshInstalledAndRuntime()
                onResult(ok, info)
            }
        }
    }

    fun movePluginPriority(pluginId: String, delta: Int, onMoved: (Int, Int) -> Unit = { _, _ -> }) {
        viewModelScope.launch {
            val updated = withContext(Dispatchers.IO) { pluginRepo.movePriority(pluginId, delta) }
            _state.value = _state.value.copy(installed = updated)
            val newIdx = updated.indexOfFirst { it.manifest.id == pluginId }
            if (newIdx >= 0) {
                onMoved(newIdx + 1, updated.size)
            }
        }
    }

    fun uninstallPlugin(
        pluginId: String,
        onScopeCleanup: (removed: List<String>, retained: List<String>) -> Unit,
    ) {
        viewModelScope.launch {
            val cleanup = withContext(Dispatchers.IO) { pluginRepo.uninstall(pluginId) }
            _state.value = _state.value.copy(
                installed = cleanup.updatedRecords,
                pinnedStoreUpdateIds = _state.value.pinnedStoreUpdateIds - pluginId,
                conflictsByPluginId = computeConflictMap(cleanup.updatedRecords),
            )
            refreshInstalledAndRuntime()
            if (cleanup.removedScopes.isNotEmpty() || cleanup.retainedScopes.isNotEmpty()) {
                onScopeCleanup(cleanup.removedScopes, cleanup.retainedScopes)
            }
        }
    }

    fun readSetting(pluginId: String, key: String, defaultValue: String): String =
        pluginRepo.getSettingValue(pluginId, key, defaultValue)

    fun saveBooleanSetting(pluginId: String, key: String, value: Boolean) {
        viewModelScope.launch(Dispatchers.IO) { pluginRepo.saveBooleanSetting(pluginId, key, value) }
    }

    fun saveIntSetting(pluginId: String, key: String, value: Int) {
        viewModelScope.launch(Dispatchers.IO) { pluginRepo.saveIntSetting(pluginId, key, value) }
    }

    fun saveStringSetting(pluginId: String, key: String, value: String) {
        viewModelScope.launch(Dispatchers.IO) { pluginRepo.saveStringSetting(pluginId, key, value) }
    }

    fun requestScope(packages: List<String>, onResult: (Boolean, String) -> Unit) {
        pluginRepo.requestScopeForPackages(packages) { ok, msg ->
            viewModelScope.launch {
                refreshInstalledAndRuntime()
                onResult(ok, msg)
            }
        }
    }

    suspend fun loadStoreIconFile(pluginId: String, iconUrl: String, cacheVersion: String = ""): File? = withContext(Dispatchers.IO) {
        storeRepo.fetchStoreIconFile(pluginId, iconUrl, cacheVersion)
    }

    private fun missingScopesFor(record: InstalledPluginRecord): List<String> {
        val current = pluginRepo.currentLspScope()
        return record.manifest.targetPackages
            .filter { it.isNotBlank() && it != "*" && it !in current }
    }

    private fun computeConflictMap(
        installed: List<InstalledPluginRecord>,
    ): Map<String, List<ScopeConflictDetector.ScopeConflict>> {
        val map = HashMap<String, List<ScopeConflictDetector.ScopeConflict>>()
        for (rec in installed) {
            if (!rec.enabled) continue
            val conflicts = ScopeConflictDetector.detectConflicts(rec.manifest, installed, onlyEnabled = true)
            if (conflicts.isNotEmpty()) {
                map[rec.manifest.id] = conflicts
            }
        }
        return map
    }
}

class PluginViewModelFactory(
    private val appContext: Context,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = PluginViewModel(appContext) as T
}
