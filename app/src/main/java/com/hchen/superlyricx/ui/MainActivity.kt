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

package com.hchen.superlyricx.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.hchen.superlyricapi.SuperLyric
import com.hchen.superlyricx.R
import com.hchen.superlyricx.ui.data.LocalGlassBackdrop
import com.hchen.superlyricx.ui.data.LocalHandlePagerChange
import com.hchen.superlyricx.ui.data.LocalPagerState
import com.hchen.superlyricx.ui.data.LocalPluginViewModel
import com.hchen.superlyricx.ui.data.LocalViewModel
import com.hchen.superlyricx.ui.data.LocalWideScreenChrome
import com.hchen.superlyricx.ui.data.UIConstants
import com.hchen.superlyricx.ui.data.WideScreenChrome
import com.hchen.superlyricx.ui.effect.rememberBlurBackdrop
import com.hchen.superlyricx.ui.navigation.AppRoute
import com.hchen.superlyricx.ui.navigation.LocalNavigator
import com.hchen.superlyricx.ui.navigation.Navigator
import com.hchen.superlyricx.ui.screen.AboutLayout
import com.hchen.superlyricx.ui.screen.ApiLayout
import com.hchen.superlyricx.ui.screen.BlacklistLayout
import com.hchen.superlyricx.ui.screen.HomeLayout
import com.hchen.superlyricx.ui.screen.PluginsLayout
import com.hchen.superlyricx.ui.viewmodel.MainViewModel
import com.hchen.superlyricx.ui.viewmodel.MainViewModelFactory
import com.hchen.superlyricx.ui.viewmodel.PluginViewModel
import com.hchen.superlyricx.ui.viewmodel.PluginViewModelFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Badge
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.glass.GlassNavigationBar
import top.yukonga.miuix.kmp.glass.GlassNavigationItem
import top.yukonga.miuix.kmp.glass.GlassNavigationRail
import top.yukonga.miuix.kmp.glass.GlassNavigationRailDefaults
import top.yukonga.miuix.kmp.glass.rememberGlassNavigationRailState
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.GridView
import top.yukonga.miuix.kmp.icon.symbol.Home
import top.yukonga.miuix.kmp.icon.symbol.Info
import top.yukonga.miuix.kmp.icon.symbol.Music
import top.yukonga.miuix.kmp.nav.core.NavCornerClipMode
import top.yukonga.miuix.kmp.nav.core.NavDisplay
import top.yukonga.miuix.kmp.nav.core.NavDisplayEffects
import top.yukonga.miuix.kmp.nav.core.rememberNavBackStack
import top.yukonga.miuix.kmp.nav.core.rememberNavSystemCornerRadius
import top.yukonga.miuix.kmp.nav.transition.NavSwipeDirection
import top.yukonga.miuix.kmp.nav.transition.NavTransitions
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import top.yukonga.miuix.kmp.theme.ThemeController

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels {
        MainViewModelFactory(Application.getAppContext())
    }

    private val pluginViewModel: PluginViewModel by viewModels {
        PluginViewModelFactory(Application.getAppContext())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.isNavigationBarContrastEnforced = false
        setContent { App() }
    }

    @Composable
    private fun App() {
        val pagerState = rememberPagerState(pageCount = { UIConstants.PAGE_COUNT })
        val coroutineScope = rememberCoroutineScope()
        val themeController = remember { ThemeController(ColorSchemeMode.System) }
        val handlePagerChange: (Boolean, Int) -> Unit = remember(pagerState, coroutineScope) {
            { isWideScreen, page ->
                coroutineScope.launch {
                    if (isWideScreen) pagerState.scrollToPage(page)
                    else pagerState.animateScrollToPage(page)
                }
            }
        }

        val backStack = rememberNavBackStack<AppRoute>(AppRoute.Main)
        val navigator = remember(backStack) { Navigator(backStack) }

        var showUnavailable by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            if (!withContext(Dispatchers.IO) { SuperLyric.isAvailable() }) showUnavailable = true
        }

        CompositionLocalProvider(
            LocalViewModel provides viewModel,
            LocalPluginViewModel provides pluginViewModel,
            LocalPagerState provides pagerState,
            LocalHandlePagerChange provides handlePagerChange,
            LocalNavigator provides navigator,
        ) {
            MiuixTheme(controller = themeController) {
                val navCornerRadius = rememberNavSystemCornerRadius()
                val surfaceColor = colorScheme.surface
                val effects = remember(navCornerRadius, surfaceColor) {
                    NavDisplayEffects(
                        enableCornerClip = true,
                        cornerClipRadius = navCornerRadius,
                        cornerClipMode = NavCornerClipMode.Leading,
                        dimAmount = 0.5f,
                        blockInputDuringTransition = true,
                        backdropColor = surfaceColor,
                    )
                }
                val swipeBackDirection = if (LocalLayoutDirection.current == LayoutDirection.Rtl) {
                    NavSwipeDirection.RightToLeft
                } else {
                    NavSwipeDirection.LeftToRight
                }
                val layoutDirection = LocalLayoutDirection.current
                val safeHorizontalPadding = WindowInsets.displayCutout
                    .union(WindowInsets.navigationBars)
                    .asPaddingValues()
                val safeStart = safeHorizontalPadding.calculateStartPadding(layoutDirection)
                val safeEnd = safeHorizontalPadding.calculateEndPadding(layoutDirection)
                val safeTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val isWideScreen = UIConstants.isWideScreen(maxWidth.value, maxHeight.value)
                    if (isWideScreen) {
                        WideScreenHost(
                            backStack = backStack,
                            navigator = navigator,
                            effects = effects,
                            swipeBackDirection = swipeBackDirection,
                            safeStart = safeStart,
                            safeEnd = safeEnd,
                            safeTop = safeTop,
                            showUnavailable = showUnavailable,
                            onDismissUnavailable = { showUnavailable = false },
                        )
                    } else {
                        val compactChrome = remember(safeStart, safeEnd) {
                            WideScreenChrome(
                                contentStartPadding = { safeStart },
                                contentEndPadding = { safeEnd },
                            )
                        }
                        CompositionLocalProvider(LocalWideScreenChrome provides compactChrome) {
                            NavDisplay(
                                backStack = backStack,
                                modifier = Modifier.fillMaxSize(),
                                onBack = { navigator.pop() },
                                transition = NavTransitions.MiuixDefault,
                                effects = effects,
                            ) {
                                entry<AppRoute.Main>(swipeDismiss = swipeBackDirection) {
                                    CompactScreenLayout(
                                        showUnavailable = showUnavailable,
                                        onDismissUnavailable = { showUnavailable = false },
                                    )
                                }
                                entry<AppRoute.Blacklist>(swipeDismiss = swipeBackDirection) {
                                    BlacklistLayout()
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun CompactScreenLayout(
        showUnavailable: Boolean,
        onDismissUnavailable: () -> Unit,
        modifier: Modifier = Modifier,
    ) {
        val pagerState = LocalPagerState.current
        val handlePagerChange = LocalHandlePagerChange.current
        val pluginUiState by LocalPluginViewModel.current.state.collectAsState()
        val updatableCount = pluginUiState.updatableCount
        val backdrop = rememberBlurBackdrop()
        val blurActive = backdrop != null
        val labels = navigationItems.map { stringResource(it.labelRes) }
        val glassItems = remember(labels, updatableCount) {
            navigationItems.mapIndexed { idx, item ->
                val countBadge: (@Composable () -> Unit)? = if (item.index == 1 && updatableCount > 0) {
                    {
                        Badge {
                            Text(if (updatableCount > 99) "99+" else updatableCount.toString())
                        }
                    }
                } else {
                    null
                }
                GlassNavigationItem(
                    icon = item.icon,
                    label = labels[idx],
                    badge = countBadge,
                )
            }
        }

        Scaffold(
            modifier = modifier.fillMaxSize(),
            bottomBar = {
                GlassNavigationBar(
                    items = glassItems,
                    selectedIndex = pagerState.currentPage,
                    onSelect = { handlePagerChange(false, it) },
                    backdrop = if (blurActive) backdrop else null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp),
                )
            },
        ) { paddingValues ->
            CompositionLocalProvider(LocalGlassBackdrop provides backdrop) {
                Box(modifier = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier) {
                    UiContent(
                        paddingValues = PaddingValues(
                            top = paddingValues.calculateTopPadding(),
                            bottom = paddingValues.calculateBottomPadding(),
                        ),
                        isWideScreen = false,
                    )
                }
            }
            ServiceUnavailableDialog(
                show = showUnavailable,
                backdrop = backdrop,
                onDismiss = onDismissUnavailable,
            )
        }
    }

    @Composable
    private fun WideScreenHost(
        backStack: top.yukonga.miuix.kmp.nav.core.NavBackStack,
        navigator: Navigator,
        effects: NavDisplayEffects,
        swipeBackDirection: NavSwipeDirection,
        safeStart: Dp,
        safeEnd: Dp,
        safeTop: Dp,
        showUnavailable: Boolean,
        onDismissUnavailable: () -> Unit,
        modifier: Modifier = Modifier,
    ) {
        val pagerState = LocalPagerState.current
        val handlePagerChange = LocalHandlePagerChange.current
        val pluginUiState by LocalPluginViewModel.current.state.collectAsState()
        val updatableCount = pluginUiState.updatableCount
        val backdrop = rememberBlurBackdrop()
        val blurActive = backdrop != null
        val railState = rememberGlassNavigationRailState(initialExpanded = false)
        val labels = navigationItems.map { stringResource(it.labelRes) }
        val glassItems = remember(labels, updatableCount) {
            navigationItems.mapIndexed { idx, item ->
                val countBadge: (@Composable () -> Unit)? = if (item.index == 1 && updatableCount > 0) {
                    {
                        Badge {
                            Text(if (updatableCount > 99) "99+" else updatableCount.toString())
                        }
                    }
                } else {
                    null
                }
                GlassNavigationItem(
                    icon = item.icon,
                    label = labels[idx],
                    badge = countBadge,
                )
            }
        }
        val wideChrome = remember(railState, safeStart, safeEnd, safeTop) {
            val railTopExtra = (GlassNavigationRailDefaults.MinTopInset - safeTop).coerceAtLeast(0.dp)
            val capsuleClearance = railTopExtra +
                GlassNavigationRailDefaults.CollapsedTop +
                GlassNavigationRailDefaults.CollapsedHeight +
                4.dp
            WideScreenChrome(
                contentStartPadding = {
                    safeStart + (GlassNavigationRailDefaults.Margin + GlassNavigationRailDefaults.ExpandedWidth) * railState.progress
                },
                contentEndPadding = { safeEnd },
                searchTopPadding = { capsuleClearance * (1f - railState.progress) },
                titleAlpha = { railState.progress },
                centerObstructionStart = {
                    if (!railState.expanded && railState.collapsedWidth > 0.dp) {
                        railState.collapsedStart
                    } else {
                        Dp.Unspecified
                    }
                },
                isRailAnimating = {
                    val p = railState.progress
                    p > 0.001f && p < 0.999f
                },
            )
        }

        Scaffold(modifier = modifier.fillMaxSize(), popupHost = {}) { innerPadding ->
            CompositionLocalProvider(
                LocalGlassBackdrop provides backdrop,
                LocalWideScreenChrome provides wideChrome,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(colorScheme.surface),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier),
                    ) {
                        NavDisplay(
                            backStack = backStack,
                            modifier = Modifier.fillMaxSize(),
                            onBack = { navigator.pop() },
                            transition = NavTransitions.MiuixDefault,
                            effects = effects,
                        ) {
                            entry<AppRoute.Main>(swipeDismiss = swipeBackDirection) {
                                val mainChrome = remember(wideChrome, navigator) {
                                    wideChrome.whenHidden { navigator.backStack.lastOrNull() != AppRoute.Main }
                                }
                                CompositionLocalProvider(LocalWideScreenChrome provides mainChrome) {
                                    UiContent(
                                        paddingValues = PaddingValues(
                                            top = innerPadding.calculateTopPadding(),
                                            bottom = innerPadding.calculateBottomPadding(),
                                        ),
                                        isWideScreen = true,
                                    )
                                }
                            }
                            entry<AppRoute.Blacklist>(swipeDismiss = swipeBackDirection) {
                                val blacklistChrome = remember(wideChrome, navigator) {
                                    wideChrome.whenHidden { navigator.backStack.lastOrNull() != AppRoute.Blacklist }
                                }
                                CompositionLocalProvider(LocalWideScreenChrome provides blacklistChrome) {
                                    BlacklistLayout()
                                }
                            }
                        }
                    }
                    GlassNavigationRail(
                        items = glassItems,
                        selectedIndex = pagerState.currentPage,
                        onSelect = { target ->
                            if (navigator.backStack.lastOrNull() !is AppRoute.Main) {
                                navigator.popToMain()
                            }
                            handlePagerChange(railState.expanded, target)
                        },
                        backdrop = if (blurActive) backdrop else null,
                        state = railState,
                    )
                }
                ServiceUnavailableDialog(
                    show = showUnavailable,
                    backdrop = backdrop,
                    onDismiss = onDismissUnavailable,
                )
            }
        }
    }

    @Composable
    private fun ServiceUnavailableDialog(
        show: Boolean,
        backdrop: Backdrop?,
        onDismiss: () -> Unit,
    ) {
        val haptic = LocalHapticFeedback.current
        GlassDialog(
            show = show,
            backdrop = backdrop,
            title = stringResource(R.string.warn),
            summary = stringResource(R.string.service_unavailable),
            onDismissRequest = onDismiss,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                GlassDialogButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f),
                    role = GlassDialogButtonRole.Primary,
                ) {
                    Text(
                        text = stringResource(android.R.string.ok),
                        style = MiuixTheme.textStyles.button,
                    )
                }
            }
        }
    }

    @Composable
    private fun UiContent(
        paddingValues: PaddingValues,
        modifier: Modifier = Modifier,
        isWideScreen: Boolean = false,
    ) {
        val pagerState = LocalPagerState.current
        val baseChrome = LocalWideScreenChrome.current
        HorizontalPager(
            modifier = modifier.fillMaxSize(),
            state = pagerState,
            beyondViewportPageCount = 1,
            userScrollEnabled = false,
            verticalAlignment = Alignment.Top,
            overscrollEffect = null,
        ) { page ->
            val pageChrome = remember(baseChrome, pagerState, page) {
                baseChrome.whenHidden {
                    pagerState.currentPage != page && pagerState.targetPage != page
                }
            }
            CompositionLocalProvider(LocalWideScreenChrome provides pageChrome) {
                when (page) {
                    UIConstants.HOME_PAGE_INDEX -> HomeLayout(paddingValues, isWideScreen = isWideScreen)
                    UIConstants.PLUGINS_PAGE_INDEX -> PluginsLayout(paddingValues, isWideScreen = isWideScreen)
                    UIConstants.API_PAGE_INDEX -> ApiLayout(paddingValues)
                    UIConstants.ABOUT_PAGE_INDEX -> AboutLayout(paddingValues, isWideScreen = isWideScreen)
                }
            }
        }
    }

    private data class NavigationItemData(
        val index: Int,
        val labelRes: Int,
        val icon: ImageVector,
    )

    private val navigationItems by lazy {
        listOf(
            NavigationItemData(UIConstants.HOME_PAGE_INDEX, R.string.home, MiuixIcons.Symbol.Home.toImageVector()),
            NavigationItemData(UIConstants.PLUGINS_PAGE_INDEX, R.string.plugins, MiuixIcons.Symbol.GridView.toImageVector()),
            NavigationItemData(UIConstants.API_PAGE_INDEX, R.string.api, MiuixIcons.Symbol.Music.toImageVector()),
            NavigationItemData(UIConstants.ABOUT_PAGE_INDEX, R.string.about, MiuixIcons.Symbol.Info.toImageVector()),
        )
    }
}
