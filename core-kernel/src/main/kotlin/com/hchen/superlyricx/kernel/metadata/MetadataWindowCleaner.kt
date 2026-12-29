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

package com.hchen.superlyricx.kernel.metadata

import com.hchen.superlyricx.kernel.identity.TrackIdentity
import kotlin.math.abs

/**
 * Raw system-level media metadata snapshot collected from MediaSession + Notification + artHash.
 */
data class MediaSnapshot(
    val packageName: String,
    val mediaId: String? = null,
    val title: String? = null,
    val displayTitle: String? = null,
    val displaySubtitle: String? = null,
    val artist: String? = null,
    val albumArtist: String? = null,
    val album: String? = null,
    val durationMs: Long = 0L,
    val positionMs: Long = -1L,
    val artHash: Long = 0L,
    val notifTitle: String? = null,
    val notifText: String? = null,
    val notifSubText: String? = null,
    val timestampMs: Long = 0L,
)

enum class MetadataConfidence {
    /** Metadata is clean and consistent; safe for fast-path online lyric fetch. */
    HIGH,

    /** Metadata is incomplete or ambiguous; audio fingerprinting recommended. */
    LOW,

    /** Title is actively overwritten by Bluetooth/car lyrics; trigger audio fingerprinting. */
    POLLUTED,
}

data class CleanedMetadata(
    val packageName: String,
    val identity: TrackIdentity,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val confidence: MetadataConfidence,
    val trackChanged: Boolean,
    val pollutionDetected: Boolean,
    val titleChangeCount: Int,
)

/**
 * Deterministic time-window state machine countering Bluetooth/car lyric pollution.
 *
 * Rules:
 * 1. Track change: duration shift > 2s, artHash Hamming distance > 10, album change,
 *    usable mediaId change, or significant position reset (e.g. >15s back to <5s).
 * 2. Pollution detection: within the same track (stable duration or artHash), if normalized
 *    title mutates >= 2 times within [POLLUTION_WINDOW_MS], mark session POLLUTED.
 * 3. Restoration priority:
 *    (a) First-frame snapshot captured at track switch (often before lyric ticker overwrites title)
 *    (b) Unpolluted Notification fields / alternate MediaMetadata keys
 *    (c) Lightweight regex cleaning (splitting `"Title - Artist"`, stripping file extensions/track numbers)
 */
class MetadataWindowCleaner {

    private class SessionState {
        var lastSnapshot: MediaSnapshot? = null
        var firstFrameRawTitle: String = ""
        var firstFrameTitle: String = ""
        var firstFrameArtist: String = ""
        var firstFrameAlbum: String = ""
        var stableNotifTitle: String = ""
        var stableNotifArtist: String = ""
        var trackDurationMs: Long = 0L
        var trackArtHash: Long = 0L
        var trackMediaId: String? = null
        var trackAlbumNorm: String = ""
        var lastRawTitleNorm: String = ""
        var lastPositionMs: Long = -1L
        var titleMutationTimestamps = ArrayDeque<Long>()
        var polluted: Boolean = false
        var trackEpoch: Long = 0L
    }

    private val sessions = HashMap<String, SessionState>()

    @Synchronized
    fun reset(packageName: String) {
        sessions.remove(packageName)
    }

    @Synchronized
    fun clearAll() {
        sessions.clear()
    }

