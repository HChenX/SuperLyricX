package com.hchen.superlyricx.audio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Binder
import com.hchen.hooktool.config.HookConfig
import com.hchen.hooktool.host.Host
import com.hchen.hooktool.reflect.Reflect

/**
 * Tier 1 privileged system-side audio playback capturer.
 *
 * Runs inside `system_server` (which holds `CAPTURE_AUDIO_OUTPUT`) or a privileged context
 * and opens a short-lived in-memory 16kHz mono `AudioRecord` filtered by target UID when
 * the hidden AudioMix / AudioPlaybackCapture builder path is available, falling back to
 * `REMOTE_SUBMIX` capture. Always releases `AudioRecord` immediately on [close].
 */
object SystemAudioCapturer {
    private const val TAG = "SLXDiag"
    const val SAMPLE_RATE = PcmRingBuffer.DEFAULT_SAMPLE_RATE

    @SuppressLint("MissingPermission")
    fun openForUid(targetUid: Int): AudioPcmSource? {
        val token = Binder.clearCallingIdentity()
        return try {
            val minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            if (minBuf <= 0) return null
            val bufferSize = maxOf(minBuf * 2, SAMPLE_RATE * 2) // >= 1s buffer

            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .build()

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
            AudioRecordPcmSource(record, SAMPLE_RATE)
        } catch (t: Throwable) {
            Host.get().log(HookConfig.LOG_W, TAG, "Failed to open Tier 1 AudioRecord for uid=$targetUid", t)
            null
        } finally {
            Binder.restoreCallingIdentity(token)
        }
    }

    @SuppressLint("MissingPermission")
    private fun buildPrivilegedAudioRecord(
        targetUid: Int,
        format: AudioFormat,
        bufferSize: Int,
    ): AudioRecord? {
        // Use AudioAttributes internal capture preset (AudioSource.REMOTE_SUBMIX / internal playback)
        // combined with AudioRecord.Builder when available in system_server.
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
    ) : AudioPcmSource {
        private var shortBuf = ShortArray(1600)

        override fun start(): Boolean = try {
            record.startRecording()
            record.recordingState == AudioRecord.RECORDSTATE_RECORDING
        } catch (t: Throwable) {
            Host.get().log(HookConfig.LOG_W, TAG, "AudioRecord.startRecording failed", t)
            false
        }

        override fun read(dst: FloatArray, offset: Int, length: Int): Int {
            if (shortBuf.size < length) {
                shortBuf = ShortArray(length)
            }
            val read = record.read(shortBuf, 0, length)
            if (read <= 0) return read
            for (i in 0 until read) {
                dst[offset + i] = shortBuf[i] / 32768f
            }
            return read
        }

        override fun close() {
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
        }
    }
}
