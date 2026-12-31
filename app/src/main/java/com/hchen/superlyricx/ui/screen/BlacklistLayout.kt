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

import android.annotation.SuppressLint
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hchen.superlyricx.R
import com.hchen.superlyricx.data.BlacklistAppItem
import com.hchen.superlyricx.data.InstalledAppRepository
import com.hchen.superlyricx.service.config.SlxPrefs
import com.hchen.superlyricx.ui.data.LocalViewModel
import com.hchen.superlyricx.ui.data.LocalWideScreenChrome
import com.hchen.superlyricx.ui.data.UIConstants
import com.hchen.superlyricx.ui.data.wideScreenHorizontalPadding
import com.hchen.superlyricx.ui.data.wideScreenSearchPadding
import com.hchen.superlyricx.ui.effect.rememberBlurBackdrop
import com.hchen.superlyricx.ui.navigation.GlassBackNavigationIcon
import com.hchen.superlyricx.ui.navigation.LocalNavigator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.PullToRefresh
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassIconDropdownMenu
import top.yukonga.miuix.kmp.glass.GlassSearchOverlay
import top.yukonga.miuix.kmp.glass.GlassSearchOverlayDefaults
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.glass.glassPopupAnchor
import top.yukonga.miuix.kmp.glass.glassPopupAnchorContent
import top.yukonga.miuix.kmp.glass.glassSearchBarTransition
import top.yukonga.miuix.kmp.glass.rememberGlassPopupAnchor
import top.yukonga.miuix.kmp.glass.rememberGlassSearchBarAlpha
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.More
import top.yukonga.miuix.kmp.icon.symbol.Search
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

