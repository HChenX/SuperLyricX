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

package com.hchen.superlyricx.kernel.identity

import com.hchen.superlyricx.kernel.catalog.CatalogId
import kotlin.math.abs

/**
 * Track identity distinguishing stable fields from companion catalog metadata.
 *
 * Equality and [matches] use only the five core fields; [catalogId] is companion data.
 * Placeholder IDs (`0`, `-1`, `null`, `unknown`, `none`) are filtered out via [usableId].
 */
data class TrackIdentity @JvmOverloads constructor(
    val source: String,
    val stableId: String?,
    val title: String = "",
    val artist: String = "",
    val durationMs: Long = 0L,
    val catalogId: CatalogId? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is TrackIdentity) return false
        return source == other.source &&
            stableId == other.stableId &&
            title == other.title &&
            artist == other.artist &&
            durationMs == other.durationMs
    }

    override fun hashCode(): Int {
        var result = source.hashCode()
        result = 31 * result + (stableId?.hashCode() ?: 0)
        result = 31 * result + title.hashCode()
        result = 31 * result + artist.hashCode()
        result = 31 * result + durationMs.hashCode()
        return result
    }

    fun matches(other: TrackIdentity?): Boolean {
        if (other == null) return false
        if (this === other || this == other) return true

        val thisId = normalizeStableId(stableId)
        val otherId = normalizeStableId(other.stableId)
        if (thisId != null && otherId != null) {
            return thisId == otherId
        }

        val thisTitle = normalizeTitle(title)
        if (thisTitle.isEmpty()) return false
        if (thisTitle != normalizeTitle(other.title)) return false
        if (!artistCompatible(artist, other.artist)) return false

        return durationCompatible(durationMs, other.durationMs)
    }

    val hasStableId: Boolean get() = normalizeStableId(stableId) != null

    companion object {
        const val DURATION_TOLERANCE_MS = 1_000L

        private val PLACEHOLDER_IDS = setOf("0", "-1", "null", "unknown", "none")
        private val NAMESPACE_PREFIX = Regex("""^[a-zA-Z][a-zA-Z0-9_-]{0,15}:""")
        private val BRACKETED = Regex("""[(\[（【][^)\]）】]*[)\]）】]""")
        private val IGNORED_CHARS = Regex("""[\s\-_·・.,!?，。！？、:：;；'"“”‘’~～]+""")

        @JvmStatic
        fun stableId(namespace: String, rawId: String?): String? {
            val trimmed = usableId(rawId) ?: return null
            return "$namespace:$trimmed"
        }

        @JvmStatic
        fun usableId(raw: String?): String? =
            raw?.trim()?.takeIf { it.isNotEmpty() && it.lowercase() !in PLACEHOLDER_IDS }

        @JvmStatic
        fun normalizeStableId(id: String?): String? {
            val trimmed = id?.trim().orEmpty()
            if (trimmed.isEmpty()) return null
            val stripped = NAMESPACE_PREFIX.replaceFirst(trimmed, "")
            return usableId(stripped)
        }

        @JvmStatic
        fun normalizeTitle(title: String): String =
            IGNORED_CHARS.replace(BRACKETED.replace(title.lowercase(), ""), "").trim()

        @JvmStatic
        fun artistCompatible(left: String, right: String): Boolean {
            val a = IGNORED_CHARS.replace(left.lowercase(), "")
            val b = IGNORED_CHARS.replace(right.lowercase(), "")
            if (a.isEmpty() || b.isEmpty()) return true
            return a.contains(b) || b.contains(a)
        }

        @JvmStatic
        fun durationCompatible(left: Long, right: Long): Boolean {
            if (left <= 0L || right <= 0L) return true
            return abs(left - right) <= DURATION_TOLERANCE_MS
        }
    }
}
