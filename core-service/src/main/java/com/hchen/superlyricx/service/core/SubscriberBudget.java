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

package com.hchen.superlyricx.service.core;

import android.os.IBinder;

import androidx.annotation.NonNull;

import java.util.HashMap;
import java.util.Map;

/**
 * Shared subscriber quota and slow-client eviction tracker for 3.x and 4.0 broadcasters.
 */
final class SubscriberBudget {
    static final long CALL_TIMEOUT_MS = 500L;
    static final int MAX_SUBSCRIBERS = 64;
    static final int MAX_PER_UID = 16;
    static final int MAX_CONSECUTIVE_TIMEOUTS = 3;

    enum Admission {
        OK,
        DUPLICATE,
        AT_GLOBAL_LIMIT,
        AT_UID_LIMIT,
    }

    private final Object lock = new Object();
    private final Map<IBinder, Integer> subscriberUids = new HashMap<>();
    private final Map<Integer, Integer> uidCounts = new HashMap<>();
    private final Map<IBinder, Integer> consecutiveTimeouts = new HashMap<>();

    @NonNull
    Admission admit(@NonNull IBinder subscriber, int uid) {
        synchronized (lock) {
            if (subscriberUids.containsKey(subscriber)) return Admission.DUPLICATE;
            if (subscriberUids.size() >= MAX_SUBSCRIBERS) return Admission.AT_GLOBAL_LIMIT;
            if (uidCounts.getOrDefault(uid, 0) >= MAX_PER_UID) return Admission.AT_UID_LIMIT;
            subscriberUids.put(subscriber, uid);
            uidCounts.merge(uid, 1, Integer::sum);
            return Admission.OK;
        }
    }

    boolean release(@NonNull IBinder subscriber) {
        synchronized (lock) {
            Integer uid = subscriberUids.remove(subscriber);
            if (uid == null) return false;
            uidCounts.computeIfPresent(uid, (k, count) -> count <= 1 ? null : count - 1);
            consecutiveTimeouts.remove(subscriber);
            return true;
        }
    }

    void recordSuccess(@NonNull IBinder subscriber) {
        synchronized (lock) {
            consecutiveTimeouts.remove(subscriber);
        }
    }

    int recordTimeout(@NonNull IBinder subscriber) {
        synchronized (lock) {
            if (!subscriberUids.containsKey(subscriber)) return 1;
            return consecutiveTimeouts.merge(subscriber, 1, Integer::sum);
        }
    }
}
