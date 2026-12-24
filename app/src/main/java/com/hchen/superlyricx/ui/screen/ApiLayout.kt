package com.hchen.superlyricx.ui.screen

import android.annotation.SuppressLint
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.hchen.superlyricx.R
import com.hchen.superlyricx.ui.data.LocalPagerState
import com.hchen.superlyricx.ui.data.UIConstants
import com.hchen.superlyricx.ui.effect.BgEffectBackground
import com.hchen.superlyricx.ui.effect.BgEffectTheme
import com.hchen.superlyricx.ui.effect.BlurredBar
import com.hchen.superlyricx.ui.effect.cardBlendColors
import com.hchen.superlyricx.ui.effect.cardBlur
import com.hchen.superlyricx.ui.effect.rememberBlurBackdrop
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.blur.BlendColorEntry
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Close
import top.yukonga.miuix.kmp.icon.extended.Tune
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

@Composable
@SuppressLint("LocalContextGetResourceValueCall")
fun ApiLayout(
    paddingValues: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val pagerState = LocalPagerState.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> ApiReceiverManager.ensureRegistered()
                Lifecycle.Event.ON_STOP -> ApiReceiverManager.unregister()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            ApiReceiverManager.unregister()
        }
    }

    LaunchedEffect(pagerState.currentPage) {
        if (pagerState.currentPage == UIConstants.API_PAGE_INDEX) {
            ApiReceiverManager.ensureRegistered()
        }
    }

    val state by ApiReceiverManager.receiverFlow.collectAsState()
    val paused by ApiReceiverManager.pausedFlow.collectAsState()
    var isDebugPanelVisible by remember { mutableStateOf(false) }

    val scrollBehavior = MiuixScrollBehavior()
    val lazyListState = rememberLazyListState()
    val scrollProgress by remember {
        derivedStateOf {
            if (lazyListState.firstVisibleItemIndex > 0) 1f
            else {
                val spacer = lazyListState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "panelSpacer" }
                if (spacer != null && spacer.size > 0) {
                    (lazyListState.firstVisibleItemScrollOffset.toFloat() / spacer.size).coerceIn(0f, 1f)
                } else 0f
            }
        }
    }

    val backdrop = rememberBlurBackdrop()
    val barBackdrop = rememberBlurBackdrop()
    val collapsed by remember { derivedStateOf { scrollProgress >= 0.85f } }
    val blurActive by remember(barBackdrop) { derivedStateOf { barBackdrop != null && scrollProgress >= 0.85f } }
    val barColor = if (blurActive) Color.Transparent else if (collapsed) colorScheme.surface else Color.Transparent
    val titleColor = colorScheme.onSurface.copy(alpha = ((scrollProgress - 0.35f) / 0.5f).coerceIn(0f, 1f))
    val cardBlend = cardBlendColors(isSystemInDarkTheme())
    val density = LocalDensity.current
    val viewportHeightDp by remember {
        derivedStateOf { with(density) { lazyListState.layoutInfo.viewportSize.height.toDp() } }
    }
    val allLyrics = state.lyric?.lines
    val currentIndex = state.index

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            BlurredBar(backdrop = barBackdrop, blurEnabled = blurActive) {
                SmallTopAppBar(
                    title = stringResource(R.string.api),
                    scrollBehavior = scrollBehavior,
                    color = barColor,
                    titleColor = titleColor,
                    defaultWindowInsetsPadding = false,
                    actions = {
                        IconButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
                                scope.launch {
                                    lazyListState.animateScrollToItem(1)
                                    isDebugPanelVisible = !isDebugPanelVisible
                                }
                            }
                        ) {
                            Icon(MiuixIcons.Tune, contentDescription = stringResource(R.string.api_debug), tint = colorScheme.onSurface)
                        }
                    },
                )
            }
        },
    ) { pv ->
        val topBarPadding = pv.calculateTopPadding()
        val spacerHeightDp by remember(viewportHeightDp, topBarPadding) {
            derivedStateOf {
                val total = viewportHeightDp - paddingValues.calculateBottomPadding()
                (total - topBarPadding - 110.dp).coerceAtLeast(100.dp)
            }
        }
        val isPanelCollapsed by remember { derivedStateOf { scrollProgress <= 0.01f } }

        Box(modifier = if (barBackdrop != null) Modifier.layerBackdrop(barBackdrop) else Modifier) {
            BgEffectBackground(
                dynamicBackground = pagerState.currentPage == UIConstants.API_PAGE_INDEX,
                isOs3Effect = true,
                effectTheme = BgEffectTheme.SUNSET,
                isFullSize = false,
                modifier = Modifier.fillMaxSize(),
                bgModifier = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier,
                alpha = { 1f - scrollProgress },
            ) {
                val lyricAlpha = (1f - scrollProgress * 1.8f).coerceIn(0f, 1f)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = topBarPadding)
                        .height(spacerHeightDp)
                        .padding(horizontal = 24.dp)
                        .zIndex(if (isPanelCollapsed) 1f else 0f)
                        .graphicsLayer {
                            alpha = lyricAlpha
                            scaleX = 1f - (scrollProgress * 0.05f)
                            scaleY = 1f - (scrollProgress * 0.05f)
                        }
                ) {
                    ApiLyricPlayerView(state = state, currentIndex = currentIndex, allLyrics = allLyrics, paused = paused)
                }

                LazyColumn(
                    state = lazyListState,
                    contentPadding = PaddingValues(top = topBarPadding, bottom = paddingValues.calculateBottomPadding() + 24.dp),
                    modifier = Modifier.fillMaxSize().scrollEndHaptic().overScrollVertical(),
                    overscrollEffect = null,
                ) {
                    item(key = "panelSpacer") {
                        Spacer(Modifier.fillMaxWidth().height(spacerHeightDp))
                    }
                    item(key = "panelContent") {
                        val panelBgAlpha = ((scrollProgress - 0.04f) / 0.20f).coerceIn(0f, 1f)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = viewportHeightDp - topBarPadding)
                                .background(
                                    if (panelBgAlpha > 0f) colorScheme.surface.copy(alpha = panelBgAlpha * 0.95f) else Color.Transparent,
                                    shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                                )
                                .padding(top = if (panelBgAlpha > 0f) 4.dp else 0.dp)
                        ) {
                            Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                                Spacer(Modifier.height(10.dp))
                                Box(
                                    modifier = Modifier
                                        .width(36.dp)
                                        .height(4.dp)
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(colorScheme.onSurfaceVariantSummary.copy(alpha = 0.4f))
                                )
                                Spacer(Modifier.height(10.dp))
                            }
                            ApiPanelPeekHeader(
                                state = state,
                                paused = paused,
                                backdrop = backdrop,
                                cardBlend = cardBlend,
                                onClick = {
                                    scope.launch {
                                        lazyListState.animateScrollToItem(if (lazyListState.firstVisibleItemIndex == 0) 1 else 0)
                                    }
                                },
                            )
                            AnimatedVisibility(
                                visible = isDebugPanelVisible,
                                enter = fadeIn() + expandVertically(expandFrom = Alignment.Top),
                                exit = fadeOut() + shrinkVertically(shrinkTowards = Alignment.Top),
                            ) {
                                Column {
                                    Spacer(Modifier.height(12.dp))
                                    ApiDebugPanel(
                                        paused = paused,
                                        backdrop = backdrop,
                                        cardBlend = cardBlend,
                                        onClose = { isDebugPanelVisible = false },
                                    )
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                            ApiMonitorSummaryCard(state = state, backdrop = backdrop, cardBlend = cardBlend)
                            Spacer(Modifier.height(12.dp))
                            ApiMediaMetadataCard(state = state, backdrop = backdrop, cardBlend = cardBlend)
                            Spacer(Modifier.height(12.dp))
                            ApiCurrentLineCard(state = state, backdrop = backdrop, cardBlend = cardBlend)
                            if (!allLyrics.isNullOrEmpty()) {
                                Spacer(Modifier.height(12.dp))
                                ApiAllLyricsOverviewCard(allLyrics = allLyrics, currentIndex = currentIndex, backdrop = backdrop, cardBlend = cardBlend)
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ApiDebugPanel(
    paused: Boolean,
    backdrop: LayerBackdrop?,
    cardBlend: List<BlendColorEntry>,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val actionColors = ButtonDefaults.textButtonColors(
        color = colorScheme.secondaryContainer,
        textColor = colorScheme.onSecondaryContainer,
    )
    val actionPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp)
    val actionTextStyle = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium)

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .cardBlur(backdrop = backdrop, cardBlend = cardBlend),
        colors = CardDefaults.defaultColors(color = if (backdrop != null) Color.Transparent else colorScheme.surfaceContainer),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.api_debug_and_test), modifier = Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = colorScheme.onSecondaryContainer)
                IconButton(onClick = onClose, modifier = Modifier.size(32.dp)) {
                    Icon(MiuixIcons.Close, contentDescription = stringResource(android.R.string.cancel), tint = colorScheme.onSecondaryContainer, modifier = Modifier.size(18.dp))
                }
            }
            Spacer(Modifier.height(6.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                TextButton(
                    text = stringResource(R.string.api_debug_short_inject),
                    minWidth = 0.dp, minHeight = 32.dp, cornerRadius = 12.dp,
                    insideMargin = actionPadding, textStyle = actionTextStyle, colors = actionColors,
                    onClick = {
                        ApiReceiverManager.injectMockLyric()
                        Toast.makeText(context, R.string.api_debug_injected_full_toast, Toast.LENGTH_SHORT).show()
                    },
                )
                TextButton(
                    text = stringResource(R.string.api_debug_short_next_line),
                    minWidth = 0.dp, minHeight = 32.dp, cornerRadius = 12.dp,
                    insideMargin = actionPadding, textStyle = actionTextStyle, colors = actionColors,
                    onClick = { ApiReceiverManager.advanceMockProgress() },
                )
                TextButton(
                    text = stringResource(R.string.api_debug_short_next_word),
                    minWidth = 0.dp, minHeight = 32.dp, cornerRadius = 12.dp,
                    insideMargin = actionPadding, textStyle = actionTextStyle, colors = actionColors,
                    onClick = { ApiReceiverManager.advanceMockWordProgress(400) },
                )
                TextButton(
                    text = stringResource(R.string.api_debug_short_stop),
                    minWidth = 0.dp, minHeight = 32.dp, cornerRadius = 12.dp,
                    insideMargin = actionPadding, textStyle = actionTextStyle, colors = actionColors,
                    onClick = {
                        ApiReceiverManager.injectMockStop()
                        Toast.makeText(context, R.string.api_debug_injected_stop_toast, Toast.LENGTH_SHORT).show()
                    },
                )
                TextButton(
                    text = stringResource(R.string.api_debug_short_pull),
                    minWidth = 0.dp, minHeight = 32.dp, cornerRadius = 12.dp,
                    insideMargin = actionPadding, textStyle = actionTextStyle, colors = actionColors,
                    onClick = {
                        ApiReceiverManager.pullLatest { ok ->
                            Toast.makeText(context, if (ok) R.string.api_debug_pull_success else R.string.api_debug_pull_no_data, Toast.LENGTH_SHORT).show()
                        }
                    },
                )
                TextButton(
                    text = stringResource(R.string.api_debug_short_reset),
                    minWidth = 0.dp, minHeight = 32.dp, cornerRadius = 12.dp,
                    insideMargin = actionPadding, textStyle = actionTextStyle, colors = actionColors,
                    onClick = {
                        ApiReceiverManager.reset()
                        Toast.makeText(context, R.string.api_debug_reset_toast, Toast.LENGTH_SHORT).show()
                    },
                )
            }
            Spacer(Modifier.height(8.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(colorScheme.secondaryContainer)
            ) {
                SwitchPreference(
                    checked = paused,
                    onCheckedChange = { ApiReceiverManager.pausedFlow.value = it },
                    title = stringResource(R.string.api_debug_pause_listen),
                    summary = stringResource(
                        if (paused) R.string.api_debug_pause_listen_summary_paused
                        else R.string.api_debug_pause_listen_summary_running
                    ),
                )
            }
        }
    }
}
