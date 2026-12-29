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

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Binder
import com.hchen.hooktool.config.HookConfig
import com.hchen.hooktool.host.Host
import com.hchen.hooktool.reflect.Reflect

/**
 * Tier 1 privileged system-side audio playback capturer.
 *
 * Runs inside `system_server` (which holds `CAPTURE_AUDIO_OUTPUT` and `MODIFY_AUDIO_ROUTING`)
 * and opens a short-lived in-memory 16kHz mono `AudioRecord` via a temporary `AudioPolicy`
 * with `ROUTE_FLAG_LOOP_BACK_RENDER` (`0x3`, so playback is NEVER muted to speakers/Bluetooth),
 * filtered by target UID when supported. Always unregisters the policy and releases `AudioRecord`
 * unconditionally in [close].
 */
object SystemAudioCapturer {
    private const val TAG = "SLXDiag"
    const val SAMPLE_RATE = PcmRingBuffer.DEFAULT_SAMPLE_RATE

    // Hidden AOSP AudioMix / AudioMixingRule constants
    private const val ROUTE_FLAG_RENDER = 0x1
    private const val ROUTE_FLAG_LOOP_BACK = 0x2
    private const val ROUTE_FLAG_LOOP_BACK_RENDER = ROUTE_FLAG_RENDER or ROUTE_FLAG_LOOP_BACK
    private const val RULE_MATCH_ATTRIBUTE_USAGE = 0x1
    private const val RULE_MATCH_UID = 0x4

    @JvmOverloads
    @SuppressLint("MissingPermission")
    fun openForUid(targetUid: Int, context: Context? = null): AudioPcmSource? {
        val token = Binder.clearCallingIdentity()
        return try {
            val minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            if (minBuf <= 0) {
                Host.get().log(HookConfig.LOG_W, TAG, "AudioRecord.getMinBufferSize failed: $minBuf", null)
                return null
            }
            val bufferSize = maxOf(minBuf * 2, SAMPLE_RATE * 2) // >= 1s buffer

            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .build()

            if (context != null) {
                // 1) Preferred: AudioPolicy with ROUTE_FLAG_LOOP_BACK_RENDER + UID filter
                if (targetUid > 0) {
                    openAudioPolicyCapture(context, format, targetUid)?.let { return it }
                }
                // 2) Fallback: AudioPolicy with ROUTE_FLAG_LOOP_BACK_RENDER for USAGE_MEDIA
                openAudioPolicyCapture(context, format, -1)?.let { return it }
            }

            // 3) Legacy fallback: direct REMOTE_SUBMIX AudioRecord
            val record = buildPrivilegedAudioRecord(targetUid, format, bufferSize)
                ?: buildSubmixFallback(format, bufferSize)
                ?: return null

            if (record.state != AudioRecord.STATE_INITIALIZED) {
                try {
                    record.release()
                } catch (_: Throwable) {
                }
                return null
            }
            Host.get().log(HookConfig.LOG_D, TAG, "Opened fallback REMOTE_SUBMIX capture for uid=$targetUid", null)
            AudioRecordPcmSource(record, SAMPLE_RATE, onCloseHook = null)
        } catch (t: Throwable) {
            Host.get().log(HookConfig.LOG_W, TAG, "Failed to open Tier 1 AudioRecord for uid=$targetUid", t)
            null
        } finally {
            Binder.restoreCallingIdentity(token)
        }
    }