    @Synchronized
    fun onSnapshot(snapshot: MediaSnapshot): CleanedMetadata {
        val state = sessions.getOrPut(snapshot.packageName) { SessionState() }
        val isTrackChange = detectTrackChange(state, snapshot)

        val rawTitle = snapshot.title?.trim().orEmpty()
        val rawTitleNorm = TrackIdentity.normalizeTitle(rawTitle)

        if (isTrackChange) {
            state.trackEpoch++
            state.polluted = false
            state.titleMutationTimestamps.clear()
            state.trackDurationMs = snapshot.durationMs.coerceAtLeast(0L)
            state.trackArtHash = snapshot.artHash
            state.trackMediaId = TrackIdentity.usableId(snapshot.mediaId)
            val cleanedAlbum = cleanField(snapshot.album)
            state.trackAlbumNorm = TrackIdentity.normalizeTitle(cleanedAlbum)
            state.lastRawTitleNorm = rawTitleNorm
            state.lastPositionMs = snapshot.positionMs

            val initial = extractInitialFields(snapshot)
            state.firstFrameRawTitle = cleanField(firstNonBlank(snapshot.title, snapshot.displayTitle))
            state.firstFrameTitle = initial.title
            state.firstFrameArtist = initial.artist
            state.firstFrameAlbum = initial.album
            state.stableNotifTitle = cleanField(snapshot.notifTitle)
            state.stableNotifArtist = cleanField(snapshot.notifText)
        } else {
            // Update stable anchors if they arrived slightly after the initial track switch frame.
            if (state.trackDurationMs <= 0L && snapshot.durationMs > 0L) {
                state.trackDurationMs = snapshot.durationMs
            }
            if (state.trackArtHash == 0L && snapshot.artHash != 0L) {
                state.trackArtHash = snapshot.artHash
            }
            if (state.trackMediaId == null) {
                state.trackMediaId = TrackIdentity.usableId(snapshot.mediaId)
            }
            if (state.trackAlbumNorm.isEmpty()) {
                val album = cleanField(snapshot.album)
                if (album.isNotEmpty()) {
                    state.trackAlbumNorm = TrackIdentity.normalizeTitle(album)
                    if (state.firstFrameAlbum.isEmpty()) state.firstFrameAlbum = album
                }
            }

            // Detect title mutation while track anchors remain stable.
            val anchorsStable = isSameTrackAnchors(state, snapshot)
            if (rawTitleNorm.isNotEmpty() && state.lastRawTitleNorm.isNotEmpty() && rawTitleNorm != state.lastRawTitleNorm) {
                if (anchorsStable) {
                    val ts = snapshot.timestampMs
                    state.titleMutationTimestamps.addLast(ts)
                    pruneWindow(state.titleMutationTimestamps, ts)
                    if (state.titleMutationTimestamps.size >= POLLUTION_MUTATION_THRESHOLD) {
                        state.polluted = true
                    }
                }
                state.lastRawTitleNorm = rawTitleNorm
            } else if (state.lastRawTitleNorm.isEmpty() && rawTitleNorm.isNotEmpty()) {
                state.lastRawTitleNorm = rawTitleNorm
            }

            // Track notification stability: if notification title did not mutate along with raw title,
            // it is a clean fallback source.
            val notifTitle = cleanField(snapshot.notifTitle)
            if (notifTitle.isNotEmpty() && state.stableNotifTitle.isEmpty()) {
                state.stableNotifTitle = notifTitle
            }
            val notifArtist = cleanField(snapshot.notifText)
            if (notifArtist.isNotEmpty() && state.stableNotifArtist.isEmpty()) {
                state.stableNotifArtist = notifArtist
            }
            if (snapshot.positionMs >= 0L) {
                state.lastPositionMs = snapshot.positionMs
            }
        }

        state.lastSnapshot = snapshot

        val resolved = resolveFields(state, snapshot)
        val duration = if (snapshot.durationMs > 0L) snapshot.durationMs else state.trackDurationMs
        val stableId = TrackIdentity.stableId(snapshot.packageName, state.trackMediaId ?: snapshot.mediaId)

        val confidence = when {
            state.polluted -> MetadataConfidence.POLLUTED
            resolved.title.isBlank() -> MetadataConfidence.LOW
            resolved.artist.isBlank() && duration <= 0L -> MetadataConfidence.LOW
            looksLikeLyricLine(resolved.title) -> MetadataConfidence.LOW
            else -> MetadataConfidence.HIGH
        }

        val identity = TrackIdentity(
            source = snapshot.packageName,
            stableId = stableId,
            title = resolved.title,
            artist = resolved.artist,
            durationMs = duration,
        )

        return CleanedMetadata(
            packageName = snapshot.packageName,
            identity = identity,
            title = resolved.title,
            artist = resolved.artist,
            album = resolved.album,
            durationMs = duration,
            confidence = confidence,
            trackChanged = isTrackChange,
            pollutionDetected = state.polluted,
            titleChangeCount = state.titleMutationTimestamps.size,
        )
    }

    private fun detectTrackChange(state: SessionState, snapshot: MediaSnapshot): Boolean {
        val prev = state.lastSnapshot ?: return true

        val prevId = state.trackMediaId
        val nextId = TrackIdentity.usableId(snapshot.mediaId)
        if (prevId != null && nextId != null && prevId != nextId) return true

        val prevDur = state.trackDurationMs
        val nextDur = snapshot.durationMs
        if (prevDur > 0L && nextDur > 0L && abs(prevDur - nextDur) > DURATION_CHANGE_THRESHOLD_MS) {
            return true
        }

        if (ArtHash.isDifferentArtwork(state.trackArtHash, snapshot.artHash)) {
            return true
        }

        val nextAlbumNorm = TrackIdentity.normalizeTitle(cleanField(snapshot.album))
        if (state.trackAlbumNorm.isNotEmpty() && nextAlbumNorm.isNotEmpty() && state.trackAlbumNorm != nextAlbumNorm) {
            return true
        }

        // Large backward position jump (e.g. >15s back to <5s) with a title change indicates track restart/switch
        // if no stable anchor contradicts it, or if artist also changed.
        if (state.lastPositionMs >= POSITION_JUMP_FROM_MS &&
            snapshot.positionMs in 0L..POSITION_JUMP_TO_MS
        ) {
            val prevArtist = TrackIdentity.normalizeTitle(cleanField(prev.artist))
            val nextArtist = TrackIdentity.normalizeTitle(cleanField(snapshot.artist))
            if (prevArtist.isNotEmpty() && nextArtist.isNotEmpty() && prevArtist != nextArtist) {
                return true
            }
        }

        // When no duration/artHash/album anchor exists at all, artist change signals track change.
        if (prevDur <= 0L && state.trackArtHash == 0L && state.trackAlbumNorm.isEmpty()) {
            val prevArtist = TrackIdentity.normalizeTitle(cleanField(prev.artist))
            val nextArtist = TrackIdentity.normalizeTitle(cleanField(snapshot.artist))
            if (prevArtist.isNotEmpty() && nextArtist.isNotEmpty() && prevArtist != nextArtist) {
                return true
            }
        }

        return false
    }

