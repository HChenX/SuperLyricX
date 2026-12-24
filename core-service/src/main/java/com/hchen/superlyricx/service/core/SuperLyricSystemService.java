package com.hchen.superlyricx.service.core;

import android.app.Notification;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.os.Bundle;
import android.util.ArrayMap;

import androidx.annotation.NonNull;

import com.hchen.hooktool.hook.AbsHook;
import com.hchen.hooktool.hook.Hook;
import com.hchen.hooktool.reflect.Reflect;
import com.hchen.hooktool.util.prefs.PrefsTool;
import com.hchen.superlyricx.network.recognition.RecognitionEngineMode;
import com.hchen.superlyricx.service.config.EngineSettings;
import com.hchen.superlyricx.service.config.SlxLog;
import com.hchen.superlyricx.service.config.SlxPrefs;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;

import io.github.libxposed.api.XposedModuleInterface;

/**
 * Installs system_server hooks for SuperLyricX:
 * - AMS systemReady -> initializes {@link LyricRuntime}, {@link SystemPlayStateListener}, and dual Binder facades.
 * - AMS attachApplicationLocked + getCommonServicesLocked -> exposes `super_lyric` (3.x), `super_lyric.v4` (4.0),
 *   and module-only `super_lyric.x.status`.
 * - AMS appDiedLocked -> cleans up active playback / publishers on process death.
 * - NotificationManagerService enqueueNotificationInternal -> passively collects media notification extras.
 */
public final class SuperLyricSystemService {
    private static final String TAG = "SLX-SystemService";

    private static volatile LyricRuntime sRuntime;
    private static volatile SuperLyricService sLegacyService;
    private static volatile SuperLyricV4Service sV4Service;
    private static volatile SuperLyricXStatusService sStatusService;
    private static volatile EngineSettings sCachedSettings = new EngineSettings();

    private static final ThreadLocal<Integer> sBindUid = new ThreadLocal<>();

    public void install(@NonNull XposedModuleInterface.SystemServerStartingParam param) {
        ClassLoader cl = param.getClassLoader();
        hookSystemReady(cl);
        hookAttachApplicationLocked(cl);
        hookCommonServices(cl);
        hookAppDiedLocked(cl);
        hookNotificationEnqueue(cl);
    }

    private void hookSystemReady(@NonNull ClassLoader cl) {
        Hook.hookAllMethod(
            "com.android.server.am.ActivityManagerService",
            cl,
            "systemReady",
            new AbsHook() {
                @Override
                public void after() {
                    Context context = (Context) Reflect.getObjectFieldIfExists(getThisObject(), "mContext");
                    if (context != null) {
                        AccessPolicy.initialize(context);
                    }
                    if (sRuntime == null && context != null) {
                        reloadSettings();
                        sRuntime = new LyricRuntime(getThisObject(), context);
                        sRuntime.setSettingsSupplier(() -> sCachedSettings);
                        sLegacyService = new SuperLyricService(sRuntime);
                        sV4Service = new SuperLyricV4Service(sRuntime);
                        sStatusService = new SuperLyricXStatusService(sRuntime, SuperLyricSystemService::reloadSettings);

                        SystemPlayStateListener listener = new SystemPlayStateListener(context, sRuntime);
                        sRuntime.setSystemPlayStateListener(listener);
                        if (listener.register()) {
                            SlxLog.i(TAG, "SuperLyricX system service initialized");
                        } else {
                            SlxLog.e(TAG, "SuperLyricX initialized, but MediaSession listener failed", null);
                        }
                    }
                }
            }
        );
    }

    private void hookAttachApplicationLocked(@NonNull ClassLoader cl) {
        Hook.hookAllMethod(
            "com.android.server.am.ActivityManagerService",
            cl,
            "attachApplicationLocked",
            new AbsHook() {
                @Override
                public void before() {
                    Object arg = getArg(2);
                    if (arg instanceof Number num) {
                        int uid = num.intValue();
                        sBindUid.set(uid);
                        AccessPolicy.invalidateUid(uid);
                    }
                }

                @Override
                public void after() {
                    sBindUid.remove();
                }
            }
        );
    }

    private void hookCommonServices(@NonNull ClassLoader cl) {
        Method target = null;
        for (Method m : Reflect.findAllMethod("com.android.server.am.ActivityManagerService", cl, "getCommonServicesLocked")) {
            if (Map.class.isAssignableFrom(m.getReturnType())) {
                target = m;
                break;
            }
        }
        if (target == null) {
            SlxLog.e(TAG, "AMS#getCommonServicesLocked not found", null);
            return;
        }
        Hook.hook(target, new AbsHook() {
            @Override
            public void after() {
                Object raw = getResult();
                if (!(raw instanceof Map<?, ?> rawMap)) return;
                Method method = (Method) getExecutable();
                Map<Object, Object> filtered = newResultMap(method);
                filtered.putAll(rawMap);
                filtered.remove(AccessPolicy.LEGACY_SERVICE);
                filtered.remove(AccessPolicy.V4_SERVICE);
                filtered.remove(SlxPrefs.STATUS_SERVICE_NAME);

                Integer uid = sBindUid.get();
                if (uid != null && !isIsolatedBind(method)) {
                    AccessPolicy.Level level = AccessPolicy.levelForUid(uid);
                    if (level.allowsLegacy() && sLegacyService != null) {
                        filtered.put(AccessPolicy.LEGACY_SERVICE, sLegacyService);
                    }
                    if (level.allowsV4() && sV4Service != null) {
                        filtered.put(AccessPolicy.V4_SERVICE, sV4Service);
                    }
                    if (AccessPolicy.isModuleUid(uid) && sStatusService != null) {
                        filtered.put(SlxPrefs.STATUS_SERVICE_NAME, sStatusService);
                    }
                }
                setResult(filtered);
            }

            private boolean isIsolatedBind(Method method) {
                if (method.getParameterTypes().length == 0) return false;
                Object val = getArg(0);
                return !(val instanceof Boolean) || (Boolean) val;
            }
        });
    }