    /**
     * Registers a transient `AudioPolicy` using `ROUTE_FLAG_LOOP_BACK_RENDER` (`0x3`) so media
     * audio is simultaneously rendered to the active output device AND looped back to our
     * in-memory `AudioRecord` sink.
     */
    private fun openAudioPolicyCapture(
        context: Context,
        format: AudioFormat,
        filterUid: Int,
    ): AudioPcmSource? {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return null
        var registeredPolicy: Any? = null
        try {
            val mixingRuleBuilderCls = Class.forName("android.media.audiopolicy.AudioMixingRule\$Builder")
            val audioMixBuilderCls = Class.forName("android.media.audiopolicy.AudioMix\$Builder")
            val audioPolicyBuilderCls = Class.forName("android.media.audiopolicy.AudioPolicy\$Builder")
            val audioMixingRuleCls = Class.forName("android.media.audiopolicy.AudioMixingRule")
            val audioMixCls = Class.forName("android.media.audiopolicy.AudioMix")
            val audioPolicyCls = Class.forName("android.media.audiopolicy.AudioPolicy")

            val ruleBuilder = mixingRuleBuilderCls.getDeclaredConstructor().newInstance()
            val mediaAttr = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()
            Reflect.callMethod(ruleBuilder, "addRule", mediaAttr, RULE_MATCH_ATTRIBUTE_USAGE)
            if (filterUid > 0) {
                val addMixRule = Reflect.findMethodExactIfExists(
                    mixingRuleBuilderCls,
                    "addMixRule",
                    Int::class.javaPrimitiveType,
                    Any::class.java,
                )
                if (addMixRule != null) {
                    Reflect.callMethod(addMixRule, ruleBuilder, RULE_MATCH_UID, filterUid)
                }
            }
            val allowPriv = Reflect.findMethodExactIfExists(
                mixingRuleBuilderCls,
                "allowPrivilegedPlaybackCapture",
                Boolean::class.javaPrimitiveType,
            )
            if (allowPriv != null) {
                Reflect.callMethod(allowPriv, ruleBuilder, true)
            }
            val mixingRule = Reflect.callMethod(ruleBuilder, "build") ?: return null

            val mixBuilder = audioMixBuilderCls.getDeclaredConstructor(audioMixingRuleCls).newInstance(mixingRule)
            Reflect.callMethod(mixBuilder, "setFormat", format)
            Reflect.callMethod(mixBuilder, "setRouteFlags", ROUTE_FLAG_LOOP_BACK_RENDER)
            val mix = Reflect.callMethod(mixBuilder, "build") ?: return null

            val policyBuilder = audioPolicyBuilderCls.getDeclaredConstructor(Context::class.java).newInstance(context)
            Reflect.callMethod(policyBuilder, "addMix", mix)
            val policy = Reflect.callMethod(policyBuilder, "build") ?: return null

            val regMethod = Reflect.findMethodExactIfExists(
                AudioManager::class.java,
                "registerAudioPolicy",
                audioPolicyCls,
            ) ?: return null
            val status = (Reflect.callMethod(regMethod, audioManager, policy) as? Int) ?: -1
            if (status != 0) {
                Host.get().log(
                    HookConfig.LOG_D,
                    TAG,
                    "AudioPolicy register failed (status=$status, filterUid=$filterUid)",
                    null,
                )
                return null
            }
            registeredPolicy = policy

            val createSink = Reflect.findMethodExactIfExists(
                audioPolicyCls,
                "createAudioRecordSink",
                audioMixCls,
            )
            val record = (if (createSink != null) Reflect.callMethod(createSink, policy, mix) else null) as? AudioRecord
            if (record == null || record.state != AudioRecord.STATE_INITIALIZED) {
                if (record != null) {
                    try {
                        record.release()
                    } catch (_: Throwable) {
                    }
                }
                unregisterPolicy(audioManager, audioPolicyCls, policy)
                registeredPolicy = null
                return null
            }

            Host.get().log(
                HookConfig.LOG_D,
                TAG,
                "Opened AudioPolicy LOOP_BACK_RENDER capture (filterUid=$filterUid)",
                null,
            )
            val policyRef = policy
            return AudioRecordPcmSource(record, SAMPLE_RATE) {
                val closeToken = Binder.clearCallingIdentity()
                try {
                    unregisterPolicy(audioManager, audioPolicyCls, policyRef)
                } finally {
                    Binder.restoreCallingIdentity(closeToken)
                }
            }
        } catch (t: Throwable) {
            Host.get().log(
                HookConfig.LOG_D,
                TAG,
                "AudioPolicy capture unavailable (filterUid=$filterUid): ${t.message}",
                null,
            )
            if (registeredPolicy != null) {
                try {
                    val audioPolicyCls = Class.forName("android.media.audiopolicy.AudioPolicy")
                    unregisterPolicy(audioManager, audioPolicyCls, registeredPolicy)
                } catch (_: Throwable) {
                }
            }
            return null
        }
    }