    private fun isSameTrackAnchors(state: SessionState, snapshot: MediaSnapshot): Boolean {
        val durMatch = state.trackDurationMs > 0L && snapshot.durationMs > 0L &&
            abs(state.trackDurationMs - snapshot.durationMs) <= DURATION_CHANGE_THRESHOLD_MS
        val artMatch = ArtHash.isSameArtwork(state.trackArtHash, snapshot.artHash)
        val albumMatch = state.trackAlbumNorm.isNotEmpty() &&
            state.trackAlbumNorm == TrackIdentity.normalizeTitle(cleanField(snapshot.album))
        val idMatch = state.trackMediaId != null &&
            state.trackMediaId == TrackIdentity.usableId(snapshot.mediaId)
        return durMatch || artMatch || albumMatch || idMatch
    }

    private fun pruneWindow(timestamps: ArrayDeque<Long>, nowMs: Long) {
        if (nowMs <= 0L) return
        while (timestamps.isNotEmpty() && nowMs - timestamps.first() > POLLUTION_WINDOW_MS) {
            timestamps.removeFirst()
        }
    }

    private data class ResolvedFields(
        val title: String,
        val artist: String,
        val album: String,
    )

    private fun extractInitialFields(snapshot: MediaSnapshot): ResolvedFields {
        val rawTitle = firstNonBlank(snapshot.title, snapshot.displayTitle, snapshot.notifTitle)
        val rawArtist = firstNonBlank(
            snapshot.artist,
            snapshot.albumArtist,
            snapshot.displaySubtitle,
            snapshot.notifText,
        )
        val album = cleanField(firstNonBlank(snapshot.album, snapshot.notifSubText))
        return splitAndClean(rawTitle, rawArtist, album)
    }

    private fun resolveFields(state: SessionState, snapshot: MediaSnapshot): ResolvedFields {
        val album = firstNonBlank(
            cleanField(snapshot.album),
            state.firstFrameAlbum,
            cleanField(snapshot.notifSubText),
        )

        if (!state.polluted) {
            val rawTitle = firstNonBlank(snapshot.title, snapshot.displayTitle, snapshot.notifTitle)
            val rawArtist = firstNonBlank(
                snapshot.artist,
                snapshot.albumArtist,
                snapshot.displaySubtitle,
                snapshot.notifText,
            )
            return splitAndClean(rawTitle, rawArtist, album)
        }

        // Polluted restoration priority:
        // 1. First-frame snapshot title (unless it already looks like a lyric line)
        // 2. Notification title that stayed distinct from the mutating MediaMetadata title
        // 3. DisplayTitle if distinct from mutating title
        val currentRawNorm = TrackIdentity.normalizeTitle(snapshot.title.orEmpty())
        val firstFrameLooksPolluted = looksLikeLyricLine(state.firstFrameRawTitle) || looksLikeLyricLine(state.firstFrameTitle)
        val restoredTitle = when {
            state.firstFrameTitle.isNotEmpty() &&
                !firstFrameLooksPolluted &&
                TrackIdentity.normalizeTitle(state.firstFrameTitle) != currentRawNorm ->
                state.firstFrameTitle

            state.stableNotifTitle.isNotEmpty() &&
                TrackIdentity.normalizeTitle(state.stableNotifTitle) != currentRawNorm &&
                !looksLikeLyricLine(state.stableNotifTitle) ->
                state.stableNotifTitle

            cleanField(snapshot.displayTitle).let {
                it.isNotEmpty() && TrackIdentity.normalizeTitle(it) != currentRawNorm
            } -> cleanField(snapshot.displayTitle)

            state.firstFrameTitle.isNotEmpty() -> state.firstFrameTitle
            else -> cleanField(snapshot.title)
        }

        val restoredArtist = firstNonBlank(
            state.firstFrameArtist,
            cleanField(snapshot.artist),
            cleanField(snapshot.albumArtist),
            state.stableNotifArtist,
            cleanField(snapshot.displaySubtitle),
        )

        // Mid-song Bluetooth lyric fallback: when even frame 0 was already a lyric/credit line
        // and notification/displayTitle did not preserve the title, many players put
        // "Artist - Title" into the artist field while streaming lyrics in title.
        if (firstFrameLooksPolluted &&
            (restoredTitle == state.firstFrameTitle || looksLikeLyricLine(restoredTitle))
        ) {
            val rawArtistField = cleanField(snapshot.artist)
            val splitMatch = TITLE_ARTIST_SPLIT.find(rawArtistField)
            if (splitMatch != null) {
                val leftArtist = splitMatch.groupValues[1].trim()
                val rightTitle = cleanTitleNoise(splitMatch.groupValues[2].trim())
                if (leftArtist.isNotEmpty() && rightTitle.isNotEmpty() && !looksLikeLyricLine(rightTitle)) {
                    return ResolvedFields(title = rightTitle, artist = leftArtist, album = album)
                }
            }
        }

        return splitAndClean(restoredTitle, restoredArtist, album)
    }

