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

package com.hchen.superlyricx.plugin.fault

import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

enum class PluginRuntimeStatus {
    LOADED,
    IDLE,
    FAULTED,
    DISABLED,
}

data class PluginRuntimeState(
    val pluginId: String,
    val status: PluginRuntimeStatus,
    val failureCount: Int = 0,
    val lastError: String = "",
    val updatedAtMs: Long = 0L,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("pluginId", pluginId)
        put("status", status.name)
        put("failureCount", failureCount)
        put("lastError", lastError)
        put("updatedAtMs", updatedAtMs)
    }

    companion object {
        fun fromJson(obj: JSONObject): PluginRuntimeState = PluginRuntimeState(
            pluginId = obj.optString("pluginId", ""),
            status = runCatching {
                PluginRuntimeStatus.valueOf(obj.optString("status", PluginRuntimeStatus.IDLE.name))
            }.getOrDefault(PluginRuntimeStatus.IDLE),
            failureCount = obj.optInt("failureCount", 0),
            lastError = obj.optString("lastError", ""),
            updatedAtMs = obj.optLong("updatedAtMs", 0L),
        )

        fun encodeList(states: Collection<PluginRuntimeState>): String =
            JSONArray().apply { states.forEach { put(it.toJson()) } }.toString()

        fun decodeList(raw: String?): List<PluginRuntimeState> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(raw)
                buildList(arr.length()) {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        add(fromJson(o))
                    }
                }
            }.getOrDefault(emptyList())
        }
    }
}

/**
 * Consecutive-failure circuit breaker preventing a buggy plugin from repeatedly crashing
 * `:plugin` or a targeted music app process.
 */
class PluginCircuitBreaker(
    private val maxConsecutiveFailures: Int = DEFAULT_MAX_FAILURES,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private val states = ConcurrentHashMap<String, PluginRuntimeState>()

    fun isTripped(pluginId: String): Boolean =
        states[pluginId]?.status == PluginRuntimeStatus.FAULTED

    fun markLoaded(pluginId: String) {
        states[pluginId] = PluginRuntimeState(
            pluginId = pluginId,
            status = PluginRuntimeStatus.LOADED,
            failureCount = 0,
            lastError = "",
            updatedAtMs = clockMs(),
        )
    }

    fun recordSuccess(pluginId: String) {
        val current = states[pluginId]
        if (current != null && current.status == PluginRuntimeStatus.FAULTED) return
        states[pluginId] = PluginRuntimeState(
            pluginId = pluginId,
            status = PluginRuntimeStatus.LOADED,
            failureCount = 0,
            lastError = "",
            updatedAtMs = clockMs(),
        )
    }

    fun recordFailure(pluginId: String, error: Throwable?): PluginRuntimeState {
        val message = error?.let {
            val detail = it.message?.take(240).orEmpty()
            if (detail.isNotEmpty()) "${it.javaClass.simpleName}: $detail" else it.javaClass.simpleName
        } ?: "Unknown plugin error"
        return recordFailureMessage(pluginId, message)
    }

    fun recordFailureMessage(pluginId: String, message: String): PluginRuntimeState {
        val updated = states.compute(pluginId) { _, prev ->
            val nextCount = (prev?.failureCount ?: 0) + 1
            val nextStatus = if (nextCount >= maxConsecutiveFailures) {
                PluginRuntimeStatus.FAULTED
            } else {
                prev?.status ?: PluginRuntimeStatus.LOADED
            }
            PluginRuntimeState(
                pluginId = pluginId,
                status = nextStatus,
                failureCount = nextCount,
                lastError = message,
                updatedAtMs = clockMs(),
            )
        }
        return updated!!
    }

    fun reset(pluginId: String) {
        states.remove(pluginId)
    }

    fun clear() {
        states.clear()
    }

    fun snapshot(): List<PluginRuntimeState> = states.values.sortedBy { it.pluginId }

    companion object {
        const val DEFAULT_MAX_FAILURES = 3
    }
}
