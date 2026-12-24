package com.hchen.superlyricx.ui.screen

import android.annotation.SuppressLint
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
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
import androidx.compose.ui.unit.dp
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
import com.hchen.superlyricx.ui.effect.rememberBlurBackdrop
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassIconDropdownMenu
import top.yukonga.miuix.kmp.glass.glassPopupAnchor
import top.yukonga.miuix.kmp.glass.glassPopupAnchorContent
import top.yukonga.miuix.kmp.glass.rememberGlassPopupAnchor
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Tune
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

@Composable
@SuppressLint("LocalContextGetResourceValueCall")
fun ApiLayout(
    paddingValues: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val pagerState = LocalPagerState.current
    val isApiPageVisible = pagerState.currentPage == UIConstants.API_PAGE_INDEX
    val debugMenuAnchor = rememberGlassPopupAnchor()
    var showDebugMenu by remember { mutableStateOf(false) }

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
    val tuneIcon = remember { MiuixIcons.Symbol.Tune.toImageVector() }

    val debugEntries = remember(paused) {
        listOf(
            DropdownEntry(
                items = listOf(
                    DropdownItem(
                        text = context.getString(R.string.api_debug_short_inject),
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                            ApiReceiverManager.injectMockLyric()
                            Toast.makeText(context, R.string.api_debug_injected_full_toast, Toast.LENGTH_SHORT).show()
                        },
                    ),
                    DropdownItem(
                        text = context.getString(R.string.api_debug_short_next_line),
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                            ApiReceiverManager.advanceMockProgress()
                        },
                    ),
                    DropdownItem(
                        text = context.getString(R.string.api_debug_short_next_word),
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                            ApiReceiverManager.advanceMockWordProgress(400)
                        },
                    ),
                    DropdownItem(
                        text = context.getString(R.string.api_debug_short_stop),
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                            ApiReceiverManager.injectMockStop()
                            Toast.makeText(context, R.string.api_debug_injected_stop_toast, Toast.LENGTH_SHORT).show()
                        },
                    ),
                    DropdownItem(
                        text = context.getString(R.string.api_debug_short_pull),
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                            ApiReceiverManager.pullLatest { ok ->
                                Toast.makeText(
                                    context,
                                    if (ok) R.string.api_debug_pull_success else R.string.api_debug_pull_no_data,
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        },
                    ),
                    DropdownItem(
                        text = context.getString(R.string.api_debug_short_reset),
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                            ApiReceiverManager.reset()
                            Toast.makeText(context, R.string.api_debug_reset_toast, Toast.LENGTH_SHORT).show()
                        },
                    ),
                ),
            ),
            DropdownEntry(
                items = listOf(
                    DropdownItem(
                        text = context.getString(
                            if (paused) R.string.api_debug_resume_listen else R.string.api_debug_pause_listen
                        ),
                        selected = paused,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                            ApiReceiverManager.pausedFlow.value = !paused
                        },
                    ),
                ),
            ),
        )
    }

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
    val menuBackdrop = rememberBlurBackdrop()
    val collapsed by remember { derivedStateOf { scrollProgress >= 0.85f } }
    val blurActive by remember(barBackdrop) { derivedStateOf { barBackdrop != null && scrollProgress >= 0.85f } }
    val barColor = if (blurActive) Color.Transparent else if (collapsed) colorScheme.surface else Color.Transparent
    val titleColor = colorScheme.onSurface.copy(alpha = ((scrollProgress - 0.35f) / 0.5f).coerceIn(0f, 1f))
    val isDark = isSystemInDarkTheme()
    val cardBlend = cardBlendColors(isDark)
    val density = LocalDensity.current
    val viewportHeightDp by remember {
        derivedStateOf { with(density) { lazyListState.layoutInfo.viewportSize.height.toDp() } }
    }
    val allLyrics = state.lyric?.lines
    val currentIndex = state.index

    Box(modifier = modifier.fillMaxSize()) {
        // Record pageBackdrop ONLY around the page + top bar (strictly excluding GlassIconDropdownMenu)
        // so the glass dropdown samples the live page without self-sampling into transparency.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(if (menuBackdrop != null) Modifier.layerBackdrop(menuBackdrop) else Modifier)
        ) {
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                popupHost = {},
                topBar = {
                    BlurredBar(backdrop = barBackdrop, blurEnabled = blurActive) {
                        SmallTopAppBar(
                            title = stringResource(R.string.api),
                            scrollBehavior = scrollBehavior,
                            color = barColor,
                            titleColor = titleColor,
                            defaultWindowInsetsPadding = false,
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
                        dynamicBackground = isApiPageVisible,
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
                            ApiLyricPlayerView(
                                state = state,
                                currentIndex = currentIndex,
                                allLyrics = allLyrics,
                                paused = paused,
                                isPageVisible = isApiPageVisible,
                            )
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

            // Placed outside SmallTopAppBar/BlurredBar so GlassIconButton's floating shadow is never clipped.
            GlassIconButton(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
                    showDebugMenu = !showDebugMenu
                },
                backdrop = barBackdrop,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(top = 6.dp, end = 12.dp)
                    .glassPopupAnchor(debugMenuAnchor, 20.dp),
            ) {
                Icon(
                    imageVector = tuneIcon,
                    contentDescription = stringResource(R.string.api_debug),
                    tint = colorScheme.onSurface,
                    modifier = Modifier.glassPopupAnchorContent(debugMenuAnchor),
                )
            }
        }

        GlassIconDropdownMenu(
            show = showDebugMenu,
            onDismissRequest = { showDebugMenu = false },
            anchor = debugMenuAnchor,
            anchorContent = {
                Icon(
                    imageVector = tuneIcon,
                    contentDescription = stringResource(R.string.api_debug),
                    tint = colorScheme.onSurface,
                )
            },
            entries = debugEntries,
            backdrop = menuBackdrop,
            collapseOnSelection = false,
        )
    }
}