    private fun splitAndClean(rawTitle: String, rawArtist: String, album: String): ResolvedFields {
        var title = cleanTitleNoise(rawTitle)
        var artist = cleanField(rawArtist)

        if (artist.isEmpty() && title.isNotEmpty()) {
            val splitMatch = TITLE_ARTIST_SPLIT.find(title)
            if (splitMatch != null) {
                val left = splitMatch.groupValues[1].trim()
                val right = splitMatch.groupValues[2].trim()
                if (left.isNotEmpty() && right.isNotEmpty()) {
                    title = left
                    artist = right
                }
            }
        }

        return ResolvedFields(title = title, artist = artist, album = album)
    }

    private fun cleanTitleNoise(raw: String): String {
        var value = cleanField(raw)
        if (value.isEmpty()) return ""
        value = FILE_EXT_REGEX.replace(value, "")
        value = TRACK_PREFIX_REGEX.replace(value, "")
        value = LYRIC_PREFIX_NOISE.replace(value, "")
        return value.trim()
    }

    private fun cleanField(raw: String?): String =
        raw?.replace('\n', ' ')?.replace('\r', ' ')?.trim().orEmpty()

    private fun firstNonBlank(vararg values: String?): String {
        for (v in values) {
            val cleaned = cleanField(v)
            if (cleaned.isNotEmpty()) return cleaned
        }
        return ""
    }

    private fun looksLikeLyricLine(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        if (trimmed.startsWith("♪") || trimmed.startsWith("♫") || trimmed.startsWith("🎵") || trimmed.startsWith("🎶")) {
            return true
        }
        if (CREDIT_LINE_REGEX.containsMatchIn(trimmed)) return true
        // Strip parenthetical modifiers like "(Mr. Collipark Remix)" or "(feat. ...)" so normal
        // long song titles are not mistaken for lyric sentences.
        val base = PARENTHETICAL_REGEX.replace(trimmed, " ").replace(MULTI_SPACE_REGEX, " ").trim()
        if (base.length >= 24 && (base.contains('，') || base.contains('。') || base.contains('！'))) {
            return true
        }
        if (base.length >= 48 && base.count { it == ' ' } >= 7) {
            return true
        }
        return false
    }

    companion object {
        const val DURATION_CHANGE_THRESHOLD_MS = 2_000L
        const val POLLUTION_WINDOW_MS = 30_000L
        const val POLLUTION_MUTATION_THRESHOLD = 2
        const val POSITION_JUMP_FROM_MS = 15_000L
        const val POSITION_JUMP_TO_MS = 5_000L

        private val FILE_EXT_REGEX = Regex("""\.(mp3|flac|wav|m4a|aac|ogg|ape|opus)$""", RegexOption.IGNORE_CASE)
        private val TRACK_PREFIX_REGEX = Regex("""^\s*(?:track\s*)?\d{1,3}\s*[-._]\s*""", RegexOption.IGNORE_CASE)
        private val LYRIC_PREFIX_NOISE = Regex("""^\s*[♪♫🎵🎶]+\s*""")
        private val TITLE_ARTIST_SPLIT = Regex("""^(.+?)\s+[-–—]\s+(.+?)$""")
        private val PARENTHETICAL_REGEX = Regex("""[\(\[（【][^)\]}）】]*[\)\]）】]""")
        private val MULTI_SPACE_REGEX = Regex("""\s+""")
        private val CREDIT_LINE_REGEX = Regex("""^\s*(?:词|曲|作词|作曲|编曲|混音|制作|母带|和音|录音|监制|原唱|翻唱)(?:\s*/\s*\S+)?\s*[:：]""")
    }
}
