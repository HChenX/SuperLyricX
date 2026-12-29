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

package com.hchen.superlyricx.kernel.orchestrate

/**
 * Evidence counter paired with [StopGate] to prevent a racing stop confirmation
 * from clearing content published after confirmation fired.
 */
class StopEvidence {
    private val lock = Any()
    private var evidence = 0L
    private var armedAt = 0L

    fun record() {
        synchronized(lock) { evidence++ }
    }

    fun snapshot() {
        synchronized(lock) { armedAt = evidence }
    }

    fun isStillValid(): Boolean = synchronized(lock) { evidence == armedAt }

    fun confirmIfStillValid(action: () -> Unit): Boolean = synchronized(lock) {
        if (evidence != armedAt) return@synchronized false
        action()
        true
    }
}
