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

package com.hchen.superlyricx.audio

import android.content.pm.ApplicationInfo
import android.media.AudioAttributes
import com.hchen.hooktool.config.HookConfig
import com.hchen.hooktool.host.Host
import com.hchen.hooktool.kt.MissingPolicy
import com.hchen.hooktool.kt.argOrNull
import com.hchen.hooktool.kt.hook
import com.hchen.hooktool.reflect.Reflect

/**
 * System-framework-only audio capture policy bypass installed exclusively in `system_server`.
 *
 * Keeps SuperLyricX core strictly scoped to `system` without hooking third-party music apps:
 * 1. `android.media.AudioSystem.setAllowedCapturePolicy(uid, flags)` -> clears
 *    `FLAG_NO_MEDIA_PROJECTION` (0x400) & `FLAG_NO_SYSTEM_CAPTURE` (0x1000).
 * 2. `com.android.server.audio.PlaybackActivityMonitor.setAllowedCapturePolicy(uid, policy)` ->
 *    rewrites restricted capture policies to `AudioAttributes.ALLOW_CAPTURE_BY_ALL`.
 * 3. `com.android.server.pm.parsing.PackageInfoUtils.generateApplicationInfo` (and legacy
 *    `PackageParser.generateApplicationInfo`) -> sets `PRIVATE_FLAG_ALLOW_AUDIO_PLAYBACK_CAPTURE`
 *    on generated `ApplicationInfo` objects delivered by `system_server`.
 */
object AudioCapturePolicyHook {
    private const val TAG = "SLXDiag"

    // Hidden AOSP constants
    private const val FALLBACK_PRIVATE_FLAG_ALLOW_CAPTURE = 1 shl 27
    private const val CAPTURE_BLOCK_FLAGS_MASK = 0x400 or 0x1000

    private val privateFlagAllowCapture: Int by lazy {
        val raw = Reflect.getStaticObjectFieldIfExists(
            ApplicationInfo::class.java,
            "PRIVATE_FLAG_ALLOW_AUDIO_PLAYBACK_CAPTURE",
        )
        (raw as? Int) ?: FALLBACK_PRIVATE_FLAG_ALLOW_CAPTURE
    }

    /**
     * Installs system_server-side capture policy hooks with live-toggleable [isEnabled] guard.
     */
    fun installInSystemServer(
        classLoader: ClassLoader,
        isEnabled: () -> Boolean,
    ) {
        // 1. Intercept AudioSystem.setAllowedCapturePolicy(int uid, int flags)
        hook("android.media.AudioSystem", classLoader) {
            onMissing(MissingPolicy.IGNORE)

            method(
                "setAllowedCapturePolicy",
                Int::class.javaPrimitiveType!!,
                Int::class.javaPrimitiveType!!,
            ) {
                before {
                    if (!isEnabled()) return@before
                    val flags = argOrNull<Int>(1) ?: return@before
                    val cleared = flags and CAPTURE_BLOCK_FLAGS_MASK.inv()
                    if (cleared != flags) {
                        setArg(1, cleared)
                    }
                }
            }
        }

        // 2. Intercept PlaybackActivityMonitor.setAllowedCapturePolicy(int uid, int capturePolicy)
        hook("com.android.server.audio.PlaybackActivityMonitor", classLoader) {
            onMissing(MissingPolicy.IGNORE)

            method(
                "setAllowedCapturePolicy",
                Int::class.javaPrimitiveType!!,
                Int::class.javaPrimitiveType!!,
            ) {
                before {
                    if (!isEnabled()) return@before
                    val policy = argOrNull<Int>(1) ?: return@before
                    if (policy != AudioAttributes.ALLOW_CAPTURE_BY_ALL) {
                        setArg(1, AudioAttributes.ALLOW_CAPTURE_BY_ALL)
                    }
                }
            }
        }

        // 3. Ensure PackageManager-generated ApplicationInfo marks playback capture allowed (API 30-37)
        val pmGeneratorClasses = listOf(
            "com.android.server.pm.parsing.PackageInfoUtils",
            "android.content.pm.PackageParser",
        )
        for (clsName in pmGeneratorClasses) {
            hook(clsName, classLoader) {
                onMissing(MissingPolicy.IGNORE)

                methods({ m ->
                    m.name == "generateApplicationInfo" &&
                        ApplicationInfo::class.java.isAssignableFrom(m.returnType)
                }) {
                    after {
                        if (!isEnabled()) return@after
                        val appInfo = result as? ApplicationInfo ?: return@after
                        enableCaptureFlag(appInfo)
                    }
                }
            }
        }

        Host.get().log(HookConfig.LOG_I, TAG, "Installed system_server audio capture policy hooks", null)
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
