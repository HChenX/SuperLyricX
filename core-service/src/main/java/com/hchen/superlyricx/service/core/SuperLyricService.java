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

import android.os.Binder;
import android.os.RemoteException;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.hchen.superlyricapi.BuildConfig;
import com.hchen.superlyricapi.ISuperLyricManager;
import com.hchen.superlyricapi.ISuperLyricReceiver;
import com.hchen.superlyricapi.SuperLyricData;
import com.hchen.superlyricx.service.config.SlxLog;

import java.util.function.Supplier;

/**
 * Pure 3.x Binder facade (`super_lyric`): resolves caller identity, checks access, and forwards to {@link LyricRuntime}.
 */
@SuppressWarnings("deprecation") // 3.x Binder boundary: SuperLyricData is deprecated in 4.0
public final class SuperLyricService extends ISuperLyricManager.Stub {
    private static final String TAG = "SLX-ServiceV3";

    @NonNull
    private final LyricRuntime mCore;

    public SuperLyricService(@NonNull LyricRuntime core) {
        mCore = core;
    }

    @Override
    public void registerPublisher() throws RemoteException {
        if (!canUseLegacyBinder()) return;
        guard("registerPublisher", () -> {
            Caller caller = caller();
            mCore.registerPublisher(caller.pid, caller.packageName, caller.uid);
        });
    }

    @Override
    public void unregisterPublisher() throws RemoteException {
        if (!canUseLegacyBinder()) return;
        guard("unregisterPublisher", () -> {
            Caller caller = caller();
            mCore.unregisterPublisher(caller.pid, caller.packageName);
        });
    }

    @Override
    public boolean isPublisherRegistered() throws RemoteException {
        if (!canUseLegacyBinder()) return false;
        return guard("isPublisherRegistered", false, () -> {
            Caller caller = caller();
            return mCore.isPublisherRegistered(caller.pid, caller.packageName);
        });
    }

    @Override
    public void sendLyric(SuperLyricData data) throws RemoteException {
        if (!canUseLegacyBinder()) return;
        guard("sendLyric", () -> {
            Caller caller = caller();
            mCore.sendLyric(caller.pid, caller.packageName, caller.uid, data);
        });
    }

    @Override
    public void sendStop(SuperLyricData data) throws RemoteException {
        if (!canUseLegacyBinder()) return;
        guard("sendStop", () -> {
            Caller caller = caller();
            mCore.sendStop(caller.pid, caller.packageName, data);
        });
    }

    @Override
    public void setSystemPlayStateListenerEnabled(boolean enabled) throws RemoteException {
        if (!canUseLegacyBinder()) return;
        guard("setSystemPlayStateListenerEnabled", () -> {
            Caller caller = caller();
            mCore.setSystemPlayStateListenerEnabled(caller.pid, caller.packageName, enabled);
        });
    }

    @Override
    public void registerReceiver(ISuperLyricReceiver receiver) throws RemoteException {
        if (!canUseLegacyBinder() || receiver == null) return;
        guard("registerReceiver", () -> {
            Caller caller = caller();
            mCore.registerReceiver(receiver, caller.uid, caller.pid, caller.packageName);
        });
    }

    @Override
    public void unregisterReceiver(ISuperLyricReceiver receiver) throws RemoteException {
        if (!canUseLegacyBinder() || receiver == null) return;
        guard("unregisterReceiver", () -> {
            Caller caller = caller();
            mCore.unregisterReceiver(receiver, caller.pid, caller.packageName);
        });
    }

    @Override
    public boolean isReceiverRegistered(ISuperLyricReceiver receiver) throws RemoteException {
        if (!canUseLegacyBinder()) return false;
        return guard("isReceiverRegistered", false, () -> mCore.isReceiverRegistered(receiver));
    }

    @Nullable
    @Override
    public SuperLyricData getLatestLyric() throws RemoteException {
        if (!canUseLegacyBinder()) return null;
        return guard("getLatestLyric", null, () -> {
            Caller caller = caller();
            return mCore.latestLegacy(caller.packageName, caller.uid);
        });
    }

    @Override
    public int getServerApiVersion() throws RemoteException {
        return canUseLegacyBinder() ? BuildConfig.API_VERSION : 0;
    }

    private static void guard(@NonNull String op, @NonNull Runnable action) {
        try {
            action.run();
        } catch (Throwable t) {
            SlxLog.e(TAG, op + " failed", t);
        }
    }

    @Nullable
    private static <T> T guard(@NonNull String op, @Nullable T fallback, @NonNull Supplier<T> action) {
        try {
            return action.get();
        } catch (Throwable t) {
            SlxLog.e(TAG, op + " failed", t);
            return fallback;
        }
    }

    private Caller caller() {
        int pid = Binder.getCallingPid();
        return new Caller(pid, Binder.getCallingUid(), mCore.packageNameForPid(pid));
    }

    private static boolean canUseLegacyBinder() {
        return AccessPolicy.allowsLegacy(Binder.getCallingUid());
    }

    private record Caller(int pid, int uid, @NonNull String packageName) {
    }
}
