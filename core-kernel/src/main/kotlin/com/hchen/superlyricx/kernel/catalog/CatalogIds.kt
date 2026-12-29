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

package com.hchen.superlyricx.kernel.catalog

import com.hchen.superlyricx.kernel.identity.TrackIdentity

enum class LyricCatalog {
    NETEASE,
    KUGOU,
    QQ,
    SHAZAM,
    LRCLIB,
}

data class CatalogId(
    val catalog: LyricCatalog,
    val rawId: String,
)

object CatalogIds {
    private val KUGOU_HASH_REGEX = Regex("^[0-9a-fA-F]{32}$")
    private val QQ_MID_REGEX = Regex("^[0-9A-Za-z]{8,32}$")

    @JvmStatic
    fun neteaseSongId(raw: String?): Long? {
        val trimmed = TrackIdentity.usableId(raw) ?: return null
        val id = trimmed.toLongOrNull() ?: return null
        return id.takeIf { it > 0L }
    }

    @JvmStatic
    fun kugouHash(raw: String?): String? {
        val trimmed = TrackIdentity.usableId(raw) ?: return null
        return if (KUGOU_HASH_REGEX.matches(trimmed)) trimmed.uppercase() else null
    }

    @JvmStatic
    fun qqMid(raw: String?): String? {
        val trimmed = TrackIdentity.usableId(raw) ?: return null
        return if (QQ_MID_REGEX.matches(trimmed)) trimmed else null
    }

    @JvmStatic
    fun <T> lyricId(
        identity: TrackIdentity,
        catalog: LyricCatalog,
        validator: (String?) -> T?,
    ): T? {
        val companion = identity.catalogId
        if (companion != null && companion.catalog == catalog) {
            validator(companion.rawId)?.let { return it }
        }
        val prefix = catalog.name.lowercase() + ":"
        val stable = identity.stableId
        if (stable != null && stable.lowercase().startsWith(prefix)) {
            return validator(stable.substring(prefix.length))
        }
        return null
    }
}
