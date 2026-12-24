package com.hchen.superlyricx.audio

import android.content.pm.ApplicationInfo
import android.media.AudioAttributes
import com.hchen.hooktool.config.HookConfig
import com.hchen.hooktool.host.Host
import com.hchen.hooktool.kt.MissingPolicy
import com.hchen.hooktool.kt.argOrNull
import com.hchen.hooktool.kt.hook
import com.hchen.hooktool.kt.thisAs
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
     * Installs generic capture-policy hooks inside an app process via `hooktool-kt` DSL.
     */
    fun installInAppProcess(appInfo: ApplicationInfo?) {
        enableCaptureFlag(appInfo)

        hook<AudioAttributes.Builder> {
            onMissing(MissingPolicy.IGNORE)

            method("setAllowedCapturePolicy", Int::class.javaPrimitiveType!!) {
                before {
                    val policy = argOrNull<Int>(0) ?: return@before
                    if (policy != AudioAttributes.ALLOW_CAPTURE_BY_ALL) {
                        setArg(0, AudioAttributes.ALLOW_CAPTURE_BY_ALL)
                    }
                }
            }

            method("build") {
                before {
                    val builder = thisAs<AudioAttributes.Builder>() ?: return@before
                    val current = Reflect.getObjectFieldIfExists(builder, "mFlags") as? Int ?: return@before
                    // Clear FLAG_NO_MEDIA_PROJECTION (0x400) and FLAG_NO_SYSTEM_CAPTURE (0x1000).
                    val cleared = current and (0x400 or 0x1000).inv()
                    if (cleared != current) {
                        Reflect.setObjectField(builder, "mFlags", cleared)
                    }
                }
            }
        }

        Host.get().log(HookConfig.LOG_I, TAG, "Installed generic Tier 2 audio capture policy hooks", null)
    }

    fun enableCaptureFlag(appInfo: ApplicationInfo?) {
        if (appInfo == null) return
        val current = Reflect.getObjectFieldIfExists(appInfo, "privateFlags") as? Int ?: return
        val updated = current or privateFlagAllowCapture
        if (updated != current) {
            Reflect.setObjectField(appInfo, "privateFlags", updated)
        }
    }
}
