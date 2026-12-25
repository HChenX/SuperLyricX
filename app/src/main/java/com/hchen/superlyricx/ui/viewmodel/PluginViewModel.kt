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
import com.hchen.superlyricx.plugin.format.SlxpArchiveValidator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

sealed class PendingPluginInstall {
    data class FromStore(val item: StorePluginItem) : PendingPluginInstall()
    data class FromLocalFile(
        val stagedFile: File,
        val manifest: PluginManifest,
        val sha256: String,
    ) : PendingPluginInstall()
}

data class PluginUiState(
    val installed: List<InstalledPluginRecord> = emptyList(),
    val runtimeStates: Map<String, PluginRuntimeState> = emptyMap(),
    val activeScope: Set<String> = emptySet(),
    val storeItems: List<StorePluginItem> = emptyList(),
    val storeDisclaimer: String = "",
    val storeRegistryUrl: String = PluginStoreRepository.DEFAULT_GITHUB_INDEX_URL,
    val isLoadingStore: Boolean = false,
    val isInstalling: Boolean = false,
    val storeError: String? = null,
    val pendingInstall: PendingPluginInstall? = null,
    val selectedKindFilter: PluginKind? = null,
    val searchQuery: String = "",
)

class PluginViewModel(
    appContext: Context,
) : ViewModel() {

    private val pluginRepo = PluginRepository(appContext)
    private val storeRepo = PluginStoreRepository(appContext)

    private val _state = MutableStateFlow(
        PluginUiState(
            installed = pluginRepo.listInstalled(),
            activeScope = pluginRepo.currentLspScope(),
            storeRegistryUrl = storeRepo.getRegistryUrl(),
        )
    )
    val state: StateFlow<PluginUiState> = _state.asStateFlow()

    init {
        refreshInstalledAndRuntime()
    }

    fun refreshInstalledAndRuntime() {
        viewModelScope.launch {
            val (installed, states, scope) = withContext(Dispatchers.IO) {
                val list = pluginRepo.listInstalled()
                val runtimeJson = EngineStatusClient.fetchPluginRuntimeStatesJson()
                val stateMap = PluginRuntimeState.decodeList(runtimeJson).associateBy { it.pluginId }
                val lspScope = pluginRepo.currentLspScope()
                Triple(list, stateMap, lspScope)
            }
            _state.value = _state.value.copy(
                installed = installed,
                runtimeStates = states,
                activeScope = scope,
            )
        }
    }

    fun refreshStore() {
        if (_state.value.isLoadingStore) return
        _state.value = _state.value.copy(isLoadingStore = true, storeError = null)
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) { storeRepo.fetchStoreIndex() }
            res.fold(
                onSuccess = { index ->
                    _state.value = _state.value.copy(
                        storeItems = index.plugins,
                        storeDisclaimer = index.disclaimer,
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

    fun updateSearchQuery(query: String) {
        _state.value = _state.value.copy(searchQuery = query)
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
        _state.value = _state.value.copy(pendingInstall = PendingPluginInstall.FromStore(item))
    }

    fun prepareLocalImport(uri: Uri, onError: (String) -> Unit) {
        viewModelScope.launch {
            val (file, result) = withContext(Dispatchers.IO) { pluginRepo.inspectLocalUri(uri) }
            when (result) {
                is SlxpArchiveValidator.ValidationResult.Valid -> {
                    if (file != null) {
                        _state.value = _state.value.copy(
                            pendingInstall = PendingPluginInstall.FromLocalFile(
                                stagedFile = file,
                                manifest = result.archive.manifest,
                                sha256 = result.archive.sha256,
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

    fun confirmPendingInstall(onResult: (Boolean, String) -> Unit) {
        val pending = _state.value.pendingInstall ?: return
        _state.value = _state.value.copy(pendingInstall = null, isInstalling = true)
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                when (pending) {
                    is PendingPluginInstall.FromStore -> {
                        val downloaded = storeRepo.downloadPluginArchive(pending.item)
                        downloaded.fold(
                            onSuccess = { staged ->
                                try {
                                    pluginRepo.installValidatedFile(
                                        stagedFile = staged,
                                        expectedSha256 = pending.item.sha256,
                                        sourceUrl = pending.item.repoUrl,
                                    )
                                } finally {
                                    staged.delete()
                                }
                            },
                            onFailure = { Result.failure(it) },
                        )
                    }
                    is PendingPluginInstall.FromLocalFile -> {
                        try {
                            pluginRepo.installValidatedFile(
                                stagedFile = pending.stagedFile,
                                expectedSha256 = pending.sha256,
                                sourceUrl = "local",
                            )
                        } finally {
                            pending.stagedFile.delete()
                        }
                    }
                }
            }
            _state.value = _state.value.copy(isInstalling = false)
            refreshInstalledAndRuntime()
            outcome.fold(
                onSuccess = { rec -> onResult(true, rec.manifest.name) },
                onFailure = { err -> onResult(false, err.message ?: err.javaClass.simpleName) },
            )
        }
    }

    fun setPluginEnabled(pluginId: String, enabled: Boolean) {
        viewModelScope.launch {
            val updated = withContext(Dispatchers.IO) { pluginRepo.setEnabled(pluginId, enabled) }
            _state.value = _state.value.copy(installed = updated)
            refreshInstalledAndRuntime()
        }
    }

    fun movePluginPriority(pluginId: String, delta: Int) {
        viewModelScope.launch {
            val updated = withContext(Dispatchers.IO) { pluginRepo.movePriority(pluginId, delta) }
            _state.value = _state.value.copy(installed = updated)
        }
    }

    fun uninstallPlugin(pluginId: String) {
        viewModelScope.launch {
            val remaining = withContext(Dispatchers.IO) { pluginRepo.uninstall(pluginId) }
            _state.value = _state.value.copy(installed = remaining)
            refreshInstalledAndRuntime()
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
}

class PluginViewModelFactory(
    private val appContext: Context,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = PluginViewModel(appContext) as T
}
