package com.hchen.superlyricx;

import static com.hchen.hooktool.config.HookConfig.LOG_D;
import static com.hchen.hooktool.config.HookConfig.LOG_E;
import static com.hchen.hooktool.config.HookConfig.LOG_I;
import static com.hchen.hooktool.config.HookConfig.LOG_W;

import android.content.SharedPreferences;

import androidx.annotation.NonNull;

import com.hchen.hooktool.config.HookConfig;
import com.hchen.hooktool.entry.ModuleData;
import com.hchen.hooktool.entry.ModuleEntrance;
import com.hchen.hooktool.util.prefs.PrefsTool;
import com.hchen.superlyricx.audio.AudioCapturePolicyHook;
import com.hchen.superlyricx.plugin.app.AppHookPluginLoader;
import com.hchen.superlyricx.service.config.SlxLog;
import com.hchen.superlyricx.service.config.SlxPrefs;
import com.hchen.superlyricx.service.core.SuperLyricSystemService;

import java.util.Set;

/**
 * LSPosed module entrance for SuperLyricX.
 *
 * Installs universal system_server services and optional generic Tier 2 Java audio capture
 * policy hooks without any app-specific reverse-engineering branches.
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
        SharedPreferences prefs = safeRemotePrefs();
        boolean hookBypassEnabled = prefs == null || prefs.getBoolean(SlxPrefs.KEY_HOOK_CAPTURE_BYPASS, true);
        if (hookBypassEnabled) {
            AudioCapturePolicyHook.INSTANCE.installInAppProcess(param.getApplicationInfo());
        } else {
            SlxLog.d(TAG, "Tier 2 audio capture hook disabled by config; skipping " + pkg);
        }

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
        return switch (index) {
            case 1 -> LOG_W;
            case 2 -> LOG_E;
            case 3 -> LOG_D;
            default -> LOG_I;
        };
    }

    private static SharedPreferences safeRemotePrefs() {
        try {
            return PrefsTool.prefs(SlxPrefs.PREFS_NAME);
        } catch (Throwable ignored) {
            return null;
        }
    }
}
