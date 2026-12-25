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
    }
}
