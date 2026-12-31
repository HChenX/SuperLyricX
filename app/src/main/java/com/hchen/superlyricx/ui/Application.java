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

package com.hchen.superlyricx.ui;

import static com.hchen.hooktool.config.HookConfig.LOG_D;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.hchen.hooktool.config.HookConfig;
import com.hchen.hooktool.log.AndroidLog;
import com.hchen.hooktool.util.prefs.PrefsTool;
import com.hchen.superlyricapi.SuperLyric;
import com.hchen.superlyricx.BuildConfig;
import com.hchen.superlyricx.service.config.SlxPrefs;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import io.github.libxposed.service.XposedService;
import io.github.libxposed.service.XposedServiceHelper;

public class Application extends android.app.Application implements XposedServiceHelper.OnServiceListener {
    private static final String TAG = "SuperLyricX";
    private static final Object PREFS_LOCK = new Object();

    private static volatile Context sAppContext;
    private static volatile XposedService sXposedService;
    private static volatile SharedPreferences sRemotePreferences;
    private static final List<Consumer<SharedPreferences>> LISTENERS = new CopyOnWriteArrayList<>();

    @Override
    public void onCreate() {
        super.onCreate();
        sAppContext = this;

        HookConfig.setLogTag(TAG);
        HookConfig.setPrefsName(SlxPrefs.PREFS_NAME);
        SharedPreferences local = PrefsTool.prefs(this, SlxPrefs.PREFS_NAME);
        int localLevel = local != null ? local.getInt(SlxPrefs.KEY_LOG_LEVEL, 0) : 0;
        HookConfig.setLogLevel(BuildConfig.DEBUG ? LOG_D : SlxPrefs.mapLogLevel(localLevel));

        XposedServiceHelper.registerListener(this);

        Thread probe = new Thread(() -> {
            if (!SuperLyric.isAvailable()) {
                AndroidLog.logW(TAG, "SuperLyricX service unavailable; enable module in LSPosed and reboot");
            }
        }, "SLX-AvailabilityProbe");
        probe.setDaemon(true);
        probe.start();
    }

    @NonNull
    public static Context getAppContext() {
        Context ctx = sAppContext;
        if (ctx == null) throw new IllegalStateException("Application.onCreate has not run yet");
        return ctx;
    }

    @Nullable
    public static SharedPreferences getRemotePreferences() {
        return sRemotePreferences;
    }

    @Nullable
    public static XposedService getXposedService() {
        return sXposedService;
    }

    public static void addPrefsReadyListener(@NonNull Consumer<SharedPreferences> listener) {
        SharedPreferences remote;
        synchronized (PREFS_LOCK) {
            LISTENERS.add(listener);
            remote = sRemotePreferences;
        }
        if (remote != null) listener.accept(remote);
    }

    public static void removePrefsReadyListener(@NonNull Consumer<SharedPreferences> listener) {
        LISTENERS.remove(listener);
    }

    @Override
    public void onServiceBind(@NonNull XposedService service) {
        try {
            SharedPreferences remote = service.getRemotePreferences(SlxPrefs.PREFS_NAME);
            List<Consumer<SharedPreferences>> snapshot;
            synchronized (PREFS_LOCK) {
                sXposedService = service;
                sRemotePreferences = remote;
                snapshot = List.copyOf(LISTENERS);
            }
            SharedPreferences local = PrefsTool.prefs(this, SlxPrefs.PREFS_NAME);
            if (local != null && remote != null) {
                local.edit()
                    .putInt(SlxPrefs.KEY_LOG_LEVEL, remote.getInt(SlxPrefs.KEY_LOG_LEVEL, 0))
                    .putBoolean(SlxPrefs.KEY_PRIVILEGED_CAPTURE, remote.getBoolean(SlxPrefs.KEY_PRIVILEGED_CAPTURE, true))
                    .putBoolean(SlxPrefs.KEY_HOOK_CAPTURE_BYPASS, remote.getBoolean(SlxPrefs.KEY_HOOK_CAPTURE_BYPASS, true))
                    .putString(SlxPrefs.KEY_RECOGNITION_MODE, remote.getString(SlxPrefs.KEY_RECOGNITION_MODE, "DUAL"))
                    .putString(SlxPrefs.KEY_AUDD_API_KEY, remote.getString(SlxPrefs.KEY_AUDD_API_KEY, ""))
                    .putBoolean(SlxPrefs.KEY_OFFSET_CALIBRATION, remote.getBoolean(SlxPrefs.KEY_OFFSET_CALIBRATION, true))
                    .putString(SlxPrefs.KEY_BLACKLISTED_PACKAGES, remote.getString(SlxPrefs.KEY_BLACKLISTED_PACKAGES, ""))
                    .apply();
            }
            for (Consumer<SharedPreferences> l : snapshot) {
                try {
                    l.accept(remote);
                } catch (Throwable t) {
                    Log.w(TAG, "Prefs listener failed", t);
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "Failed to bind XposedService", t);
        }
    }

    @Override
    public void onServiceDied(@NonNull XposedService service) {
        synchronized (PREFS_LOCK) {
            if (sXposedService != service) return;
            sXposedService = null;
            sRemotePreferences = null;
        }
    }
}
