package com.hchen.superlyricx.service.core

import android.app.Notification
import android.content.Context
import android.content.pm.ApplicationInfo
import android.util.ArrayMap
import com.hchen.hooktool.kt.MissingPolicy
import com.hchen.hooktool.kt.argOrNull
import com.hchen.hooktool.kt.hook
import com.hchen.hooktool.reflect.Reflect
import com.hchen.hooktool.util.prefs.PrefsTool
import com.hchen.superlyricx.network.recognition.RecognitionEngineMode
import com.hchen.superlyricx.service.config.EngineSettings
import com.hchen.superlyricx.service.config.SlxLog
import com.hchen.superlyricx.service.config.SlxPrefs
import io.github.libxposed.api.XposedModuleInterface
import java.lang.reflect.Method

/**
 * Installs system_server hooks using `hooktool-kt` DSL:
 * - AMS systemReady -> initializes [LyricRuntime], [SystemPlayStateListener], and dual Binder facades.
 * - AMS attachApplicationLocked + getCommonServicesLocked -> exposes `super_lyric` (3.x),
 *   `super_lyric.v4` (4.0), and module-only `super_lyric.x.status`.
 * - AMS appDiedLocked -> cleans up active playback / publishers on process death.
 * - NotificationManagerService enqueueNotificationInternal -> passively collects media notification extras.
 */
class SuperLyricSystemService {

    fun install(param: XposedModuleInterface.SystemServerStartingParam) {
        val cl = param.classLoader

        hook("com.android.server.am.ActivityManagerService", cl) {
            onMissing(MissingPolicy.REPORT)

            methods({ it.name == "systemReady" }) {
                after {
                    val ams = thisObject ?: return@after
                    val context = Reflect.getObjectFieldIfExists(ams, "mContext") as? Context
                    if (context == null) {
                        SlxLog.e(TAG, "AMS#mContext is null during systemReady; services not initialized", null)
                        return@after
                    }
                    try {
                        AccessPolicy.initialize(context)
                    } catch (t: Throwable) {
                        SlxLog.e(TAG, "Failed to initialize AccessPolicy", t)
                    }
                    if (sRuntime == null) {
                        try {
                            reloadSettings()
                            val runtime = LyricRuntime(ams, context)
                            runtime.setSettingsSupplier { sCachedSettings }
                            sRuntime = runtime
                            sLegacyService = SuperLyricService(runtime)
                            sV4Service = SuperLyricV4Service(runtime)
                            sStatusService = SuperLyricXStatusService(runtime, ::reloadSettings)

                            val listener = SystemPlayStateListener(context, runtime)
                            runtime.setSystemPlayStateListener(listener)
                            if (listener.register()) {
                                SlxLog.i(TAG, "SuperLyricX system service initialized")
                            } else {
                                SlxLog.e(TAG, "SuperLyricX initialized, but MediaSession listener failed", null)
                            }
                        } catch (t: Throwable) {
                            SlxLog.e(TAG, "Failed to initialize SuperLyricX system service", t)
                        }
                    }
                }
            }

            methods({ it.name == "attachApplicationLocked" }) {
                before {
                    val uid = argOrNull<Number>(2)?.toInt() ?: return@before
                    sBindUid.set(uid)
                    AccessPolicy.invalidateUid(uid)
                }
                after {
                    sBindUid.remove()
                }
            }

            methods({ it.name == "getCommonServicesLocked" && Map::class.java.isAssignableFrom(it.returnType) }) {
                after {
                    val raw = result as? Map<*, *> ?: return@after
                    val targetMethod = method as? Method ?: return@after
                    val filtered = newResultMap(targetMethod)
                    filtered.putAll(raw)
                    filtered.remove(AccessPolicy.LEGACY_SERVICE)
                    filtered.remove(AccessPolicy.V4_SERVICE)
                    filtered.remove(SlxPrefs.STATUS_SERVICE_NAME)

                    val uid = sBindUid.get()
                    val isIsolated = targetMethod.parameterTypes.isNotEmpty() &&
                        (argOrNull<Boolean>(0) ?: true)
                    if (uid != null && !isIsolated) {
                        val level = AccessPolicy.levelForUid(uid)
                        if (level.allowsLegacy()) {
                            sLegacyService?.let { filtered[AccessPolicy.LEGACY_SERVICE] = it }
                        }
                        if (level.allowsV4()) {
                            sV4Service?.let { filtered[AccessPolicy.V4_SERVICE] = it }
                        }
                        if (AccessPolicy.isModuleUid(uid)) {
                            sStatusService?.let { filtered[SlxPrefs.STATUS_SERVICE_NAME] = it }
                        }
                    }
                    result = filtered
                }
            }

            methods({ m ->
                m.name == "appDiedLocked" &&
                    m.parameterTypes.size >= 4 &&
                    m.parameterTypes[1] == Int::class.javaPrimitiveType
            }) {
                after {
                    val runtime = sRuntime ?: return@after
                    val app = argOrNull<Any>(0) ?: return@after
                    val info = Reflect.getObjectFieldIfExists(app, "info") as? ApplicationInfo ?: return@after
                    val pkg = info.packageName ?: return@after
                    val pid = argOrNull<Number>(1)?.toInt() ?: return@after
                    runtime.onProcessDied(pkg, pid)
                }
            }
        }

        hook("com.android.server.notification.NotificationManagerService", cl) {
            onMissing(MissingPolicy.IGNORE)

            methods({ m ->
                m.name == "enqueueNotificationInternal" &&
                    m.parameterTypes.isNotEmpty() &&
                    m.parameterTypes[0] == String::class.java &&
                    m.parameterTypes.contains(Notification::class.java)
            }) {
                before {
                    val runtime = sRuntime ?: return@before
                    val targetMethod = method as? Method ?: return@before
                    val notifIdx = targetMethod.parameterTypes.indexOf(Notification::class.java)
                    if (notifIdx < 0) return@before

                    val pkg = argOrNull<String>(0) ?: return@before
                    val notif = argOrNull<Notification>(notifIdx) ?: return@before
                    val extras = notif.extras ?: return@before
                    if (!extras.containsKey(Notification.EXTRA_MEDIA_SESSION) &&
                        Notification.CATEGORY_TRANSPORT != notif.category
                    ) {
                        return@before
                    }
                    val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
                    val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
                    val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()
                    runtime.onNotificationPosted(pkg, title, text, subText)
                }
            }
        }
    }