    private void hookAppDiedLocked(@NonNull ClassLoader cl) {
        Class<?> amsClass = Reflect.findClassIfExists("com.android.server.am.ActivityManagerService", cl);
        if (amsClass == null) return;
        Method[] candidates = Reflect.findAllMethod(amsClass, "appDiedLocked");
        if (candidates.length == 0) return;

        for (Method m : candidates) {
            Class<?>[] params = m.getParameterTypes();
            if (params.length < 4 || params[1] != int.class) continue;
            Hook.hook(m, new AbsHook() {
                @Override
                public void after() {
                    LyricRuntime runtime = sRuntime;
                    if (runtime == null) return;
                    Object app = getArg(0);
                    if (app == null) return;
                    ApplicationInfo info = (ApplicationInfo) Reflect.getObjectFieldIfExists(app, "info");
                    if (info == null || info.packageName == null) return;
                    int pid = ((Number) getArg(1)).intValue();
                    runtime.onProcessDied(info.packageName, pid);
                }
            });
            break;
        }
    }

    /**
     * Passively captures Notification EXTRA_TITLE / EXTRA_TEXT / EXTRA_SUB_TEXT for media
     * notifications to assist {@code MetadataWindowCleaner} against Bluetooth lyric pollution.
     */
    private void hookNotificationEnqueue(@NonNull ClassLoader cl) {
        Class<?> nmsClass = Reflect.findClassIfExists(
            "com.android.server.notification.NotificationManagerService", cl);
        if (nmsClass == null) return;
        Method[] methods = Reflect.findAllMethod(nmsClass, "enqueueNotificationInternal");
        for (Method m : methods) {
            Class<?>[] params = m.getParameterTypes();
            int notifIdx = -1;
            for (int i = 0; i < params.length; i++) {
                if (params[i] == Notification.class) {
                    notifIdx = i;
                    break;
                }
            }
            if (notifIdx < 0 || params.length == 0 || params[0] != String.class) continue;
            final int notificationArgIndex = notifIdx;
            Hook.hook(m, new AbsHook() {
                @Override
                public void before() {
                    LyricRuntime runtime = sRuntime;
                    if (runtime == null) return;
                    String pkg = (String) getArg(0);
                    Notification notif = (Notification) getArg(notificationArgIndex);
                    if (pkg == null || notif == null || notif.extras == null) return;
                    Bundle extras = notif.extras;
                    // Filter strictly to media-style / transport notifications to avoid noise.
                    if (!extras.containsKey(Notification.EXTRA_MEDIA_SESSION)
                        && !Notification.CATEGORY_TRANSPORT.equals(notif.category)) {
                        return;
                    }
                    CharSequence t = extras.getCharSequence(Notification.EXTRA_TITLE);
                    CharSequence x = extras.getCharSequence(Notification.EXTRA_TEXT);
                    CharSequence s = extras.getCharSequence(Notification.EXTRA_SUB_TEXT);
                    runtime.onNotificationPosted(
                        pkg,
                        t != null ? t.toString() : null,
                        x != null ? x.toString() : null,
                        s != null ? s.toString() : null
                    );
                }
            });
            break;
        }
    }

    public static void reloadSettings() {
        try {
            SharedPreferences prefs = PrefsTool.prefs(SlxPrefs.PREFS_NAME);
            if (prefs == null) return;
            String modeRaw = prefs.getString(SlxPrefs.KEY_RECOGNITION_MODE, RecognitionEngineMode.DUAL.name());
            RecognitionEngineMode mode;
            try {
                mode = RecognitionEngineMode.valueOf(modeRaw != null ? modeRaw : RecognitionEngineMode.DUAL.name());
            } catch (IllegalArgumentException ignored) {
                mode = RecognitionEngineMode.DUAL;
            }
            sCachedSettings = new EngineSettings(
                prefs.getBoolean(SlxPrefs.KEY_PRIVILEGED_CAPTURE, true),
                prefs.getBoolean(SlxPrefs.KEY_HOOK_CAPTURE_BYPASS, true),
                mode,
                prefs.getString(SlxPrefs.KEY_AUDD_API_KEY, ""),
                prefs.getBoolean(SlxPrefs.KEY_OFFSET_CALIBRATION, true)
            );
        } catch (Throwable t) {
            SlxLog.w(TAG, "Failed to reload remote settings", t);
        }
    }

    private static Map<Object, Object> newResultMap(Method method) {
        Class<?> returnType = method.getReturnType();
        if (returnType.isAssignableFrom(ArrayMap.class)) {
            return new ArrayMap<>();
        } else if (returnType.isAssignableFrom(HashMap.class)) {
            return new HashMap<>();
        }
        throw new IllegalStateException("Unsupported services map type: " + returnType.getName());
    }
}
