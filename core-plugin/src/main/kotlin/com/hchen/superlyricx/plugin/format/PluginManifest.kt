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

package com.hchen.superlyricx.plugin.format

import com.hchen.superlyricx.plugin.api.PluginApiConstants
import com.hchen.superlyricx.plugin.api.TimeoutPolicy
import org.json.JSONArray
import org.json.JSONObject

enum class PluginKind {
    APP_HOOK,
    RESOLVER,
    HYBRID,
}

/**
 * Optional declarative track-switch hold policy for `APP_HOOK` / `HYBRID` plugins.
 * Allows pure `APP_HOOK` plugins to suppress SuperLyricX's built-in online/audio resolution
 * immediately on track switch without needing a companion `RESOLVER` class or `:plugin` IPC.
 */
data class AppHookPolicy(
    val holdOnTrackSwitch: Boolean = false,
    val holdTimeoutMs: Long = 3_500L,
    val timeoutPolicy: TimeoutPolicy = TimeoutPolicy.FALLBACK_TO_CORE,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("holdOnTrackSwitch", holdOnTrackSwitch)
        put("holdTimeoutMs", holdTimeoutMs.coerceIn(300L, 30_000L))
        put("timeoutPolicy", timeoutPolicy.name)
    }

    companion object {
        fun fromJson(obj: JSONObject?): AppHookPolicy? {
            if (obj == null) return null
            val policyRaw = obj.optString("timeoutPolicy", TimeoutPolicy.FALLBACK_TO_CORE.name).uppercase()
            val policy = runCatching { TimeoutPolicy.valueOf(policyRaw) }
                .getOrDefault(TimeoutPolicy.FALLBACK_TO_CORE)
            return AppHookPolicy(
                holdOnTrackSwitch = obj.optBoolean("holdOnTrackSwitch", false),
                holdTimeoutMs = obj.optLong("holdTimeoutMs", 3_500L).coerceIn(300L, 30_000L),
                timeoutPolicy = policy,
            )
        }
    }
}

enum class PluginSettingType {
    BOOLEAN,
    INT,
    STRING,
    SELECT,
}

data class PluginSettingSchema(
    val key: String,
    val type: PluginSettingType,
    val title: String,
    val summary: String = "",
    val defaultValue: String = "",
    val min: Int? = null,
    val max: Int? = null,
    val options: List<String> = emptyList(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("key", key)
        put("type", type.name)
        put("title", title)
        if (summary.isNotEmpty()) put("summary", summary)
        if (defaultValue.isNotEmpty()) put("default", defaultValue)
        if (min != null) put("min", min)
        if (max != null) put("max", max)
        if (options.isNotEmpty()) {
            val arr = JSONArray()
            options.forEach(arr::put)
            put("options", arr)
        }
    }

    companion object {
        fun fromJson(obj: JSONObject): PluginSettingSchema? {
            val key = obj.optString("key", "").trim()
            val title = obj.optString("title", "").trim()
            if (key.isEmpty() || title.isEmpty()) return null
            val type = runCatching {
                PluginSettingType.valueOf(obj.optString("type", "STRING").uppercase())
            }.getOrNull() ?: return null
            val defaultVal = if (obj.has("default") && !obj.isNull("default")) {
                obj.get("default").toString()
            } else {
                ""
            }
            val optsArr = obj.optJSONArray("options")
            val opts = if (optsArr != null) {
                buildList(optsArr.length()) {
                    for (i in 0 until optsArr.length()) {
                        val v = optsArr.optString(i, "")
                        if (v.isNotEmpty()) add(v)
                    }
                }
            } else {
                emptyList()
            }
            return PluginSettingSchema(
                key = key,
                type = type,
                title = title,
                summary = obj.optString("summary", ""),
                defaultValue = defaultVal,
                min = if (obj.has("min")) obj.optInt("min") else null,
                max = if (obj.has("max")) obj.optInt("max") else null,
                options = opts,
            )
        }
    }
}

