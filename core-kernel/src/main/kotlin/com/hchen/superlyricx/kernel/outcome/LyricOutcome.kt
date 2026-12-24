package com.hchen.superlyricx.kernel.outcome

import com.hchen.superlyricx.kernel.model.LyricDoc

/**
 * Strict semantic contract for lyric resolution.
 *
 * Only [NoLyrics] authorizes displaying an instrumental placeholder.
 * Search misses, network timeouts, decrypt failures, or zero parsed lines
 * MUST return [TransientFailure] or [Unsupported], never [NoLyrics].
 */
sealed interface LyricOutcome {
    data class Success(val doc: LyricDoc) : LyricOutcome
    data class NoLyrics(val reason: String) : LyricOutcome
    data class Unsupported(val source: String) : LyricOutcome
    data class TransientFailure(val cause: Throwable? = null) : LyricOutcome
}
