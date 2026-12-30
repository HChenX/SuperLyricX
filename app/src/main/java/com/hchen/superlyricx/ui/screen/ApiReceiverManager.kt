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

package com.hchen.superlyricx.ui.screen

import android.os.SystemClock
import android.util.Log
import com.hchen.superlyricapi.LyricListener
import com.hchen.superlyricapi.LyricView
import com.hchen.superlyricapi.Receiver
import com.hchen.superlyricapi.SessionSnapshot
import com.hchen.superlyricapi.SuperLyric
import com.hchen.superlyricapi.model.Line
import com.hchen.superlyricapi.model.Lyric
import com.hchen.superlyricapi.model.PlaybackState
import com.hchen.superlyricapi.model.Stop
import com.hchen.superlyricapi.model.StopReason
import com.hchen.superlyricapi.model.Word
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicInteger

internal object ApiReceiverManager {
    val receiverFlow = MutableStateFlow(ApiReceiverState())
    val pausedFlow = MutableStateFlow(false)

    private const val TAG = "ApiReceiverManager"
    private const val SOURCE_SERVICE_V5 = "super_lyric.v5"
    private const val SOURCE_SERVICE = "super_lyric.v4"
    private const val SOURCE_LEGACY = "super_lyric"
    private const val SOURCE_MOCK = "MockDebugPublisher"

    private const val EVENT_FULL = "FULL"
    private const val EVENT_STATE = "STATE"
    private const val EVENT_STOP = "STOP"
    private const val EVENT_PULL = "PULL_LATEST"

    private val TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")
    private val totalPackets = AtomicInteger(0)
    private val fullPackets = AtomicInteger(0)
    private val statePackets = AtomicInteger(0)
    private val scope = CoroutineScope(Dispatchers.IO.limitedParallelism(1) + SupervisorJob())
    private val publishLock = Any()

    @Volatile
    private var sourceLabel = SOURCE_SERVICE_V5

    private val listener = object : LyricListener {
        override fun onLyric(view: LyricView) {
            if (pausedFlow.value) return
            handleIncomingLyric(view)
        }

        override fun onStop(stop: Stop) {
            if (pausedFlow.value) return
            handleIncomingStop(stop)
        }
    }

    fun ensureRegistered() {
        scope.launch {
            var registeredNow = false
            try {
                if (!SuperLyric.isAvailable()) return@launch
                val result = SuperLyric.receiver().register(listener)
                registeredNow = result == Receiver.RegisterResult.OK ||
                    result == Receiver.RegisterResult.UNCONFIRMED
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to register receiver", t)
            }
            if (registeredNow) {
                sourceLabel = when (SuperLyric.status()) {
                    SuperLyric.ServiceStatus.V5 -> SOURCE_SERVICE_V5
                    SuperLyric.ServiceStatus.V4 -> SOURCE_SERVICE
                    SuperLyric.ServiceStatus.LEGACY -> SOURCE_LEGACY
                    else -> if (SuperLyric.serverApiVersion() > 0) SOURCE_SERVICE else SOURCE_LEGACY
                }
            }
            pullLatestOnWorker(onComplete = null)
        }
    }

