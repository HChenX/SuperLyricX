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
