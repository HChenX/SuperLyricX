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
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.hchen.superlyricapi.model.Line
import com.hchen.superlyricapi.model.PlaybackState
import com.hchen.superlyricx.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Music
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import top.yukonga.miuix.kmp.utils.overScrollVertical

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ApiLyricPlayerView(
    state: ApiReceiverState,
    currentIndex: Int,
    allLyrics: List<Line>?,
    paused: Boolean = false,
    isPageVisible: Boolean = true,
) {
    val lyric = state.lyric
    val scope = rememberCoroutineScope()
    var isUserBrowsing by remember { mutableStateOf(false) }
    val lyricListState = rememberLazyListState()
    val isUserDragging by lyricListState.interactionSource.collectIsDraggedAsState()
    val musicIcon = remember { MiuixIcons.Symbol.Music.toImageVector() }

    LaunchedEffect(isUserDragging) {
        if (isUserDragging) isUserBrowsing = true
    }

    val isCurrentLineVisible by remember(allLyrics, currentIndex) {
        derivedStateOf {
            if (allLyrics.isNullOrEmpty() || currentIndex !in allLyrics.indices) return@derivedStateOf true
            lyricListState.layoutInfo.visibleItemsInfo.any { it.index == currentIndex }
        }
    }
    val showBackToCurrentLine by remember(isUserBrowsing, isCurrentLineVisible) {
        derivedStateOf { isUserBrowsing && !isCurrentLineVisible }
    }

    val playPos = remember { mutableLongStateOf(state.position) }
    val playbackSpeed = state.speed.takeIf { it.isFinite() && it > 0f } ?: 0f
    val lifecycleOwner = LocalLifecycleOwner.current

    LaunchedEffect(
        state.position,
        state.positionTimestamp,
        state.speed,
        paused,
        state.eventType,
        state.source,
        isPageVisible,
        lifecycleOwner,
    ) {
        if (!isPageVisible) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val basePos = state.position
            val baseWall = state.positionTimestamp
            val stateAllowsPlayback = state.playbackState == null || state.playbackState == PlaybackState.PLAYING
            val isStreamingPlaying = !paused &&
                (state.eventType == "FULL" || state.eventType == "STATE" || state.eventType == "PULL_LATEST") &&
                state.source != "MockDebugPublisher" &&
                lyric != null && stateAllowsPlayback && playbackSpeed > 0f

            if (!isStreamingPlaying) {
                playPos.longValue = basePos
                return@repeatOnLifecycle
            }
            val currentLine = allLyrics?.getOrNull(currentIndex) ?: lyric.lines.getOrNull(currentIndex)
            val lineEnd = currentLine?.end?.takeIf { it > basePos }
                ?: (lyric.duration.takeIf { it > 0L } ?: Long.MAX_VALUE)

            while (true) {
                val elapsed = (SystemClock.elapsedRealtime() - baseWall).coerceAtLeast(0L)
                val calculated = basePos + (elapsed.toDouble() * playbackSpeed).toLong()
                if (calculated >= lineEnd) {
                    playPos.longValue = lineEnd
                    break
                }
                playPos.longValue = calculated
                delay(20)
            }
        }
    }

    val lyricNestedScroll = remember {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset = available
        }
    }

    LaunchedEffect(lyric?.id) {
        isUserBrowsing = false
        if (!allLyrics.isNullOrEmpty() && currentIndex in allLyrics.indices) {
            lyricListState.scrollToItem(currentIndex)
        }
    }
    LaunchedEffect(isPageVisible) {
        if (isPageVisible && !allLyrics.isNullOrEmpty() && currentIndex in allLyrics.indices) {
            isUserBrowsing = false
            lyricListState.scrollToItem(currentIndex)
        }
    }
    LaunchedEffect(currentIndex) {
        if (allLyrics.isNullOrEmpty() || currentIndex !in allLyrics.indices || isUserDragging) return@LaunchedEffect
        isUserBrowsing = false
        lyricListState.animateScrollToItem(currentIndex)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
            Text(
                text = lyric?.title?.takeIf { it.isNotEmpty() } ?: stringResource(
                    if (state.eventType == "STOP" && state.playbackState == null) R.string.unknown_title else R.string.api_not_playing
                ),
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                color = colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val album = lyric?.album
            Text(
                text = "${lyric?.artist?.takeIf { it.isNotEmpty() } ?: stringResource(R.string.unknown_artist)}${if (!album.isNullOrEmpty()) " · $album" else ""}",
                fontSize = 14.sp,
                color = colorScheme.onSurfaceVariantSummary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Box(
                modifier = Modifier
                    .widthIn(max = 240.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(colorScheme.tertiaryContainer)
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            ) {
                Text(
                    text = state.source ?: "SuperLyric API",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = colorScheme.onTertiaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (!allLyrics.isNullOrEmpty()) {
            BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
                val totalHeight = maxHeight
                LazyColumn(
                    state = lyricListState,
                    userScrollEnabled = true,
                    contentPadding = PaddingValues(
                        top = (totalHeight * 0.32f).coerceAtLeast(60.dp),
                        bottom = (totalHeight * 0.55f).coerceAtLeast(120.dp),
                    ),
                    modifier = Modifier
                        .fillMaxSize()
                        .nestedScroll(lyricNestedScroll)
                        .overScrollVertical(),
                    verticalArrangement = Arrangement.spacedBy(22.dp),
                ) {
                    itemsIndexed(items = allLyrics, key = { index, line -> "${line.start}_$index" }) { index, line ->
                        val isActive = index == currentIndex
                        val scale by animateFloatAsState(
                            targetValue = if (isActive) 1.0f else 0.96f,
                            animationSpec = tween(durationMillis = 280),
                            label = "lyric_scale",
                        )
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .graphicsLayer {
                                    scaleX = scale
                                    scaleY = scale
                                    transformOrigin = TransformOrigin(0f, 0.5f)
                                }
                        ) {
                            val lineDuration = (line.end - line.start).coerceAtLeast(0L)
                            val timingText = if (line.start > 0 || line.end > 0) {
                                "${line.start}ms ~ ${line.end}ms (${lineDuration}ms)"
                            } else {
                                "0ms ~ 0ms"
                            }
                            Text(
                                text = timingText,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                color = if (isActive) colorScheme.primary.copy(alpha = 0.75f) else colorScheme.onSurface.copy(alpha = 0.28f),
                                modifier = Modifier.padding(bottom = 3.dp),
                            )

                            val words = line.words
                            if (isActive && !words.isNullOrEmpty()) {
                                val wordProgress by remember(words) {
                                    derivedStateOf {
                                        val pos = playPos.longValue
                                        val activeIdx = words.indexOfFirst { pos in it.start until it.end }
                                        val sungFlags = words.mapIndexed { idx, w ->
                                            if (activeIdx >= 0) idx < activeIdx else pos >= w.end
                                        }
                                        activeIdx to sungFlags
                                    }
                                }
                                val (activeWordIndex, sungWordFlags) = wordProgress
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    words.forEachIndexed { wIdx, word ->
                                        val isSinging = wIdx == activeWordIndex
                                        val isSung = sungWordFlags.getOrElse(wIdx) { false }
                                        Text(
                                            text = word.text,
                                            fontSize = 24.sp,
                                            fontWeight = if (isSinging || isSung) FontWeight.Bold else FontWeight.Medium,
                                            color = when {
                                                isSinging -> colorScheme.primary
                                                isSung -> colorScheme.primary.copy(alpha = 0.92f)
                                                else -> colorScheme.onSurface.copy(alpha = 0.42f)
                                            },
                                            lineHeight = 32.sp,
                                        )
                                    }
                                }

                                // Per-word timing strip migrated from SuperLyric
                                Spacer(Modifier.height(8.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    verticalArrangement = Arrangement.spacedBy(5.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    words.forEachIndexed { wIdx, word ->
                                        val wDuration = (word.end - word.start).coerceAtLeast(0L)
                                        val isWordSinging = wIdx == activeWordIndex
                                        val isWordSung = sungWordFlags.getOrElse(wIdx) { false }

                                        val stripBgColor = when {
                                            isWordSinging -> colorScheme.primaryContainer
                                            isWordSung -> colorScheme.secondaryVariant.copy(alpha = 0.65f)
                                            else -> Color.Transparent
                                        }
                                        val stripTextColor = when {
                                            isWordSinging -> colorScheme.onPrimaryContainer
                                            isWordSung -> colorScheme.onSecondaryVariant
                                            else -> colorScheme.onSurfaceVariantSummary.copy(alpha = 0.7f)
                                        }

                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(stripBgColor)
                                                .padding(horizontal = 4.dp, vertical = 2.dp),
                                        ) {
                                            Text(
                                                text = word.text.trim(),
                                                fontSize = 11.sp,
                                                fontWeight = if (isWordSinging) FontWeight.Bold else FontWeight.Normal,
                                                color = stripTextColor,
                                            )
                                            Text(
                                                text = "${wDuration}ms",
                                                fontSize = 9.sp,
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.Medium,
                                                color = stripTextColor.copy(alpha = 0.85f),
                                            )
                                        }
                                    }
                                }
                            } else {
                                Text(
                                    text = line.text,
                                    fontSize = if (isActive) 24.sp else 17.sp,
                                    fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                                    color = if (isActive) colorScheme.primary else colorScheme.onSurface.copy(alpha = 0.38f),
                                    textAlign = TextAlign.Start,
                                    lineHeight = if (isActive) 32.sp else 24.sp,
                                )
                            }
                            line.translation?.takeIf { it.isNotEmpty() }?.let { trans ->
                                Spacer(Modifier.height(4.dp))
                                Text(trans, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = colorScheme.primary.copy(alpha = 0.85f))
                            }
                            line.phonetic?.takeIf { it.isNotEmpty() }?.let { sec ->
                                Spacer(Modifier.height(2.dp))
                                Text(sec, fontSize = 12.sp, color = colorScheme.onSurfaceVariantSummary)
                            }
                        }
                    }
                }

                androidx.compose.animation.AnimatedVisibility(
                    visible = showBackToCurrentLine,
                    enter = fadeIn(tween(200)) + scaleIn(tween(200)),
                    exit = fadeOut(tween(200)) + scaleOut(tween(200)),
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp),
                ) {
                    Card(
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .clickable {
                                isUserBrowsing = false
                                scope.launch {
                                    if (currentIndex in allLyrics.indices) lyricListState.animateScrollToItem(currentIndex)
                                }
                            },
                        colors = CardDefaults.defaultColors(color = colorScheme.primaryContainer),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(musicIcon, contentDescription = null, tint = colorScheme.onPrimaryContainer, modifier = Modifier.size(14.dp))
                            Text(stringResource(R.string.api_back_to_current_line), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = colorScheme.onPrimaryContainer)
                        }
                    }
                }
            }
        } else {
            Box(modifier = Modifier.fillMaxSize().padding(bottom = 60.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Box(
                        modifier = Modifier.size(76.dp).clip(RoundedCornerShape(22.dp)).background(colorScheme.secondaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(musicIcon, contentDescription = "Music", tint = colorScheme.primary, modifier = Modifier.size(38.dp))
                    }
                    Spacer(Modifier.height(16.dp))
                    Text(stringResource(R.string.api_empty_lyrics_title), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = colorScheme.onSurface)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        stringResource(R.string.api_empty_lyrics_subtitle),
                        fontSize = 13.sp,
                        color = colorScheme.onSurfaceVariantSummary,
                        textAlign = TextAlign.Center,
                        lineHeight = 18.sp,
                    )
                }
            }
        }
    }
}
