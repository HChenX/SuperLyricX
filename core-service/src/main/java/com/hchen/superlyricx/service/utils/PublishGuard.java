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
