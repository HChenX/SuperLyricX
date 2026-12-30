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

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.core.content.edit
import com.hchen.superlyricx.BuildConfig
import com.hchen.superlyricx.network.cache.LyricCacheStore
import com.hchen.superlyricx.plugin.format.InstalledPluginRecord
import com.hchen.superlyricx.plugin.format.ScopeConflictDetector
import com.hchen.superlyricx.plugin.format.SlxpArchiveValidator
import com.hchen.superlyricx.plugin.ipc.PluginIpcProtocol
import com.hchen.superlyricx.ui.Application
import io.github.libxposed.service.XposedService
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Manages installed `.slxp` plugins, local + libxposed remote file synchronization,
 * scoped declarative plugin configs, and dynamic LSPosed scope requests.
 */
class PluginRepository(
    private val context: Context,
) {
    private val pluginsDir: File = File(context.filesDir, "plugins").apply { mkdirs() }

    private fun localRegistryPrefs(): SharedPreferences =
        context.getSharedPreferences(PluginIpcProtocol.PLUGIN_PREFS_NAME, Context.MODE_PRIVATE)

    private fun remoteRegistryPrefs(): SharedPreferences? = runCatching {
        Application.getXposedService()?.getRemotePreferences(PluginIpcProtocol.PLUGIN_PREFS_NAME)
    }.getOrNull()

    private fun localConfigPrefs(): SharedPreferences =
        context.getSharedPreferences(PluginIpcProtocol.PLUGIN_CONFIG_PREFS_NAME, Context.MODE_PRIVATE)

    private fun remoteConfigPrefs(): SharedPreferences? = runCatching {
        Application.getXposedService()?.getRemotePreferences(PluginIpcProtocol.PLUGIN_CONFIG_PREFS_NAME)
    }.getOrNull()

    fun listInstalled(): List<InstalledPluginRecord> {
        val raw = localRegistryPrefs().getString(PluginIpcProtocol.KEY_INSTALLED_REGISTRY_JSON, null)
            ?: remoteRegistryPrefs()?.getString(PluginIpcProtocol.KEY_INSTALLED_REGISTRY_JSON, null)
        return InstalledPluginRecord.decodeList(raw).sortedBy { it.priority }
    }

    fun inspectLocalUri(uri: Uri): Pair<File?, SlxpArchiveValidator.ValidationResult> {
        val tempFile = File(context.cacheDir, "import_${System.currentTimeMillis()}.slxp")
        return try {
            val stream = context.contentResolver.openInputStream(uri)
                ?: return null to SlxpArchiveValidator.ValidationResult.Invalid("Cannot open selected file")
            stream.use { input ->
                FileOutputStream(tempFile).use { output ->
                    val buf = ByteArray(8192)
                    var total = 0L
                    while (true) {
                        val r = input.read(buf)
                        if (r <= 0) break
                        total += r
                        if (total > SlxpArchiveValidator.MAX_ARCHIVE_BYTES) {
                            return null to SlxpArchiveValidator.ValidationResult.Invalid("Plugin archive exceeds 20 MB limit")
                        }
                        output.write(buf, 0, r)
                    }
                }
            }
            val result = SlxpArchiveValidator.validateFile(tempFile, BuildConfig.VERSION_CODE)
            if (result is SlxpArchiveValidator.ValidationResult.Invalid) {
                tempFile.delete()
                null to result
            } else {
                tempFile to result
            }
        } catch (t: Throwable) {
            tempFile.delete()
            null to SlxpArchiveValidator.ValidationResult.Invalid(t.message ?: t.javaClass.simpleName)
        }
    }

    data class ScopeCleanupResult(
        val updatedRecords: List<InstalledPluginRecord>,
        val removedScopes: List<String>,
        val retainedScopes: List<String>,
    )

    fun installValidatedFile(
        stagedFile: File,
        expectedSha256: String? = null,
        sourceUrl: String = "",
        initialEnabled: Boolean = true,
    ): Result<InstalledPluginRecord> {
        val validation = SlxpArchiveValidator.validateFile(
            file = stagedFile,
            hostVersionCode = BuildConfig.VERSION_CODE,
            expectedSha256 = expectedSha256,
        )
        if (validation is SlxpArchiveValidator.ValidationResult.Invalid) {
            return Result.failure(IllegalArgumentException(validation.reason))
        }
        val valid = (validation as SlxpArchiveValidator.ValidationResult.Valid).archive
        val manifest = valid.manifest
        val safeDirName = manifest.id.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val targetDir = File(pluginsDir, safeDirName).apply { mkdirs() }
        val targetFile = File(targetDir, "plugin.slxp")
        val iconFile = File(targetDir, "icon.img")

        return try {
            stagedFile.copyTo(targetFile, overwrite = true)
            val iconBytes = valid.iconBytes
            val persistedIconPath = if (iconBytes != null && iconBytes.isNotEmpty()) {
                iconFile.writeBytes(iconBytes)
                iconFile.absolutePath
            } else {
                if (iconFile.isFile) iconFile.delete()
                ""
            }
            val remoteName = if (manifest.supportsAppHook) {
                InstalledPluginRecord.remoteFileNameFor(manifest.id)
            } else {
                ""
            }
            if (remoteName.isNotEmpty()) {
                syncFileToXposedRemote(targetFile, remoteName)
            }

            val existing = listInstalled().toMutableList()
            val prevIndex = existing.indexOfFirst { it.manifest.id == manifest.id }
            val priority = if (prevIndex >= 0) existing[prevIndex].priority else (existing.maxOfOrNull { it.priority } ?: 0) + 10
            val enabled = if (prevIndex >= 0) existing[prevIndex].enabled else initialEnabled
            val record = InstalledPluginRecord(
                manifest = manifest,
                sha256 = valid.sha256,
                enabled = enabled,
                priority = priority,
                installedAtMs = System.currentTimeMillis(),
                sourceUrl = sourceUrl,
                localFilePath = targetFile.absolutePath,
                remoteFileName = remoteName,
                iconFilePath = persistedIconPath,
            )
            if (prevIndex >= 0) {
                existing[prevIndex] = record
            } else {
                existing.add(record)
            }
            persistRegistry(existing)
            Result.success(record)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    fun setEnabled(pluginId: String, enabled: Boolean): ScopeCleanupResult {
        val current = listInstalled()
        val target = current.firstOrNull { it.manifest.id == pluginId }
        val updated = current.map {
            if (it.manifest.id == pluginId) it.copy(enabled = enabled) else it
        }
        persistRegistry(updated)
        if (!enabled && target != null) {
            val plan = ScopeConflictDetector.computeRemovableHookScopes(
                target = target,
                remainingRecords = updated,
                currentLspScope = currentLspScope(),
            )
            val removed = removeScopesFromLsp(plan.toRemove)
            return ScopeCleanupResult(updated, removed, plan.retainedInUse)
        }
        return ScopeCleanupResult(updated, emptyList(), emptyList())
    }

    fun movePriority(pluginId: String, delta: Int): List<InstalledPluginRecord> {
        val sorted = listInstalled().sortedBy { it.priority }.toMutableList()
        val idx = sorted.indexOfFirst { it.manifest.id == pluginId }
        val target = idx + delta
        if (idx < 0 || target !in sorted.indices) return sorted
        val moved = sorted.removeAt(idx)
        sorted.add(target, moved)
        val reindexed = sorted.mapIndexed { index, record ->
            record.copy(priority = (index + 1) * 10)
        }
        persistRegistry(reindexed)
        return reindexed
    }

    fun uninstall(pluginId: String): ScopeCleanupResult {
        val current = listInstalled()
        val target = current.firstOrNull { it.manifest.id == pluginId }
        val remaining = current.filterNot { it.manifest.id == pluginId }
        var removedScopes: List<String> = emptyList()
        var retainedScopes: List<String> = emptyList()
        if (target != null) {
            val plan = ScopeConflictDetector.computeRemovableHookScopes(
                target = target,
                remainingRecords = remaining,
                currentLspScope = currentLspScope(),
            )
            removedScopes = removeScopesFromLsp(plan.toRemove)
            retainedScopes = plan.retainedInUse
            if (target.localFilePath.isNotBlank()) {
                try {
                    File(target.localFilePath).parentFile?.deleteRecursively()
                } catch (_: Throwable) {
                }
            }
            if (target.remoteFileName.isNotBlank()) {
                try {
                    Application.getXposedService()?.deleteRemoteFile(target.remoteFileName)
                } catch (_: Throwable) {
                }
            }
            clearPluginConfig(pluginId)
            try {
                LyricCacheStore(context.cacheDir).clearNamespace(LyricCacheStore.pluginNamespace(pluginId))
            } catch (_: Throwable) {
            }
        }
        persistRegistry(remaining)
        return ScopeCleanupResult(remaining, removedScopes, retainedScopes)
    }

    private fun removeScopesFromLsp(packages: List<String>): List<String> {
        if (packages.isEmpty()) return emptyList()
        val service = Application.getXposedService() ?: return emptyList()
        return try {
            service.removeScope(packages)
            packages
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to remove LSPosed scopes $packages", t)
            emptyList()
        }
    }

    fun getSettingValue(pluginId: String, key: String, defaultValue: String): String {
        val fullKey = "cfg_${pluginId}_$key"
        val prefs = localConfigPrefs()
        return when (val v = prefs.all[fullKey]) {
            is Boolean -> v.toString()
            is Int -> v.toString()
            is Long -> v.toString()
            is String -> v
            else -> defaultValue
        }
    }

    fun saveBooleanSetting(pluginId: String, key: String, value: Boolean) {
        val fullKey = "cfg_${pluginId}_$key"
        localConfigPrefs().edit(commit = true) { putBoolean(fullKey, value) }
        remoteConfigPrefs()?.edit(commit = true) { putBoolean(fullKey, value) }
        EngineStatusClient.notifyPluginsReload()
    }

    fun saveIntSetting(pluginId: String, key: String, value: Int) {
        val fullKey = "cfg_${pluginId}_$key"
        localConfigPrefs().edit(commit = true) { putInt(fullKey, value) }
        remoteConfigPrefs()?.edit(commit = true) { putInt(fullKey, value) }
        EngineStatusClient.notifyPluginsReload()
    }

    fun saveStringSetting(pluginId: String, key: String, value: String) {
        val fullKey = "cfg_${pluginId}_$key"
        localConfigPrefs().edit(commit = true) { putString(fullKey, value) }
        remoteConfigPrefs()?.edit(commit = true) { putString(fullKey, value) }
        EngineStatusClient.notifyPluginsReload()
    }

    fun currentLspScope(): Set<String> = runCatching {
        Application.getXposedService()?.scope?.toSet().orEmpty()
    }.getOrDefault(emptySet())

    fun requestScopeForPackages(
        packages: List<String>,
        onResult: (Boolean, String) -> Unit,
    ) {
        val service = Application.getXposedService()
        if (service == null) {
            onResult(false, "LSPosed XposedService unavailable")
            return
        }
        val concrete = packages.filter { it.isNotBlank() && it != "*" }
        if (concrete.isEmpty()) {
            onResult(true, "")
            return
        }
        try {
            service.requestScope(
                concrete,
                object : XposedService.OnScopeEventListener {
                    override fun onScopeRequestApproved(approved: MutableList<String>) {
                        onResult(true, approved.joinToString(", "))
                    }

                    override fun onScopeRequestFailed(message: String) {
                        onResult(false, message)
                    }
                },
            )
        } catch (t: Throwable) {
            onResult(false, t.message ?: t.javaClass.simpleName)
        }
    }

    private fun clearPluginConfig(pluginId: String) {
        val prefix = "cfg_${pluginId}_"
        fun removeFrom(prefs: SharedPreferences?) {
            if (prefs == null) return
            prefs.edit {
                for (k in prefs.all.keys) {
                    if (k.startsWith(prefix)) remove(k)
                }
            }
        }
        removeFrom(localConfigPrefs())
        removeFrom(remoteConfigPrefs())
    }

    private fun persistRegistry(records: List<InstalledPluginRecord>) {
        val json = InstalledPluginRecord.encodeList(records)
        localRegistryPrefs().edit(commit = true) {
            putString(PluginIpcProtocol.KEY_INSTALLED_REGISTRY_JSON, json)
        }
        remoteRegistryPrefs()?.edit(commit = true) {
            putString(PluginIpcProtocol.KEY_INSTALLED_REGISTRY_JSON, json)
        }
        EngineStatusClient.notifyPluginsReload(json)
    }

    private fun syncFileToXposedRemote(localFile: File, remoteName: String) {
        val service = Application.getXposedService() ?: return
        try {
            val pfd: ParcelFileDescriptor = service.openRemoteFile(remoteName)
            pfd.use { descriptor ->
                FileOutputStream(descriptor.fileDescriptor).use { out ->
                    out.channel.truncate(0L)
                    FileInputStream(localFile).use { input ->
                        input.copyTo(out)
                    }
                    out.flush()
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to sync $remoteName to Xposed remote file", t)
        }
    }

    companion object {
        private const val TAG = "SLX-PluginRepo"
    }
}
