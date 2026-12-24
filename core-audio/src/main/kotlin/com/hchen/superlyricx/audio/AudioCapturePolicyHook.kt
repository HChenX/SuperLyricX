package com.hchen.superlyricx.audio

import android.content.pm.ApplicationInfo
import android.media.AudioAttributes
import com.hchen.hooktool.config.HookConfig
import com.hchen.hooktool.hook.AbsHook
import com.hchen.hooktool.hook.Hook
import com.hchen.hooktool.host.Host
import com.hchen.hooktool.reflect.Reflect

/**
 * Tier 2 generic zero-RE Java Hook bypassing `ALLOW_CAPTURE_BY_NONE`.
 *
 * Applies identically to any scoped app with zero app-specific branches:
 * 1. Forces `ApplicationInfo.privateFlags |= PRIVATE_FLAG_ALLOW_AUDIO_PLAYBACK_CAPTURE`.
 * 2. Rewrites `AudioAttributes.Builder.setAllowedCapturePolicy(NONE | SYSTEM)` to `ALLOW_CAPTURE_BY_ALL`.
 */
object AudioCapturePolicyHook {
    private const val TAG = "SLXDiag"

    // Hidden AOSP constant: ApplicationInfo.PRIVATE_FLAG_ALLOW_AUDIO_PLAYBACK_CAPTURE (1 << 27)
    private const val FALLBACK_PRIVATE_FLAG_ALLOW_CAPTURE = 1 shl 27

    private val privateFlagAllowCapture: Int by lazy {
        val raw = Reflect.getStaticObjectFieldIfExists(
            ApplicationInfo::class.java,
            "PRIVATE_FLAG_ALLOW_AUDIO_PLAYBACK_CAPTURE",
        )
        (raw as? Int) ?: FALLBACK_PRIVATE_FLAG_ALLOW_CAPTURE
    }

    /**
     * Installs generic capture-policy hooks inside an app process.
     */
    fun installInAppProcess(appInfo: ApplicationInfo?) {
        enableCaptureFlag(appInfo)

        Hook.hookMethodIfExists(
            AudioAttributes.Builder::class.java,
            "setAllowedCapturePolicy",
            Int::class.javaPrimitiveType,
            object : AbsHook() {
                override fun before() {
                    val policy = (getArg(0) as? Int) ?: return
                    if (policy != AudioAttributes.ALLOW_CAPTURE_BY_ALL) {
                        setArg(0, AudioAttributes.ALLOW_CAPTURE_BY_ALL)
                    }
                }
            },
        )

        // Ensure newly constructed AudioAttributes inherit ALLOW_CAPTURE_BY_ALL when builders omit it.
        Hook.hookMethodIfExists(
            AudioAttributes.Builder::class.java,
            "build",
            object : AbsHook() {
                override fun before() {
                    val builder = getThisObject() as? AudioAttributes.Builder ?: return
                    val current = Reflect.getObjectFieldIfExists(builder, "mFlags") as? Int ?: return
                    // Clear FLAG_NO_MEDIA_PROJECTION (0x400) and FLAG_NO_SYSTEM_CAPTURE (0x1000) if set.
                    val cleared = current and (0x400 or 0x1000).inv()
                    if (cleared != current) {
                        Reflect.setObjectField(builder, "mFlags", cleared)
                    }
                }
            },
        )

        Host.get().log(HookConfig.LOG_I, TAG, "Installed generic Tier 2 audio capture policy hooks", null)
    }

    /**
     * Sets `PRIVATE_FLAG_ALLOW_AUDIO_PLAYBACK_CAPTURE` on an [ApplicationInfo] instance
     * via reflection on the hidden `privateFlags` field.
     */
    fun enableCaptureFlag(appInfo: ApplicationInfo?) {
        if (appInfo == null) return
        val current = Reflect.getObjectFieldIfExists(appInfo, "privateFlags") as? Int ?: return
        val updated = current or privateFlagAllowCapture
        if (updated != current) {
            Reflect.setObjectField(appInfo, "privateFlags", updated)
        }
    }
}
