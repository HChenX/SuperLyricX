package com.hchen.superlyricx.plugin.api

/**
 * Binary-compatible constants for the SuperLyricX Plugin SDK.
 */
object PluginApiConstants {
    const val PLUGIN_API_VERSION = 1
    const val MANIFEST_SCHEMA_VERSION = 1
    const val SLXP_EXTENSION = ".slxp"
    const val MANIFEST_ENTRY = "manifest.json"
    const val PRIMARY_DEX_ENTRY = "classes.dex"
    const val CHECKSUMS_ENTRY = "META-INF/SHA256SUMS"

    const val PERM_HOOK_TARGET_APP = "HOOK_TARGET_APP"
    const val PERM_SUBMIT_LYRIC = "SUBMIT_LYRIC"
    const val PERM_CORE_ONLINE_FETCH = "CORE_ONLINE_FETCH"
    const val PERM_NETWORK = "NETWORK"
    const val PERM_DEXKIT = "DEXKIT"
    const val PERM_READ_LOCAL_FILES = "READ_LOCAL_FILES"
}
