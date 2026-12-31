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
import android.os.Parcel;
import android.os.RemoteException;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.hchen.superlyricx.service.config.SlxPrefs;

import java.util.function.Consumer;

/**
 * Module-private Binder (`super_lyric.x.status`) exposed only to `com.hchen.superlyricx`
 * so the Home UI can query live engine status and trigger cache clearing without extending
 * the public SuperLyricApi 3.x/4.0 AIDL surface.
 */
public final class SuperLyricXStatusService extends Binder {
    @NonNull
    private final LyricRuntime mRuntime;
    @NonNull
    private final Consumer<String> mReloadConfig;

    public SuperLyricXStatusService(@NonNull LyricRuntime runtime, @NonNull Consumer<String> reloadConfig) {
        mRuntime = runtime;
        mReloadConfig = reloadConfig;
    }

    @Override
    protected boolean onTransact(int code, @NonNull Parcel data, @Nullable Parcel reply, int flags)
        throws RemoteException {
        if (!AccessPolicy.isModuleUid(Binder.getCallingUid())) {
            return false;
        }
        return switch (code) {
            case SlxPrefs.TX_GET_STATUS_JSON -> {
                if (reply != null) {
                    reply.writeNoException();
                    reply.writeString(mRuntime.currentEngineStatus().toJson());
                }
                yield true;
            }
            case SlxPrefs.TX_CLEAR_CACHE -> {
                boolean ok = mRuntime.clearCaches();
                if (reply != null) {
                    reply.writeNoException();
                    reply.writeInt(ok ? 1 : 0);
                }
                yield true;
            }
            case SlxPrefs.TX_RELOAD_CONFIG -> {
                String configJson = data.dataAvail() > 0 ? data.readString() : null;
                mReloadConfig.accept(configJson);
                if (reply != null) {
                    reply.writeNoException();
                }
                yield true;
            }
            case SlxPrefs.TX_RELOAD_PLUGINS -> {
                String registryJson = data.dataAvail() > 0 ? data.readString() : null;
                mRuntime.reloadPlugins(registryJson);
                if (reply != null) {
                    reply.writeNoException();
                }
                yield true;
            }
            case SlxPrefs.TX_GET_PLUGIN_RUNTIME_STATES -> {
                if (reply != null) {
                    reply.writeNoException();
                    reply.writeString(mRuntime.getPluginRuntimeStatesJson());
                }
                yield true;
            }
            default -> super.onTransact(code, data, reply, flags);
        };
    }
}
