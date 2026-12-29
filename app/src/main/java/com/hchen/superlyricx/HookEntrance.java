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

package com.hchen.superlyricx;

import static com.hchen.hooktool.config.HookConfig.LOG_D;

import android.content.SharedPreferences;

import androidx.annotation.NonNull;

import com.hchen.hooktool.config.HookConfig;
import com.hchen.hooktool.entry.ModuleData;
import com.hchen.hooktool.entry.ModuleEntrance;
import com.hchen.hooktool.util.prefs.PrefsTool;
import com.hchen.superlyricx.plugin.app.AppHookPluginLoader;
import com.hchen.superlyricx.service.config.SlxPrefs;
import com.hchen.superlyricx.service.core.SuperLyricSystemService;

import java.util.Set;

/**
 * LSPosed module entrance for SuperLyricX.
 *
 * Core module hooks live exclusively in `system_server` (`system` scope).
 * Third-party music app processes are entered strictly on demand when the user installs and
 * enables an `APP_HOOK` / `HYBRID` `.slxp` plugin targeting that package.
 */
public final class HookEntrance extends ModuleEntrance {
    private static final String TAG = "SuperLyricX";

    @Override
    public void loadConfig() {
        HookConfig.setLogTag(TAG);
        HookConfig.setPrefsName(SlxPrefs.PREFS_NAME);
        int level = BuildConfig.DEBUG ? LOG_D : readRemoteLogLevel();
        HookConfig.setLogLevel(level);
        HookConfig.setHookSuccessLogEnabled(BuildConfig.DEBUG || level == LOG_D);
    }

    @NonNull
    @Override
    public Set<String> skipPackages() {
        return Set.of(
            "com.miui.contentcatcher",
            "com.android.providers.settings",
            "com.android.server.telecom",
            "com.google.android.webview"
        );
    }

    @Override
    public void handleSystemServerStarting(@NonNull SystemServerStartingParam param) {
        super.handleSystemServerStarting(param);
        ModuleData.setClassLoader(param.getClassLoader());
        new SuperLyricSystemService(BuildConfig.DEBUG).install(param);
    }

    @Override
    public void handlePackageReady(@NonNull PackageReadyParam param) {
        super.handlePackageReady(param);
        String pkg = param.getPackageName();
        if ("android".equals(pkg) || BuildConfig.APPLICATION_ID.equals(pkg)) return;

        ModuleData.setClassLoader(param.getClassLoader());
        ClassLoader hostCl = HookEntrance.class.getClassLoader();
        if (hostCl != null && param.getApplicationInfo() != null) {
            AppHookPluginLoader.loadForPackage(
                this,
                pkg,
                param.getApplicationInfo().processName != null ? param.getApplicationInfo().processName : pkg,
                param.getClassLoader(),
                param.getApplicationInfo(),
                hostCl,
                BuildConfig.VERSION_CODE
            );
        }
    }

    @Override
    public boolean isHotReloadingAllowed(@NonNull String packageName) {
        return false;
    }

    private static int readRemoteLogLevel() {
        SharedPreferences prefs = safeRemotePrefs();
        int idx = prefs != null ? prefs.getInt(SlxPrefs.KEY_LOG_LEVEL, 0) : 0;
        return mapLogLevel(idx);
    }

    public static int mapLogLevel(int index) {
        return SlxPrefs.mapLogLevel(index);
    }

    private static SharedPreferences safeRemotePrefs() {
        try {
            return PrefsTool.prefs(SlxPrefs.PREFS_NAME);
        } catch (Throwable ignored) {
            return null;
        }
    }
}
