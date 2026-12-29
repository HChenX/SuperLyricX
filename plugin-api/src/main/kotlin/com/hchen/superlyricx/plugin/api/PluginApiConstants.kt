/*
 * This file is part of SuperLyricX.
 *
 * Copyright (C) 2026 HChenX
 *
 * SuperLyricX Plugin API is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 2.1 of the License, or
 * (at your option) any later version.
 *
 * SuperLyricX Plugin API is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with SuperLyricX. If not, see <https://www.gnu.org/licenses/>.
 *
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */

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
