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

package com.hchen.superlyricx.plugin.ipc

/**
 * Shared IPC transaction codes and preference keys across `system_server`, `:plugin`,
 * the module UI, and targeted music app processes.
 */
object PluginIpcProtocol {
    const val PLUGIN_PREFS_NAME = "superlyricx_plugins"
    const val PLUGIN_CONFIG_PREFS_NAME = "superlyricx_plugin_cfg"
    const val KEY_INSTALLED_REGISTRY_JSON = "installed_plugins_json"
    const val KEY_FAULTS_JSON = "plugin_faults_json"

    const val PLUGIN_BRIDGE_SERVICE_NAME = "super_lyric.x.plugin"
    const val PLUGIN_HOST_SERVICE_CLASS = "com.hchen.superlyricx.plugin.host.PluginHostService"
    const val MODULE_PACKAGE = "com.hchen.superlyricx"

    const val MAX_IPC_JSON_BYTES = 512 * 1024

    /** Transactions handled by [com.hchen.superlyricx.plugin.host.PluginHostService] (`:plugin`). */
    object HostServiceTx {
        const val PING = 1
        const val RELOAD_PLUGINS = 2
        const val RESOLVE_TRACK = 3
        const val NOTIFY_PLAYBACK = 4
        const val GET_RUNTIME_STATES = 5
        const val DISPATCH_APP_HOOK_MESSAGE = 6
    }

    /** Callback transactions from `:plugin` back to `system_server` `PluginCoordinator`. */
    object CoreCallbackTx {
        const val CURRENT_TRACK = 1
        const val FETCH_CORE_ONLINE = 2
        const val SUBMIT_LYRIC = 3
        const val SUBMIT_PURE_MUSIC = 4
        const val SUBMIT_OFFSET = 5
        const val WITHDRAW_LYRIC = 6
    }

    /** Transactions exposed to authorized `APP_HOOK` music apps via `super_lyric.x.plugin`. */
    object AppBridgeTx {
        const val CURRENT_TRACK = 1
        const val FETCH_CORE_ONLINE = 2
        const val SUBMIT_LYRIC = 3
        const val SUBMIT_PURE_MUSIC = 4
        const val SUBMIT_OFFSET = 5
        const val WITHDRAW_LYRIC = 6
        const val HOLD_TRACK = 7
        const val RELEASE_TO_CORE = 8
        const val SET_AUTO_HOLD_POLICY = 9
        const val SEND_TO_RESOLVER = 10
    }
}
