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

package com.hchen.superlyricx.service.utils;

import androidx.annotation.Nullable;

public final class PublishGuard {
    public static final long DURATION_TOLERANCE_MS = 2_000L;

    private PublishGuard() {
    }

    public static boolean matches(@Nullable String title, long durationMs,
                                  @Nullable String sessionTitle, long sessionDuration) {
        if (!isBlank(title) && !isBlank(sessionTitle)
            && !title.trim().equals(sessionTitle.trim())) {
            return false;
        }
        if (durationMs > 0L && sessionDuration > 0L
            && Math.abs(durationMs - sessionDuration) > DURATION_TOLERANCE_MS) {
            return false;
        }
        return true;
    }

    private static boolean isBlank(@Nullable String text) {
        return text == null || text.trim().isEmpty();
    }
}