    companion object {
        private const val TAG = "SLX-SystemService"

        @Volatile
        private var sRuntime: LyricRuntime? = null

        @Volatile
        private var sLegacyService: SuperLyricService? = null

        @Volatile
        private var sV4Service: SuperLyricV4Service? = null

        @Volatile
        private var sStatusService: SuperLyricXStatusService? = null

        @Volatile
        private var sCachedSettings: EngineSettings = EngineSettings()

        private val sBindUid = ThreadLocal<Int>()

        @JvmStatic
        fun reloadSettings() {
            try {
                val prefs = PrefsTool.prefs(SlxPrefs.PREFS_NAME)
                val modeRaw = prefs.getString(SlxPrefs.KEY_RECOGNITION_MODE, RecognitionEngineMode.DUAL.name)
                val mode = runCatching {
                    RecognitionEngineMode.valueOf(modeRaw ?: RecognitionEngineMode.DUAL.name)
                }.getOrDefault(RecognitionEngineMode.DUAL)
                sCachedSettings = EngineSettings(
                    privilegedCaptureEnabled = prefs.getBoolean(SlxPrefs.KEY_PRIVILEGED_CAPTURE, true),
                    hookCaptureBypassEnabled = prefs.getBoolean(SlxPrefs.KEY_HOOK_CAPTURE_BYPASS, true),
                    recognitionMode = mode,
                    auddApiKey = prefs.getString(SlxPrefs.KEY_AUDD_API_KEY, "").orEmpty(),
                    offsetCalibrationEnabled = prefs.getBoolean(SlxPrefs.KEY_OFFSET_CALIBRATION, true),
                )
            } catch (t: Throwable) {
                SlxLog.w(TAG, "Failed to reload remote settings", t)
            }
        }

        private fun newResultMap(method: Method): MutableMap<Any?, Any?> {
            val returnType = method.returnType
            return when {
                returnType.isAssignableFrom(ArrayMap::class.java) -> ArrayMap()
                returnType.isAssignableFrom(HashMap::class.java) -> HashMap()
                else -> throw IllegalStateException("Unsupported services map type: ${returnType.name}")
            }
        }
    }
}