@Composable
@SuppressLint("LocalContextGetResourceValueCall")
fun BlacklistLayout(
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val navigator = LocalNavigator.current
    val viewModel = LocalViewModel.current
    val wideChrome = LocalWideScreenChrome.current
    val settings by viewModel.settings.collectAsState()
    val blacklisted = settings.blacklistedPackages

    val backdrop = rememberBlurBackdrop()
    val menuBackdrop = rememberBlurBackdrop()
    val blurActive = backdrop != null
    val scrollBehavior = MiuixScrollBehavior()
    val listState = rememberLazyListState()
    val isContentScrolled by remember(listState) {
        derivedStateOf { listState.canScrollBackward }
    }
    val searchListState = rememberLazyListState()

    var showAllApps by remember { mutableStateOf(false) }
    var searchExpanded by remember { mutableStateOf(false) }
    val searchBarAlpha by rememberGlassSearchBarAlpha(searchExpanded)
    var showMoreMenu by remember { mutableStateOf(false) }
    val moreMenuAnchor = rememberGlassPopupAnchor()

    // Snapshot of checked packages captured on page enter & pull-to-refresh so checked apps
    // automatically float to the top on enter/refresh without jumping mid-tap while toggling.
    var pinnedPackages by remember { mutableStateOf(blacklisted) }

    // Synchronously hydrate from the pre-warmed memory cache on frame 0 to avoid loading flicker
    // and mid-transition layout jumps during the miuix-nav slide-in animation.
    val initialCachedApps = remember {
        InstalledAppRepository.getCachedApps(
            blacklistedPackages = blacklisted,
            includeAllLaunchable = false,
        )
    }
    var apps by remember { mutableStateOf(initialCachedApps.orEmpty()) }
    var isLoading by remember { mutableStateOf(initialCachedApps == null) }
    var isRefreshing by remember { mutableStateOf(false) }

    fun reloadApps(forceRefresh: Boolean, showIndicator: Boolean) {
        scope.launch {
            val currentBlacklist = viewModel.settings.value.blacklistedPackages
            if (!forceRefresh) {
                val cached = InstalledAppRepository.getCachedApps(
                    blacklistedPackages = currentBlacklist,
                    includeAllLaunchable = showAllApps,
                )
                if (cached != null) {
                    apps = cached
                    isLoading = false
                    // Also check in background only if a hidden-launcher blacklisted pkg is missing.
                    val hasMissingBlacklisted = currentBlacklist.any { pkg ->
                        pkg !in SlxPrefs.PROTECTED_CORE_PACKAGES &&
                            cached.none { it.packageName == pkg }
                    }
                    if (!hasMissingBlacklisted) return@launch
                }
            }
            if (showIndicator) isRefreshing = true else if (apps.isEmpty()) isLoading = true
            // When cold-loading on first entry, let the miuix-nav push animation settle before
            // swapping in the full list so composition doesn't contend with the slide-in frames.
            if (!forceRefresh && apps.isEmpty()) {
                delay(240L)
            }
            val loaded = withContext(Dispatchers.IO) {
                InstalledAppRepository.loadApps(
                    context = context,
                    blacklistedPackages = currentBlacklist,
                    includeAllLaunchable = showAllApps,
                    forceRefresh = forceRefresh,
                )
            }
            if (forceRefresh) {
                pinnedPackages = currentBlacklist
            }
            apps = loaded
            isLoading = false
            isRefreshing = false
        }
    }

    LaunchedEffect(showAllApps) {
        reloadApps(forceRefresh = false, showIndicator = false)
    }

    val onToggleApp: (String, Boolean) -> Unit = remember(viewModel) {
        { pkg, checked ->
            viewModel.setPackageBlacklisted(pkg, checked)
        }
    }

    val searchIcon = remember { MiuixIcons.Symbol.Search.toImageVector(defaultSize = 28.dp) }
    val moreIcon = remember { MiuixIcons.Symbol.More.toImageVector(defaultSize = 28.dp) }
    val refreshTexts = listOf(
        stringResource(R.string.plugins_refresh_pull),
        stringResource(R.string.plugins_refresh_release),
        stringResource(R.string.plugins_refresh_loading),
        stringResource(R.string.plugins_refresh_complete),
    )

    val menuEntries = remember(showAllApps, blacklisted.isNotEmpty()) {
        buildList {
            add(
                DropdownEntry(
                    items = listOf(
                        DropdownItem(
                            text = context.getString(R.string.blacklist_show_all_apps),
                            selected = showAllApps,
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                                showAllApps = !showAllApps
                            },
                        ),
                    ),
                )
            )
            if (blacklisted.isNotEmpty()) {
                add(
                    DropdownEntry(
                        items = listOf(
                            DropdownItem(
                                text = context.getString(R.string.blacklist_clear_all),
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.Reject)
                                    viewModel.clearBlacklist()
                                    pinnedPackages = emptySet()
                                },
                            ),
                        ),
                    )
                )
            }
        }
    }

    val pinnedApps = remember(apps, pinnedPackages) {
        apps.filter { it.packageName in pinnedPackages }
    }
    val otherApps = remember(apps, pinnedPackages) {
        apps.filter { it.packageName !in pinnedPackages }
    }
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    val cardColor = CardDefaults.defaultColors().color
    val cardCorner = CardDefaults.CornerRadius

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(colorScheme.surface),
    ) {
        val isWideScreen = UIConstants.isWideScreen(maxWidth.value, maxHeight.value)
        // Only record the outer dropdown blur layer while the menu is open so normal scrolling
        // and miuix-nav transitions don't pay for two nested full-screen RenderEffect passes.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(if (menuBackdrop != null && showMoreMenu) Modifier.layerBackdrop(menuBackdrop) else Modifier),
        ) {
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                popupHost = {},
                topBar = {
                    GlassTopAppBar(
                        title = stringResource(R.string.blacklist_title),
                        isContentScrolled = isContentScrolled,
                        expandable = !isWideScreen,
                        progressiveBlur = blurActive,
                        backdrop = backdrop,
                        scrollBehavior = scrollBehavior,
                        defaultWindowInsetsPadding = false,
                        centerObstructionStart = wideChrome.centerObstructionStart(),
                        backgroundAlpha = { searchBarAlpha },
                        contentModifier = Modifier
                            .wideScreenHorizontalPadding(wideChrome)
                            .glassSearchBarTransition(
                                expanded = searchExpanded,
                                blurEnabled = blurActive,
                                barAlpha = { searchBarAlpha },
                            ),
                        navigationIcon = {
                            GlassBackNavigationIcon(onClick = { navigator.pop() })
                        },
                        actions = {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                GlassIconButton(
                                    onClick = { searchExpanded = true },
                                ) {
                                    Icon(
                                        imageVector = searchIcon,
                                        contentDescription = stringResource(R.string.blacklist_search),
                                        tint = colorScheme.onSurface,
                                    )
                                }
                                GlassIconButton(
                                    onClick = { showMoreMenu = !showMoreMenu },
                                    modifier = Modifier.glassPopupAnchor(moreMenuAnchor, 20.dp),
                                ) {
                                    Icon(
                                        imageVector = moreIcon,
                                        contentDescription = stringResource(R.string.blacklist_filter_options),
                                        tint = colorScheme.onSurface,
                                        modifier = Modifier.glassPopupAnchorContent(moreMenuAnchor),
                                    )
                                }
                            }
                        },
                    )
                },
            ) { pv ->
                val topPadding = pv.calculateTopPadding() + 4.dp
                val bottomPadding = navBarBottom + 16.dp

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier),
                ) {
                    PullToRefresh(
                        isRefreshing = isRefreshing,
                        onRefresh = { reloadApps(forceRefresh = true, showIndicator = true) },
                        contentPadding = PaddingValues(top = topPadding),
                        topAppBarScrollBehavior = scrollBehavior,
                        refreshTexts = refreshTexts,
                        modifier = Modifier
                            .fillMaxSize()
                            .wideScreenHorizontalPadding(wideChrome),
                    ) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .fillMaxSize()
                                .overScrollVertical(
                                    onOffsetChanged = { scrollBehavior.state.overscrollOffset = it },
                                )
                                .scrollEndHaptic()
                                .nestedScroll(scrollBehavior.nestedScrollConnection),
                            contentPadding = PaddingValues(top = topPadding, bottom = bottomPadding),
                            overscrollEffect = null,
                        ) {
                            item(key = "blacklist_hint") {
                                Card(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                ) {
                                    Text(
                                        text = stringResource(
                                            if (showAllApps) R.string.blacklist_hint_all
                                            else R.string.blacklist_hint_media
                                        ),
                                        fontSize = 12.sp,
                                        lineHeight = 17.sp,
                                        color = colorScheme.onSurfaceVariantSummary,
                                        modifier = Modifier.padding(14.dp),
                                    )
                                }
                            }

                            if (isLoading && apps.isEmpty()) {
                                item(key = "blacklist_loading") {
                                    BlacklistMessageCard(
                                        title = stringResource(R.string.blacklist_loading),
                                        summary = stringResource(R.string.blacklist_loading_summary),
                                    )
                                }
                            } else if (apps.isEmpty()) {
                                item(key = "blacklist_empty") {
                                    BlacklistMessageCard(
                                        title = stringResource(R.string.blacklist_empty),
                                        summary = stringResource(R.string.blacklist_empty_summary),
                                    )
                                }
                            } else {
                                if (pinnedApps.isNotEmpty()) {
                                    item(key = "hdr_pinned", contentType = "header") {
                                        SmallTitle(
                                            text = stringResource(R.string.blacklist_section_selected, pinnedApps.size),
                                            modifier = Modifier.padding(top = 6.dp),
                                        )
                                    }
                                    itemsIndexed(
                                        items = pinnedApps,
                                        key = { _, item -> "pinned_${item.packageName}" },
                                        contentType = { _, _ -> "app_row" },
                                    ) { index, item ->
                                        BlacklistGroupedCardRow(
                                            item = item,
                                            checked = item.packageName in blacklisted,
                                            isFirst = index == 0,
                                            isLast = index == pinnedApps.lastIndex,
                                            cardColor = cardColor,
                                            cornerRadius = cardCorner,
                                            onToggle = onToggleApp,
                                        )
                                    }
                                }

                                if (otherApps.isNotEmpty()) {
                                    item(key = "hdr_others", contentType = "header") {
                                        SmallTitle(
                                            text = stringResource(
                                                if (showAllApps) R.string.blacklist_section_all
                                                else R.string.blacklist_section_media,
                                                otherApps.size,
                                            ),
                                            modifier = Modifier.padding(top = 6.dp),
                                        )
                                    }
                                    itemsIndexed(
                                        items = otherApps,
                                        key = { _, item -> "other_${item.packageName}" },
                                        contentType = { _, _ -> "app_row" },
                                    ) { index, item ->
                                        BlacklistGroupedCardRow(
                                            item = item,
                                            checked = item.packageName in blacklisted,
                                            isFirst = index == 0,
                                            isLast = index == otherApps.lastIndex,
                                            cardColor = cardColor,
                                            cornerRadius = cardCorner,
                                            onToggle = onToggleApp,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        GlassIconDropdownMenu(
            show = showMoreMenu,
            onDismissRequest = { showMoreMenu = false },
            anchor = moreMenuAnchor,
            anchorContent = {
                Icon(
                    imageVector = moreIcon,
                    contentDescription = stringResource(R.string.blacklist_filter_options),
                    tint = colorScheme.onSurface,
                )
            },
            entries = menuEntries,
            backdrop = menuBackdrop,
            collapseOnSelection = true,
        )

        GlassSearchOverlay(
            expanded = searchExpanded,
            onDismissRequest = { searchExpanded = false },
            label = stringResource(R.string.blacklist_search_hint),
            modifier = Modifier.wideScreenSearchPadding(wideChrome),
            scrollOffset = {
                if (searchListState.firstVisibleItemIndex > 0) 200f
                else searchListState.firstVisibleItemScrollOffset.toFloat()
            },
            blurEnabled = blurActive,
        ) { query ->
            val trimmed = query.trim()
            val matched = remember(apps, pinnedPackages, trimmed) {
                val filtered = if (trimmed.isEmpty()) {
                    apps
                } else {
                    apps.filter { item ->
                        item.appName.contains(trimmed, ignoreCase = true) ||
                            item.packageName.contains(trimmed, ignoreCase = true)
                    }
                }
                filtered.sortedByDescending { it.packageName in pinnedPackages }
            }
            val searchTopInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() +
                GlassSearchOverlayDefaults.BarHeight +
                GlassSearchOverlayDefaults.VerticalPadding * 2 +
                8.dp

            LazyColumn(
                state = searchListState,
                modifier = Modifier
                    .fillMaxSize()
                    .overScrollVertical()
                    .scrollEndHaptic(),
                contentPadding = PaddingValues(top = searchTopInset, bottom = navBarBottom + 24.dp),
            ) {
                if (matched.isEmpty()) {
                    item(key = "blacklist_search_empty") {
                        BlacklistMessageCard(
                            title = stringResource(R.string.blacklist_search_empty),
                            summary = stringResource(R.string.blacklist_empty_summary),
                        )
                    }
                } else {
                    items(
                        items = matched,
                        key = { "search_${it.packageName}" },
                        contentType = { "app_row" },
                    ) { item ->
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                        ) {
                            BlacklistAppRow(
                                item = item,
                                checked = item.packageName in blacklisted,
                                onToggle = onToggleApp,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BlacklistGroupedCardRow(
    item: BlacklistAppItem,
    checked: Boolean,
    isFirst: Boolean,
    isLast: Boolean,
    cardColor: Color,
    cornerRadius: Dp,
    onToggle: (String, Boolean) -> Unit,
) {
    val shape = remember(isFirst, isLast, cornerRadius) {
        RoundedCornerShape(
            topStart = if (isFirst) cornerRadius else 0.dp,
            topEnd = if (isFirst) cornerRadius else 0.dp,
            bottomStart = if (isLast) cornerRadius else 0.dp,
            bottomEnd = if (isLast) cornerRadius else 0.dp,
        )
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .padding(bottom = if (isLast) 10.dp else 0.dp)
            .clip(shape)
            .background(cardColor),
    ) {
        BlacklistAppRow(
            item = item,
            checked = checked,
            onToggle = onToggle,
        )
    }
}

private val AppIconShape = RoundedCornerShape(10.dp)

@Composable
private fun BlacklistAppRow(
    item: BlacklistAppItem,
    checked: Boolean,
    onToggle: (String, Boolean) -> Unit,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val cachedIcon = remember(item.packageName) {
        InstalledAppRepository.getCachedIcon(item.packageName)
    }
    val iconBitmap by produceState<ImageBitmap?>(
        initialValue = cachedIcon,
        key1 = item.packageName,
    ) {
        if (value == null) {
            value = withContext(Dispatchers.IO) {
                InstalledAppRepository.loadIcon(context, item.packageName)
            }
        }
    }
    val onRowClick: () -> Unit = remember(item.packageName, checked, onToggle, haptic) {
        {
            val next = !checked
            haptic.performHapticFeedback(
                if (next) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff,
            )
            onToggle(item.packageName, next)
        }
    }
    val onCheckboxClick: () -> Unit = remember(item.packageName, checked, onToggle) {
        {
            // Miuix Checkbox already performs its own ToggleOn/ToggleOff haptic on click.
            onToggle(item.packageName, !checked)
        }
    }
    BasicComponent(
        title = item.appName,
        summary = item.packageName,
        onClick = onRowClick,
        role = Role.Checkbox,
        startAction = {
            Box(
                modifier = Modifier
                    .padding(end = 12.dp)
                    .size(40.dp)
                    .clip(AppIconShape)
                    .background(colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center,
            ) {
                val bmp = iconBitmap
                if (bmp != null) {
                    Image(
                        bitmap = bmp,
                        contentDescription = item.appName,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        },
        endActions = {
            Checkbox(
                state = ToggleableState(checked),
                onClick = onCheckboxClick,
            )
        },
    )
}

@Composable
private fun BlacklistMessageCard(title: String, summary: String) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(text = title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = colorScheme.onSurface)
            Text(text = summary, fontSize = 13.sp, color = colorScheme.onSurfaceVariantSummary)
        }
    }
}