    private fun unregisterPolicy(audioManager: AudioManager, audioPolicyCls: Class<*>, policy: Any) {
        val asyncMethod = Reflect.findMethodExactIfExists(
            AudioManager::class.java,
            "unregisterAudioPolicyAsync",
            audioPolicyCls,
        )
        if (asyncMethod != null) {
            try {
                Reflect.callMethod(asyncMethod, audioManager, policy)
            } catch (_: Throwable) {
            }
            return
        }
        val syncMethod = Reflect.findMethodExactIfExists(
            AudioManager::class.java,
            "unregisterAudioPolicy",
            audioPolicyCls,
        )
        if (syncMethod != null) {
            try {
                Reflect.callMethod(syncMethod, audioManager, policy)
            } catch (_: Throwable) {
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun buildPrivilegedAudioRecord(
        targetUid: Int,
        format: AudioFormat,
        bufferSize: Int,
    ): AudioRecord? {
        return try {
            val attrBuilder = AudioAttributes.Builder()
            val setCapturePreset = Reflect.findMethodExactIfExists(
                AudioAttributes.Builder::class.java,
                "setInternalCapturePreset",
                Int::class.javaPrimitiveType,
            )
            if (setCapturePreset != null) {
                Reflect.callMethod(setCapturePreset, attrBuilder, MediaRecorder.AudioSource.REMOTE_SUBMIX)
            } else {
                attrBuilder.setUsage(AudioAttributes.USAGE_MEDIA)
            }

            val recordBuilder = AudioRecord.Builder()
                .setAudioFormat(format)
                .setBufferSizeInBytes(bufferSize)

            val setAudioAttributes = Reflect.findMethodExactIfExists(
                AudioRecord.Builder::class.java,
                "setAudioAttributes",
                AudioAttributes::class.java,
            )
            if (setAudioAttributes != null) {
                Reflect.callMethod(setAudioAttributes, recordBuilder, attrBuilder.build())
            } else {
                recordBuilder.setAudioSource(MediaRecorder.AudioSource.REMOTE_SUBMIX)
            }

            if (targetUid > 0) {
                val setPrivacySensitive = Reflect.findMethodExactIfExists(
                    AudioRecord.Builder::class.java,
                    "setPrivacySensitive",
                    Boolean::class.javaPrimitiveType,
                )
                if (setPrivacySensitive != null) {
                    Reflect.callMethod(setPrivacySensitive, recordBuilder, false)
                }
            }
            recordBuilder.build()
        } catch (t: Throwable) {
            Host.get().log(HookConfig.LOG_D, TAG, "Privileged AudioRecord builder unavailable: ${t.message}", null)
            null
        }
    }

    @SuppressLint("MissingPermission")
    private fun buildSubmixFallback(format: AudioFormat, bufferSize: Int): AudioRecord? =
        try {
            AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.REMOTE_SUBMIX)
                .setAudioFormat(format)
                .setBufferSizeInBytes(bufferSize)
                .build()
        } catch (t: Throwable) {
            Host.get().log(HookConfig.LOG_D, TAG, "REMOTE_SUBMIX fallback unavailable: ${t.message}", null)
            null
        }

    private class AudioRecordPcmSource(
        private val record: AudioRecord,
        override val sampleRate: Int,
        private val onCloseHook: (() -> Unit)?,
    ) : AudioPcmSource {
        private var shortBuf = ShortArray(1600)

        @Volatile
        private var closed = false

        override fun start(): Boolean = try {
            if (closed) false
            else {
                record.startRecording()
                record.recordingState == AudioRecord.RECORDSTATE_RECORDING
            }
        } catch (t: Throwable) {
            Host.get().log(HookConfig.LOG_W, TAG, "AudioRecord.startRecording failed", t)
            false
        }

        override fun read(dst: FloatArray, offset: Int, length: Int): Int {
            if (closed) return -1
            if (shortBuf.size < length) {
                shortBuf = ShortArray(length)
            }
            // Use READ_NON_BLOCKING with a bounded stall timeout so cancel()/track switches
            // never hang a worker thread indefinitely inside native AudioRecord::read.
            var stalledMs = 0
            while (!closed) {
                val read = try {
                    record.read(shortBuf, 0, length, AudioRecord.READ_NON_BLOCKING)
                } catch (_: Throwable) {
                    return -1
                }
                if (read < 0) return read
                if (read > 0) {
                    for (i in 0 until read) {
                        dst[offset + i] = shortBuf[i] / 32768f
                    }
                    return read
                }
                if (stalledMs >= MAX_STALL_MS) return -1
                try {
                    Thread.sleep(POLL_INTERVAL_MS)
                } catch (_: InterruptedException) {
                    return -1
                }
                stalledMs += POLL_INTERVAL_MS.toInt()
            }
            return -1
        }

        override fun close() {
            if (closed) return
            closed = true
            try {
                if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    record.stop()
                }
            } catch (_: Throwable) {
            }
            try {
                record.release()
            } catch (_: Throwable) {
            }
            try {
                onCloseHook?.invoke()
            } catch (_: Throwable) {
            }
        }

        private companion object {
            const val POLL_INTERVAL_MS = 15L
            const val MAX_STALL_MS = 2_500
        }
    }
}