data class PluginManifest(
    val schemaVersion: Int = PluginApiConstants.MANIFEST_SCHEMA_VERSION,
    val id: String,
    val name: String,
    val version: String,
    val versionCode: Int,
    val apiVersion: Int = PluginApiConstants.PLUGIN_API_VERSION,
    val minHostVersionCode: Int = 100,
    val author: String = "",
    val description: String = "",
    val homepage: String = "",
    val license: String = "",
    val kind: PluginKind,
    val targetPackages: List<String> = emptyList(),
    val appHookEntry: String? = null,
    val resolverEntry: String? = null,
    val appHookPolicy: AppHookPolicy? = null,
    val permissions: List<String> = emptyList(),
    val settingsSchema: List<PluginSettingSchema> = emptyList(),
) {
    val supportsAppHook: Boolean get() = kind == PluginKind.APP_HOOK || kind == PluginKind.HYBRID
    val supportsResolver: Boolean get() = kind == PluginKind.RESOLVER || kind == PluginKind.HYBRID

    fun matchesPackage(packageName: String): Boolean {
        if (targetPackages.isEmpty()) return kind == PluginKind.RESOLVER
        return targetPackages.any { it == "*" || it == packageName }
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("schemaVersion", schemaVersion)
        put("id", id)
        put("name", name)
        put("version", version)
        put("versionCode", versionCode)
        put("apiVersion", apiVersion)
        put("minHostVersionCode", minHostVersionCode)
        put("author", author)
        put("description", description)
        put("homepage", homepage)
        put("license", license)
        put("kind", kind.name)
        put("targetPackages", JSONArray().apply { targetPackages.forEach(::put) })
        put(
            "entries",
            JSONObject().apply {
                if (!appHookEntry.isNullOrBlank()) put("appHook", appHookEntry)
                if (!resolverEntry.isNullOrBlank()) put("resolver", resolverEntry)
            },
        )
        if (appHookPolicy != null) put("appHookPolicy", appHookPolicy.toJson())
        put("permissions", JSONArray().apply { permissions.forEach(::put) })
        put("settingsSchema", JSONArray().apply { settingsSchema.forEach { put(it.toJson()) } })
    }

    companion object {
        fun fromJson(obj: JSONObject): PluginManifest {
            val entriesObj = obj.optJSONObject("entries")
            val kindRaw = obj.optString("kind", "").uppercase()
            val kind = runCatching { PluginKind.valueOf(kindRaw) }
                .getOrElse { throw IllegalArgumentException("Unsupported plugin kind: '$kindRaw'") }
            val pkgsArr = obj.optJSONArray("targetPackages")
            val pkgs = buildList {
                if (pkgsArr != null) {
                    for (i in 0 until pkgsArr.length()) {
                        val p = pkgsArr.optString(i, "").trim()
                        if (p.isNotEmpty()) add(p)
                    }
                }
            }
            val permsArr = obj.optJSONArray("permissions")
            val perms = buildList {
                if (permsArr != null) {
                    for (i in 0 until permsArr.length()) {
                        val p = permsArr.optString(i, "").trim()
                        if (p.isNotEmpty()) add(p)
                    }
                }
            }
            val settingsArr = obj.optJSONArray("settingsSchema")
            val settings = buildList {
                if (settingsArr != null) {
                    for (i in 0 until settingsArr.length()) {
                        val item = settingsArr.optJSONObject(i) ?: continue
                        PluginSettingSchema.fromJson(item)?.let(::add)
                    }
                }
            }
            return PluginManifest(
                schemaVersion = obj.optInt("schemaVersion", 0),
                id = obj.optString("id", "").trim(),
                name = obj.optString("name", "").trim(),
                version = obj.optString("version", "").trim(),
                versionCode = obj.optInt("versionCode", 0),
                apiVersion = obj.optInt("apiVersion", 0),
                minHostVersionCode = obj.optInt("minHostVersionCode", 0),
                author = obj.optString("author", "").trim(),
                description = obj.optString("description", "").trim(),
                homepage = obj.optString("homepage", "").trim(),
                license = obj.optString("license", "").trim(),
                kind = kind,
                targetPackages = pkgs,
                appHookEntry = entriesObj?.optString("appHook", "")?.trim()?.takeIf { it.isNotEmpty() },
                resolverEntry = entriesObj?.optString("resolver", "")?.trim()?.takeIf { it.isNotEmpty() },
                appHookPolicy = AppHookPolicy.fromJson(obj.optJSONObject("appHookPolicy")),
                permissions = perms,
                settingsSchema = settings,
            )
        }
    }
}

data class InstalledPluginRecord(
    val manifest: PluginManifest,
    val sha256: String,
    val enabled: Boolean,
    val priority: Int,
    val installedAtMs: Long,
    val sourceUrl: String = "",
    val localFilePath: String = "",
    val remoteFileName: String = "",
    val iconFilePath: String = "",
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("manifest", manifest.toJson())
        put("sha256", sha256)
        put("enabled", enabled)
        put("priority", priority)
        put("installedAtMs", installedAtMs)
        if (sourceUrl.isNotEmpty()) put("sourceUrl", sourceUrl)
        if (localFilePath.isNotEmpty()) put("localFilePath", localFilePath)
        if (remoteFileName.isNotEmpty()) put("remoteFileName", remoteFileName)
        if (iconFilePath.isNotEmpty()) put("iconFilePath", iconFilePath)
    }

    companion object {
        fun remoteFileNameFor(pluginId: String): String {
            val safe = pluginId.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            return "slxp_$safe.slxp"
        }

        fun fromJson(obj: JSONObject): InstalledPluginRecord? = runCatching {
            val manifestObj = obj.optJSONObject("manifest") ?: return null
            InstalledPluginRecord(
                manifest = PluginManifest.fromJson(manifestObj),
                sha256 = obj.optString("sha256", ""),
                enabled = obj.optBoolean("enabled", true),
                priority = obj.optInt("priority", 100),
                installedAtMs = obj.optLong("installedAtMs", 0L),
                sourceUrl = obj.optString("sourceUrl", ""),
                localFilePath = obj.optString("localFilePath", ""),
                remoteFileName = obj.optString("remoteFileName", ""),
                iconFilePath = obj.optString("iconFilePath", ""),
            )
        }.getOrNull()

        fun encodeList(records: List<InstalledPluginRecord>): String =
            JSONArray().apply { records.forEach { put(it.toJson()) } }.toString()

        fun decodeList(raw: String?): List<InstalledPluginRecord> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(raw)
                buildList(arr.length()) {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        fromJson(obj)?.let(::add)
                    }
                }
            }.getOrDefault(emptyList())
        }
    }
}