    fun unregister() {
        scope.launch {
            try {
                val disconnected = SuperLyric.receiver().unregisterAll()
                if (disconnected) {
                    Log.d(TAG, "Unregistered receiver and disconnected")
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to unregister receiver", t)
            }
        }
    }

    private fun handleIncomingLyric(view: LyricView) {
        val time = LocalTime.now().format(TIME_FORMAT)
        val capturedAt = if (view.capturedAtMs > 0L) view.capturedAtMs else SystemClock.elapsedRealtime()
        synchronized(publishLock) {
            val previous = receiverFlow.value.lyric
            val isFull = previous == null || view.lyric !== previous
            val seq = totalPackets.incrementAndGet()
            if (isFull) fullPackets.incrementAndGet() else statePackets.incrementAndGet()
            receiverFlow.value = ApiReceiverState(
                lyric = view.lyric,
                index = view.index,
                position = view.position,
                speed = view.speed,
                playbackState = view.state,
                source = view.publisher ?: sourceLabel,
                eventType = if (isFull) EVENT_FULL else EVENT_STATE,
                receiveTime = time,
                packetSeq = seq,
                fullCount = fullPackets.get(),
                stateCount = statePackets.get(),
                positionTimestamp = capturedAt,
            )
        }
    }

    private fun handleIncomingStop(stop: Stop) {
        val time = LocalTime.now().format(TIME_FORMAT)
        synchronized(publishLock) {
            val current = receiverFlow.value
            val seq = totalPackets.incrementAndGet()
            receiverFlow.value = ApiReceiverState(
                speed = 0f,
                source = stop.publisher ?: current.source ?: sourceLabel,
                eventType = EVENT_STOP,
                receiveTime = time,
                packetSeq = seq,
                fullCount = fullPackets.get(),
                stateCount = statePackets.get(),
                playbackState = when (stop.reason) {
                    StopReason.CLEARED -> null
                    StopReason.ERROR -> PlaybackState.ERROR
                    else -> PlaybackState.STOPPED
                },
                positionTimestamp = SystemClock.elapsedRealtime(),
            )
        }
    }

    fun pullLatest(onComplete: ((Boolean) -> Unit)? = null) {
        scope.launch {
            pullLatestOnWorker(onComplete)
        }
    }

    private suspend fun pullLatestOnWorker(onComplete: ((Boolean) -> Unit)?) {
        try {
            when (val snapshot = SuperLyric.receiver().latest()) {
                is SessionSnapshot.Active -> {
                    val view = snapshot.view
                    val time = LocalTime.now().format(TIME_FORMAT)
                    val capturedAt = if (view.capturedAtMs > 0L) view.capturedAtMs else SystemClock.elapsedRealtime()
                    synchronized(publishLock) {
                        val seq = totalPackets.incrementAndGet()
                        fullPackets.incrementAndGet()
                        receiverFlow.value = ApiReceiverState(
                            lyric = view.lyric,
                            index = view.index,
                            position = view.position,
                            speed = view.speed,
                            playbackState = view.state,
                            source = view.publisher ?: sourceLabel,
                            eventType = EVENT_PULL,
                            receiveTime = time,
                            packetSeq = seq,
                            fullCount = fullPackets.get(),
                            stateCount = statePackets.get(),
                            positionTimestamp = capturedAt,
                        )
                    }
                    if (onComplete != null) withContext(Dispatchers.Main) { onComplete(true) }
                }
                is SessionSnapshot.Ended -> {
                    handleIncomingStop(snapshot.stop)
                    if (onComplete != null) withContext(Dispatchers.Main) { onComplete(true) }
                }
                SessionSnapshot.Idle, SessionSnapshot.Unavailable -> {
                    if (onComplete != null) withContext(Dispatchers.Main) { onComplete(false) }
                }
            }
        } catch (e: Throwable) {
            Log.w(TAG, "Failed to pull latest lyric", e)
            if (onComplete != null) withContext(Dispatchers.Main) { onComplete(false) }
        }
    }

    fun injectMockLyric() {
        val lines = listOf(
            Line(
                "看蔚蓝的天空", 0, 2600,
                listOf(
                    Word("看", 0, 400),
                    Word("蔚", 400, 800),
                    Word("蓝", 800, 1200),
                    Word("的", 1200, 1500),
                    Word("天", 1500, 2000),
                    Word("空", 2000, 2600),
                ),
                "Look at the azure sky",
                "kan wei lan de tian kong",
            ),
            Line(
                "白云在轻轻飘动", 2700, 5600,
                listOf(
                    Word("白", 2700, 3100),
                    Word("云", 3100, 3500),
                    Word("在", 3500, 3800),
                    Word("轻", 3800, 4200),
                    Word("轻", 4200, 4600),
                    Word("飘", 4600, 5000),
                    Word("动", 5000, 5600),
                ),
                "White clouds drift softly by",
                null,
            ),
            Line("耳边回响着熟悉的旋律", 5700, 9000),
            Line("那是我们写下的歌", 9100, 13000),
            Line("记录下青春最初的颜色", 13100, 17500),
            Line("穿越时空的思念依然如昨", 17600, 22000),
        )
        val lyric = Lyric("mock_slx_001", "晴天之歌", "SuperLyricX", "Demo Album", 22_000L, lines)
        publishMock(lyric, 0, 600L, PlaybackState.PLAYING, EVENT_FULL)
    }

    fun advanceMockProgress() {
        val current = receiverFlow.value
        val lyric = current.lyric ?: run { injectMockLyric(); return }
        val lines = lyric.lines
        if (lines.isEmpty()) { injectMockLyric(); return }
        val nextIdx = (current.index + 1).mod(lines.size)
        publishMock(lyric, nextIdx, lines[nextIdx].start + 100, PlaybackState.PLAYING, EVENT_STATE)
    }

    fun advanceMockWordProgress(stepMs: Long = 400) {
        val current = receiverFlow.value
        val lyric = current.lyric ?: run { injectMockLyric(); return }
        val lines = lyric.lines
        if (lines.isEmpty()) { injectMockLyric(); return }
        val safeIdx = if (current.index in lines.indices) current.index else 0
        val line = lines[safeIdx]
        val position = if (current.position >= 0) current.position else line.start
        val (nextPos, nextIdx) = if (position + stepMs >= line.end && safeIdx + 1 < lines.size) {
            lines[safeIdx + 1].start + 100 to safeIdx + 1
        } else {
            position + stepMs to safeIdx
        }
        publishMock(lyric, nextIdx, nextPos, PlaybackState.PLAYING, EVENT_STATE)
    }

    fun injectMockStop() {
        val time = LocalTime.now().format(TIME_FORMAT)
        synchronized(publishLock) {
            val current = receiverFlow.value
            val seq = totalPackets.incrementAndGet()
            receiverFlow.value = current.copy(
                eventType = EVENT_STOP,
                receiveTime = time,
                packetSeq = seq,
                playbackState = PlaybackState.STOPPED,
                positionTimestamp = SystemClock.elapsedRealtime(),
            )
        }
    }

    fun reset() {
        synchronized(publishLock) {
            totalPackets.set(0)
            fullPackets.set(0)
            statePackets.set(0)
            receiverFlow.value = ApiReceiverState()
        }
    }

    private fun publishMock(
        lyric: Lyric,
        index: Int,
        position: Long,
        playbackState: PlaybackState?,
        eventType: String,
    ) {
        val time = LocalTime.now().format(TIME_FORMAT)
        synchronized(publishLock) {
            val seq = totalPackets.incrementAndGet()
            if (eventType == EVENT_FULL) fullPackets.incrementAndGet() else statePackets.incrementAndGet()
            receiverFlow.value = ApiReceiverState(
                lyric = lyric,
                index = index,
                position = position,
                speed = 1f,
                playbackState = playbackState,
                source = SOURCE_MOCK,
                eventType = eventType,
                receiveTime = time,
                packetSeq = seq,
                fullCount = fullPackets.get(),
                stateCount = statePackets.get(),
            )
        }
    }
}

internal data class ApiReceiverState(
    val lyric: Lyric? = null,
    val index: Int = -1,
    val position: Long = 0L,
    val speed: Float = 1f,
    val playbackState: PlaybackState? = null,
    val source: String? = null,
    val eventType: String? = null,
    val receiveTime: String? = null,
    val packetSeq: Int = 0,
    val fullCount: Int = 0,
    val stateCount: Int = 0,
    val positionTimestamp: Long = SystemClock.elapsedRealtime(),
)
