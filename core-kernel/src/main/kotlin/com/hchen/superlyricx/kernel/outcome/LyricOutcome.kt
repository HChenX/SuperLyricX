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
