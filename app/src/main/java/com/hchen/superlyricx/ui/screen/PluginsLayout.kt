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
import android.content.Intent
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import com.hchen.superlyricx.R
import com.hchen.superlyricx.data.PluginStoreRepository
import com.hchen.superlyricx.data.StorePluginItem
import com.hchen.superlyricx.plugin.fault.PluginRuntimeState
import com.hchen.superlyricx.plugin.fault.PluginRuntimeStatus
import com.hchen.superlyricx.plugin.format.InstalledPluginRecord
import com.hchen.superlyricx.plugin.format.PluginKind
import com.hchen.superlyricx.plugin.format.PluginSettingSchema
import com.hchen.superlyricx.plugin.format.PluginSettingType
import com.hchen.superlyricx.plugin.format.ScopeConflictDetector
import com.hchen.superlyricx.ui.data.LocalGlassBackdrop
import com.hchen.superlyricx.ui.data.LocalPagerState
import com.hchen.superlyricx.ui.data.LocalPluginViewModel
import com.hchen.superlyricx.ui.data.UIConstants
import com.hchen.superlyricx.ui.effect.rememberBlurBackdrop
import com.hchen.superlyricx.ui.viewmodel.PendingConflictEnablePrompt
import com.hchen.superlyricx.ui.viewmodel.PendingPluginInstall
import com.hchen.superlyricx.ui.viewmodel.PendingScopePrompt
import com.hchen.superlyricx.ui.viewmodel.PluginUiState
import com.hchen.superlyricx.ui.viewmodel.PluginViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.PullToRefresh
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.TabRowWithContour
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassScrollableTabRow
import top.yukonga.miuix.kmp.glass.GlassSearchOverlay
import top.yukonga.miuix.kmp.glass.GlassSearchOverlayDefaults
import top.yukonga.miuix.kmp.glass.GlassSegmentedTabRow
import top.yukonga.miuix.kmp.glass.GlassTabRowDefaults
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.glass.glassSearchBarTransition
import top.yukonga.miuix.kmp.glass.rememberGlassSearchBarAlpha
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.AddCircle
import top.yukonga.miuix.kmp.icon.symbol.More
import top.yukonga.miuix.kmp.icon.symbol.Search
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

@Composable
@SuppressLint("LocalContextGetResourceValueCall")
fun PluginsLayout(
    paddingValues: PaddingValues,
    modifier: Modifier = Modifier,
    isWideScreen: Boolean = false,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val viewModel = LocalPluginViewModel.current
    val mainPagerState = LocalPagerState.current
    val uiState by viewModel.state.collectAsState()

    val backdrop = rememberBlurBackdrop()
    val pageBgBackdrop = rememberBlurBackdrop()
    val glassBackdrop = LocalGlassBackdrop.current ?: backdrop
    val blurActive = backdrop != null
    val scrollBehavior = MiuixScrollBehavior()

    val subPagerState = rememberPagerState(initialPage = 0, pageCount = { 2 })
    val installedListState = rememberLazyListState()
    val storeListState = rememberLazyListState()
    val searchListState = rememberLazyListState()

    val isCurrentTabScrolled by remember(subPagerState, installedListState, storeListState) {
        derivedStateOf {
            if (subPagerState.currentPage == 0) installedListState.canScrollBackward
            else storeListState.canScrollBackward
        }
    }

    var searchExpanded by remember { mutableStateOf(false) }
    val searchBarAlpha by rememberGlassSearchBarAlpha(searchExpanded)
    var selectedDetailPlugin by remember { mutableStateOf<InstalledPluginRecord?>(null) }
    var showRegistryDialog by remember { mutableStateOf(false) }

    val searchIcon = remember { MiuixIcons.Symbol.Search.toImageVector(defaultSize = 28.dp) }
    val addIcon = remember { MiuixIcons.Symbol.AddCircle.toImageVector(defaultSize = 28.dp) }
    val moreIcon = remember { MiuixIcons.Symbol.More.toImageVector(defaultSize = 28.dp) }

    val refreshTexts = listOf(
        stringResource(R.string.plugins_refresh_pull),
        stringResource(R.string.plugins_refresh_release),
        stringResource(R.string.plugins_refresh_loading),
        stringResource(R.string.plugins_refresh_complete),
    )

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            viewModel.prepareLocalImport(uri) { err ->
                Toast.makeText(
                    context,
                    context.getString(R.string.plugins_install_failed, err),
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    LaunchedEffect(mainPagerState.currentPage) {
        if (mainPagerState.currentPage == UIConstants.PLUGINS_PAGE_INDEX) {
            viewModel.refreshInstalledAndRuntime()
            if (uiState.storeItems.isEmpty() && uiState.storeError == null) {
                viewModel.refreshStore()
            }
        }
    }

    val topTabs = listOf(
        "${stringResource(R.string.plugins_tab_installed)} (${uiState.installed.size})",
        "${stringResource(R.string.plugins_tab_store)} (${uiState.storeItems.size})",
    )

    Box(modifier = modifier.fillMaxSize()) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            topBar = {
                GlassTopAppBar(
                    title = stringResource(R.string.plugins),
                    isContentScrolled = isCurrentTabScrolled,
                    expandable = !isWideScreen,
                    progressiveBlur = blurActive,
                    backdrop = backdrop,
                    scrollBehavior = scrollBehavior,
                    defaultWindowInsetsPadding = false,
                    backgroundAlpha = { searchBarAlpha },
                    contentModifier = Modifier.glassSearchBarTransition(
                        expanded = searchExpanded,
                        blurEnabled = blurActive,
                        barAlpha = { searchBarAlpha },
                    ),
                    actions = {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            GlassIconButton(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
                                    searchExpanded = true
                                },
                            ) {
                                Icon(
                                    imageVector = searchIcon,
                                    contentDescription = stringResource(R.string.plugins_search),
                                    tint = colorScheme.onSurface,
                                )
                            }
                            GlassIconButton(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
                                    importLauncher.launch(arrayOf("*/*"))
                                },
                            ) {
                                Icon(
                                    imageVector = addIcon,
                                    contentDescription = stringResource(R.string.plugins_import_local),
                                    tint = colorScheme.onSurface,
                                )
                            }
                            GlassIconButton(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
                                    showRegistryDialog = true
                                },
                            ) {
                                Icon(
                                    imageVector = moreIcon,
                                    contentDescription = stringResource(R.string.plugins_registry_settings),
                                    tint = colorScheme.onSurface,
                                )
                            }
                        }
                    },
                    bottomContent = {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            MiuixSegmentedTabs(
                                tabs = topTabs,
                                selectedIndex = subPagerState.currentPage,
                                backdrop = backdrop,
                                onSelect = { target ->
                                    haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
                                    scope.launch { subPagerState.animateScrollToPage(target) }
                                },
                            )
                        }
                    },
                )
            },
            popupHost = {},
        ) { topPadding ->
            val listTopPadding = topPadding.calculateTopPadding() + 4.dp
            val listBottomPadding = paddingValues.calculateBottomPadding() + 16.dp

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier),
            ) {
                if (pageBgBackdrop != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .layerBackdrop(pageBgBackdrop)
                            .background(colorScheme.surface),
                    )
                }
                HorizontalPager(
                    state = subPagerState,
                    modifier = Modifier.fillMaxSize(),
                    beyondViewportPageCount = 1,
                ) { page ->
                    if (page == 0) {
                        InstalledPluginsPage(
                            uiState = uiState,
                            listState = installedListState,
                            topPadding = listTopPadding,
                            bottomPadding = listBottomPadding,
                            scrollBehavior = scrollBehavior,
                            refreshTexts = refreshTexts,
                            onRefresh = { viewModel.refreshInstalledAndRuntime(showRefreshIndicator = true) },
                            onToggleEnabled = { record, enabled ->
                                haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                                viewModel.onTogglePluginEnabled(record, enabled) { removed, retained ->
                                    showScopeCleanupToasts(context, removed, retained)
                                }
                            },
                            onSelectDetail = { selectedDetailPlugin = it },
                        )
                    } else {
                        StorePluginsPage(
                            uiState = uiState,
                            listState = storeListState,
                            topPadding = listTopPadding,
                            bottomPadding = listBottomPadding,
                            backdrop = pageBgBackdrop,
                            scrollBehavior = scrollBehavior,
                            refreshTexts = refreshTexts,
                            viewModel = viewModel,
                            onRefresh = { viewModel.refreshStore() },
                            onSelectKind = { kind ->
                                haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
                                viewModel.selectKindFilter(kind)
                            },
                            onInstallClick = { item ->
                                haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                                viewModel.prepareStoreInstall(item)
                            },
                            onOpenRepo = { repoUrl ->
                                if (repoUrl.startsWith("http")) {
                                    try {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, repoUrl.toUri()))
                                    } catch (_: Throwable) {
                                        Toast.makeText(context, R.string.no_activity, Toast.LENGTH_SHORT).show()
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }

        // TopBar-triggered Miuix Glass Search Overlay spanning BOTH Installed and Store plugins
        GlassSearchOverlay(
            expanded = searchExpanded,
            onDismissRequest = { searchExpanded = false },
            label = stringResource(R.string.plugins_search_hint),
            scrollOffset = {
                if (searchListState.firstVisibleItemIndex > 0) 200f
                else searchListState.firstVisibleItemScrollOffset.toFloat()
            },
            blurEnabled = blurActive,
        ) { query ->
            val trimmed = query.trim()
            val matchedInstalled = uiState.installed.filter { rec ->
                trimmed.isEmpty() ||
                    rec.manifest.name.contains(trimmed, ignoreCase = true) ||
                    rec.manifest.id.contains(trimmed, ignoreCase = true) ||
                    rec.manifest.description.contains(trimmed, ignoreCase = true) ||
                    rec.manifest.targetPackages.any { it.contains(trimmed, ignoreCase = true) }
            }
            val matchedStore = uiState.storeItems.filter { item ->
                trimmed.isEmpty() ||
                    item.name.contains(trimmed, ignoreCase = true) ||
                    item.id.contains(trimmed, ignoreCase = true) ||
                    item.description.contains(trimmed, ignoreCase = true) ||
                    item.targetPackages.any { it.contains(trimmed, ignoreCase = true) }
            }
            val installedMap = uiState.installed.associateBy { it.manifest.id }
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
                contentPadding = PaddingValues(
                    top = searchTopInset,
                    bottom = paddingValues.calculateBottomPadding() + 24.dp,
                ),
            ) {
                if (matchedInstalled.isEmpty() && matchedStore.isEmpty()) {
                    item(key = "search_empty") {
                        EmptyStateCard(
                            title = stringResource(R.string.plugins_search_empty),
                            summary = stringResource(R.string.plugins_empty_store_summary),
                        )
                    }
                }
                if (matchedInstalled.isNotEmpty()) {
                    item(key = "search_hdr_installed") {
                        SmallTitle(text = stringResource(R.string.plugins_tab_installed))
                    }
                    items(matchedInstalled, key = { "s_inst_${it.manifest.id}" }) { record ->
                        val runtimeState = uiState.runtimeStates[record.manifest.id]
                        val missingScopes = record.manifest.targetPackages
                            .filter { it != "*" }
                            .filterNot { it in uiState.activeScope }
                        val conflicts = uiState.conflictsByPluginId[record.manifest.id].orEmpty()
                        InstalledPluginCard(
                            record = record,
                            runtimeState = runtimeState,
                            scopeMissing = record.manifest.supportsAppHook && missingScopes.isNotEmpty(),
                            hasConflict = conflicts.isNotEmpty(),
                            onToggleEnabled = { enabled ->
                                haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                                viewModel.onTogglePluginEnabled(record, enabled) { removed, retained ->
                                    showScopeCleanupToasts(context, removed, retained)
                                }
                            },
                            onClick = {
                                searchExpanded = false
                                selectedDetailPlugin = record
                            },
                        )
                    }
                }
                if (matchedStore.isNotEmpty()) {
                    item(key = "search_hdr_store") {
                        SmallTitle(text = stringResource(R.string.plugins_tab_store))
                    }
                    items(matchedStore, key = { "s_store_${it.id}" }) { item ->
                        StorePluginCard(
                            item = item,
                            installedVersionCode = installedMap[item.id]?.manifest?.versionCode,
                            viewModel = viewModel,
                            onInstallClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                                searchExpanded = false
                                viewModel.prepareStoreInstall(item)
                            },
                            onOpenRepo = {
                                if (item.repoUrl.startsWith("http")) {
                                    try {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, item.repoUrl.toUri()))
                                    } catch (_: Throwable) {
                                        Toast.makeText(context, R.string.no_activity, Toast.LENGTH_SHORT).show()
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    val pendingInstall = uiState.pendingInstall
    if (pendingInstall != null) {
        PluginRiskConfirmDialog(
            pending = pendingInstall,
            viewModel = viewModel,
            backdrop = glassBackdrop,
            onDismiss = { viewModel.dismissPendingInstall() },
            onConfirm = {
                viewModel.confirmPendingInstall { ok, info ->
                    val msg = if (ok) {
                        context.getString(R.string.plugins_install_success, info)
                    } else {
                        context.getString(R.string.plugins_install_failed, info)
                    }
                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                }
            },
        )
    }

    val pendingScopePrompt = uiState.pendingScopePrompt
    if (pendingScopePrompt != null) {
        ScopeRequestConfirmDialog(
            prompt = pendingScopePrompt,
            backdrop = glassBackdrop,
            onDismiss = { viewModel.dismissScopePrompt() },
            onConfirm = {
                viewModel.confirmScopePrompt { ok, info ->
                    val msg = if (ok) {
                        context.getString(R.string.plugins_scope_requested)
                    } else {
                        context.getString(R.string.plugins_scope_failed, info)
                    }
                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                }
            },
        )
    }

    val pendingConflictEnable = uiState.pendingConflictEnable
    if (pendingConflictEnable != null) {
        ConflictEnableConfirmDialog(
            prompt = pendingConflictEnable,
            backdrop = glassBackdrop,
            onDismiss = { viewModel.dismissConflictEnablePrompt() },
            onConfirm = { viewModel.confirmConflictEnable() },
        )
    }

    val currentDetail = selectedDetailPlugin?.let { sel ->
        uiState.installed.firstOrNull { it.manifest.id == sel.manifest.id }
    }
    if (currentDetail != null) {
        PluginDetailDialog(
            record = currentDetail,
            runtimeState = uiState.runtimeStates[currentDetail.manifest.id],
            activeScope = uiState.activeScope,
            conflicts = uiState.conflictsByPluginId[currentDetail.manifest.id].orEmpty(),
            viewModel = viewModel,
            backdrop = glassBackdrop,
            onDismiss = { selectedDetailPlugin = null },
        )
    }

    RegistryUrlDialog(
        show = showRegistryDialog,
        currentUrl = uiState.storeRegistryUrl,
        backdrop = glassBackdrop,
        onDismiss = { showRegistryDialog = false },
        onSave = { url -> viewModel.updateRegistryUrl(url) },
    )
}

@Composable
private fun InstalledPluginsPage(
    uiState: PluginUiState,
    listState: LazyListState,
    topPadding: androidx.compose.ui.unit.Dp,
    bottomPadding: androidx.compose.ui.unit.Dp,
    scrollBehavior: top.yukonga.miuix.kmp.basic.ScrollBehavior,
    refreshTexts: List<String>,
    onRefresh: () -> Unit,
    onToggleEnabled: (InstalledPluginRecord, Boolean) -> Unit,
    onSelectDetail: (InstalledPluginRecord) -> Unit,
) {
    PullToRefresh(
        isRefreshing = uiState.isRefreshingInstalled,
        onRefresh = onRefresh,
        contentPadding = PaddingValues(top = topPadding),
        topAppBarScrollBehavior = scrollBehavior,
        refreshTexts = refreshTexts,
        modifier = Modifier.fillMaxSize(),
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .overScrollVertical()
                .scrollEndHaptic()
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = PaddingValues(top = topPadding, bottom = bottomPadding),
            overscrollEffect = null,
        ) {
            if (uiState.isInstalling) {
                item(key = "installing_banner") {
                    InstallingBannerCard()
                }
            }
            if (uiState.installed.isEmpty()) {
                item(key = "empty_installed") {
                    EmptyStateCard(
                        title = stringResource(R.string.plugins_empty_installed),
                        summary = stringResource(R.string.plugins_empty_installed_summary),
                    )
                }
            } else {
                items(uiState.installed, key = { it.manifest.id }) { record ->
                    val runtimeState = uiState.runtimeStates[record.manifest.id]
                    val missingScopes = record.manifest.targetPackages
                        .filter { it != "*" }
                        .filterNot { it in uiState.activeScope }
                    val conflicts = uiState.conflictsByPluginId[record.manifest.id].orEmpty()
                    InstalledPluginCard(
                        record = record,
                        runtimeState = runtimeState,
                        scopeMissing = record.manifest.supportsAppHook && missingScopes.isNotEmpty(),
                        hasConflict = conflicts.isNotEmpty(),
                        onToggleEnabled = { enabled -> onToggleEnabled(record, enabled) },
                        onClick = { onSelectDetail(record) },
                        modifier = Modifier.animateItem(),
                    )
                }
            }
        }
    }
}

@Composable
private fun StorePluginsPage(
    uiState: PluginUiState,
    listState: LazyListState,
    topPadding: androidx.compose.ui.unit.Dp,
    bottomPadding: androidx.compose.ui.unit.Dp,
    backdrop: Backdrop?,
    scrollBehavior: top.yukonga.miuix.kmp.basic.ScrollBehavior,
    refreshTexts: List<String>,
    viewModel: PluginViewModel,
    onRefresh: () -> Unit,
    onSelectKind: (PluginKind?) -> Unit,
    onInstallClick: (StorePluginItem) -> Unit,
    onOpenRepo: (String) -> Unit,
) {
    val kindOptions = remember { listOf(null, PluginKind.APP_HOOK, PluginKind.RESOLVER, PluginKind.HYBRID) }
    val kindLabels = listOf(
        stringResource(R.string.plugins_filter_all),
        stringResource(R.string.plugins_kind_app_hook),
        stringResource(R.string.plugins_kind_resolver),
        stringResource(R.string.plugins_kind_hybrid),
    )
    val selectedKindIdx = kindOptions.indexOf(uiState.selectedKindFilter).coerceAtLeast(0)
    val installedMap = remember(uiState.installed) { uiState.installed.associateBy { it.manifest.id } }

    PullToRefresh(
        isRefreshing = uiState.isLoadingStore,
        onRefresh = onRefresh,
        contentPadding = PaddingValues(top = topPadding),
        topAppBarScrollBehavior = scrollBehavior,
        refreshTexts = refreshTexts,
        modifier = Modifier.fillMaxSize(),
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .overScrollVertical()
                .scrollEndHaptic()
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = PaddingValues(top = topPadding, bottom = bottomPadding),
            overscrollEffect = null,
        ) {
            if (uiState.isInstalling) {
                item(key = "store_installing_banner") {
                    InstallingBannerCard()
                }
            }

            item(key = "risk_banner") {
                RiskDisclaimerCard()
            }

            item(key = "store_kind_tabs") {
                GlassScrollableTabRow(
                    tabs = kindLabels,
                    selectedIndex = selectedKindIdx,
                    onSelect = { idx -> onSelectKind(kindOptions.getOrNull(idx)) },
                    backdrop = backdrop,
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    minTabWidth = 64.dp,
                    tabGap = 8.dp,
                    colors = GlassTabRowDefaults.primaryColors(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp),
                )
            }

            item(key = "store_animated_body") {
                AnimatedContent(
                    targetState = Triple(uiState.selectedKindFilter, uiState.storeItems, uiState.storeError),
                    transitionSpec = {
                        (fadeIn(tween(220)) + slideInVertically(tween(220)) { it / 18 })
                            .togetherWith(fadeOut(tween(150)) + slideOutVertically(tween(150)) { -it / 24 })
                    },
                    label = "storeKindListTransition",
                ) { (kindFilter, itemsList, storeError) ->
                    val filtered = itemsList.filter { item ->
                        kindFilter == null || item.kind == kindFilter
                    }
                    Column(modifier = Modifier.fillMaxWidth()) {
                        when {
                            uiState.isLoadingStore && itemsList.isEmpty() -> {
                                EmptyStateCard(
                                    title = stringResource(R.string.plugins_loading_store),
                                    summary = stringResource(R.string.plugins_empty_store_summary),
                                )
                            }
                            storeError != null && itemsList.isEmpty() -> {
                                EmptyStateCard(
                                    title = stringResource(R.string.warn),
                                    summary = stringResource(R.string.plugins_store_error, storeError),
                                )
                            }
                            filtered.isEmpty() -> {
                                EmptyStateCard(
                                    title = stringResource(R.string.plugins_empty_store),
                                    summary = stringResource(R.string.plugins_empty_store_summary),
                                )
                            }
                            else -> {
                                for (item in filtered) {
                                    StorePluginCard(
                                        item = item,
                                        installedVersionCode = installedMap[item.id]?.manifest?.versionCode,
                                        viewModel = viewModel,
                                        onInstallClick = { onInstallClick(item) },
                                        onOpenRepo = { onOpenRepo(item.repoUrl) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MiuixSegmentedTabs(
    tabs: List<String>,
    selectedIndex: Int,
    backdrop: Backdrop?,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (backdrop != null) {
        GlassSegmentedTabRow(
            tabs = tabs,
            selectedIndex = selectedIndex,
            onSelect = onSelect,
            backdrop = backdrop,
            modifier = modifier.fillMaxWidth(),
        )
    } else {
        TabRowWithContour(
            tabs = tabs,
            selectedTabIndex = selectedIndex,
            onTabSelected = onSelect,
            modifier = modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun InstallingBannerCard() {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(
            text = stringResource(R.string.plugins_installing),
            fontSize = 13.sp,
            color = colorScheme.primary,
            modifier = Modifier.padding(14.dp),
        )
    }
}

@Composable
private fun RiskDisclaimerCard() {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFFE65100).copy(alpha = 0.08f))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = stringResource(R.string.plugins_risk_banner_title),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFFD84315),
            )
            Text(
                text = stringResource(R.string.plugins_risk_banner_body),
                fontSize = 12.sp,
                color = colorScheme.onSurfaceVariantSummary,
                lineHeight = 17.sp,
            )
        }
    }
}

@Composable
private fun InstalledPluginCard(
    record: InstalledPluginRecord,
    runtimeState: PluginRuntimeState?,
    scopeMissing: Boolean,
    hasConflict: Boolean,
    onToggleEnabled: (Boolean) -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val manifest = record.manifest
    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 5.dp),
        onClick = onClick,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            SwitchPreference(
                title = manifest.name,
                summary = buildString {
                    append("v").append(manifest.version)
                    if (manifest.author.isNotBlank()) append(" · ").append(manifest.author)
                    if (manifest.description.isNotBlank()) append("\n").append(manifest.description)
                },
                startAction = {
                    PluginIconAvatar(
                        name = manifest.name,
                        iconFilePath = record.iconFilePath,
                        modifier = Modifier.padding(end = 12.dp),
                    )
                },
                checked = record.enabled,
                onCheckedChange = onToggleEnabled,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SmallBadge(
                    text = kindLabel(manifest.kind),
                    bg = colorScheme.primaryContainer.copy(alpha = 0.7f),
                    fg = colorScheme.onPrimaryContainer,
                )
                val (statusText, statusBg, statusFg) = when {
                    !record.enabled -> Triple(
                        stringResource(R.string.plugins_status_disabled),
                        colorScheme.surfaceContainerHigh,
                        colorScheme.onSurfaceVariantSummary,
                    )
                    runtimeState?.status == PluginRuntimeStatus.FAULTED -> Triple(
                        stringResource(R.string.plugins_status_faulted),
                        Color(0xFFE53935).copy(alpha = 0.16f),
                        Color(0xFFD32F2F),
                    )
                    scopeMissing -> Triple(
                        stringResource(R.string.plugins_status_scope_needed),
                        Color(0xFFFF8F00).copy(alpha = 0.16f),
                        Color(0xFFE65100),
                    )
                    else -> Triple(
                        stringResource(R.string.plugins_status_loaded),
                        Color(0xFF2E7D32).copy(alpha = 0.16f),
                        Color(0xFF2E7D32),
                    )
                }
                SmallBadge(text = statusText, bg = statusBg, fg = statusFg)
                if (hasConflict) {
                    SmallBadge(
                        text = stringResource(R.string.plugins_status_conflict),
                        bg = Color(0xFFFF8F00).copy(alpha = 0.20f),
                        fg = Color(0xFFE65100),
                    )
                }
                if (manifest.targetPackages.isNotEmpty()) {
                    Text(
                        text = manifest.targetPackages.joinToString(", "),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = colorScheme.onSurfaceVariantSummary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun StorePluginCard(
    item: StorePluginItem,
    installedVersionCode: Int?,
    viewModel: PluginViewModel,
    onInstallClick: () -> Unit,
    onOpenRepo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 5.dp),
        onClick = onOpenRepo,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PluginIconAvatar(
                    name = item.name,
                    remotePluginId = item.id,
                    remoteIconUrl = item.iconUrl,
                    remoteCacheVersion = item.sha256,
                    viewModel = viewModel,
                    modifier = Modifier.padding(end = 12.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.name,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "v${item.version} · ${item.author.ifBlank { item.id }}",
                        fontSize = 12.sp,
                        color = colorScheme.onSurfaceVariantSummary,
                    )
                }
                Spacer(Modifier.width(8.dp))
                val actionLabel = when {
                    installedVersionCode == null -> stringResource(R.string.plugins_install)
                    item.versionCode > installedVersionCode -> stringResource(R.string.plugins_update)
                    else -> stringResource(R.string.plugins_installed_badge)
                }
                val canInstall = installedVersionCode == null || item.versionCode > installedVersionCode
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (canInstall) colorScheme.primary else colorScheme.surfaceContainerHigh)
                        .clickable(enabled = canInstall, onClick = onInstallClick)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = actionLabel,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (canInstall) colorScheme.onPrimary else colorScheme.onSurfaceVariantSummary,
                    )
                }
            }

            if (item.description.isNotBlank()) {
                Text(
                    text = item.description,
                    fontSize = 13.sp,
                    color = colorScheme.onSurfaceVariantSummary,
                    lineHeight = 18.sp,
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SmallBadge(
                    text = kindLabel(item.kind),
                    bg = colorScheme.primaryContainer.copy(alpha = 0.7f),
                    fg = colorScheme.onPrimaryContainer,
                )
                val targets = item.targetPackages.takeIf { it.isNotEmpty() }?.joinToString(", ")
                    ?: stringResource(R.string.plugins_any_app)
                Text(
                    text = targets,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun PluginRiskConfirmDialog(
    pending: PendingPluginInstall,
    viewModel: PluginViewModel,
    backdrop: Backdrop?,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val (name, id, version, author, kind, targets, perms, sha, conflicts) = when (pending) {
        is PendingPluginInstall.FromStore -> MetaTuple(
            pending.item.name,
            pending.item.id,
            pending.item.version,
            pending.item.author,
            pending.item.kind,
            pending.item.targetPackages,
            pending.item.permissions,
            pending.item.sha256,
            pending.conflicts,
        )
        is PendingPluginInstall.FromLocalFile -> MetaTuple(
            pending.manifest.name,
            pending.manifest.id,
            pending.manifest.version,
            pending.manifest.author,
            pending.manifest.kind,
            pending.manifest.targetPackages,
            pending.manifest.permissions,
            pending.sha256,
            pending.conflicts,
        )
    }

    GlassDialog(
        show = true,
        backdrop = backdrop,
        title = stringResource(R.string.plugins_risk_dialog_title),
        summary = stringResource(R.string.plugins_risk_banner_body),
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (pending) {
                    is PendingPluginInstall.FromLocalFile -> PluginIconAvatar(
                        name = name,
                        iconBytes = pending.iconBytes,
                        size = 44.dp,
                    )
                    is PendingPluginInstall.FromStore -> PluginIconAvatar(
                        name = name,
                        remotePluginId = pending.item.id,
                        remoteIconUrl = pending.item.iconUrl,
                        remoteCacheVersion = pending.item.sha256,
                        viewModel = viewModel,
                        size = 44.dp,
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = name,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "$id · v$version",
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        color = colorScheme.onSurfaceVariantSummary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (conflicts.isNotEmpty()) {
                val summary = formatConflictList(conflicts)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFFFF8F00).copy(alpha = 0.16f))
                        .padding(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.plugins_conflict_install_warning, summary),
                        fontSize = 12.sp,
                        color = Color(0xFFD84315),
                        lineHeight = 16.sp,
                    )
                }
            }
            MetaLine("ID", "$name ($id v$version)")
            if (author.isNotBlank()) MetaLine(stringResource(R.string.plugins_author), author)
            MetaLine("Kind", kindLabel(kind))
            MetaLine(
                stringResource(R.string.plugins_targets),
                targets.takeIf { it.isNotEmpty() }?.joinToString(", ") ?: stringResource(R.string.plugins_any_app),
            )
            if (perms.isNotEmpty()) {
                MetaLine(stringResource(R.string.plugins_permissions), perms.joinToString(", "))
            }
            if (sha.isNotBlank()) {
                MetaLine(stringResource(R.string.plugins_sha256), sha.take(24) + "…")
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            GlassDialogButton(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.Reject)
                    onDismiss()
                },
                modifier = Modifier.weight(1f),
                role = GlassDialogButtonRole.Normal,
            ) {
                Text(text = stringResource(android.R.string.cancel), style = MiuixTheme.textStyles.button)
            }
            GlassDialogButton(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                    onConfirm()
                },
                modifier = Modifier.weight(1f),
                role = GlassDialogButtonRole.Primary,
            ) {
                Text(text = stringResource(R.string.plugins_risk_dialog_confirm), style = MiuixTheme.textStyles.button)
            }
        }
    }
}

@Composable
@SuppressLint("LocalContextGetResourceValueCall")
private fun PluginDetailDialog(
    record: InstalledPluginRecord,
    runtimeState: PluginRuntimeState?,
    activeScope: Set<String>,
    conflicts: List<ScopeConflictDetector.ScopeConflict>,
    viewModel: PluginViewModel,
    backdrop: Backdrop?,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val manifest = record.manifest
    val concreteTargets = manifest.targetPackages.filter { it != "*" }
    val missingScope = manifest.supportsAppHook && concreteTargets.any { it !in activeScope }

    GlassDialog(
        show = true,
        backdrop = backdrop,
        title = manifest.name,
        summary = "${manifest.id} · v${manifest.version}",
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                PluginIconAvatar(
                    name = manifest.name,
                    iconFilePath = record.iconFilePath,
                    size = 48.dp,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = manifest.name,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (manifest.description.isNotBlank()) {
                        Text(
                            text = manifest.description,
                            fontSize = 12.sp,
                            color = colorScheme.onSurfaceVariantSummary,
                            lineHeight = 16.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (manifest.author.isNotBlank()) {
                MetaLine(stringResource(R.string.plugins_author), manifest.author)
            }
            MetaLine(
                stringResource(R.string.plugins_targets),
                manifest.targetPackages.takeIf { it.isNotEmpty() }?.joinToString(", ")
                    ?: stringResource(R.string.plugins_any_app),
            )
            if (manifest.permissions.isNotEmpty()) {
                MetaLine(stringResource(R.string.plugins_permissions), manifest.permissions.joinToString(", "))
            }
            MetaLine(stringResource(R.string.plugins_sha256), record.sha256.take(24) + "…")

            if (conflicts.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFFFF8F00).copy(alpha = 0.16f))
                        .padding(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.plugins_conflict_install_warning, formatConflictList(conflicts)),
                        fontSize = 12.sp,
                        color = Color(0xFFD84315),
                        lineHeight = 16.sp,
                    )
                }
            }

            if (runtimeState != null && runtimeState.lastError.isNotBlank()) {
                MetaLine(stringResource(R.string.plugins_last_error), runtimeState.lastError)
            }

            if (missingScope) {
                GlassDialogButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                        viewModel.requestScope(concreteTargets) { ok, info ->
                            val msg = if (ok) {
                                context.getString(R.string.plugins_scope_requested)
                            } else {
                                context.getString(R.string.plugins_scope_failed, info)
                            }
                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    role = GlassDialogButtonRole.Primary,
                ) {
                    Text(
                        text = stringResource(R.string.plugins_request_scope),
                        style = MiuixTheme.textStyles.button,
                    )
                }
            }

            if (manifest.settingsSchema.isNotEmpty()) {
                SmallTitle(text = stringResource(R.string.plugins_settings_section))
                for (schema in manifest.settingsSchema) {
                    DeclarativeSettingRow(
                        pluginId = manifest.id,
                        schema = schema,
                        viewModel = viewModel,
                        backdrop = backdrop,
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                GlassDialogButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
                        viewModel.movePluginPriority(manifest.id, -1)
                    },
                    modifier = Modifier.weight(1f),
                    role = GlassDialogButtonRole.Normal,
                ) {
                    Text(
                        text = stringResource(R.string.plugins_priority_up),
                        style = MiuixTheme.textStyles.button,
                    )
                }
                GlassDialogButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
                        viewModel.movePluginPriority(manifest.id, 1)
                    },
                    modifier = Modifier.weight(1f),
                    role = GlassDialogButtonRole.Normal,
                ) {
                    Text(
                        text = stringResource(R.string.plugins_priority_down),
                        style = MiuixTheme.textStyles.button,
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                GlassDialogButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.Reject)
                        viewModel.uninstallPlugin(manifest.id) { removed, retained ->
                            showScopeCleanupToasts(context, removed, retained)
                        }
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f),
                    role = GlassDialogButtonRole.Normal,
                ) {
                    Text(
                        text = stringResource(R.string.plugins_uninstall),
                        style = MiuixTheme.textStyles.button,
                        color = Color(0xFFD32F2F),
                    )
                }
                GlassDialogButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f),
                    role = GlassDialogButtonRole.Primary,
                ) {
                    Text(text = stringResource(android.R.string.ok), style = MiuixTheme.textStyles.button)
                }
            }
        }
    }
}

@Composable
private fun DeclarativeSettingRow(
    pluginId: String,
    schema: PluginSettingSchema,
    viewModel: PluginViewModel,
    backdrop: Backdrop?,
) {
    when (schema.type) {
        PluginSettingType.BOOLEAN -> {
            var checked by remember(pluginId, schema.key) {
                mutableStateOf(
                    viewModel.readSetting(pluginId, schema.key, schema.defaultValue)
                        .equals("true", ignoreCase = true)
                )
            }
            SwitchPreference(
                title = schema.title,
                summary = schema.summary.ifBlank { null },
                checked = checked,
                onCheckedChange = {
                    checked = it
                    viewModel.saveBooleanSetting(pluginId, schema.key, it)
                },
            )
        }

        PluginSettingType.SELECT -> {
            if (schema.options.isNotEmpty()) {
                var selectedIdx by remember(pluginId, schema.key) {
                    val cur = viewModel.readSetting(pluginId, schema.key, schema.defaultValue)
                    mutableIntStateOf(schema.options.indexOf(cur).coerceAtLeast(0))
                }
                GlassDropdownPreference(
                    title = schema.title,
                    summary = schema.summary.ifBlank { null },
                    items = schema.options,
                    selectedIndex = selectedIdx,
                    backdrop = backdrop,
                    onSelectedIndexChange = { idx ->
                        selectedIdx = idx
                        viewModel.saveStringSetting(pluginId, schema.key, schema.options[idx])
                    },
                )
            }
        }

        PluginSettingType.INT, PluginSettingType.STRING -> {
            val initial = remember(pluginId, schema.key) {
                viewModel.readSetting(pluginId, schema.key, schema.defaultValue)
            }
            val textState = rememberTextFieldState(initialText = initial)
            LaunchedEffect(textState.text) {
                val raw = textState.text.toString()
                if (schema.type == PluginSettingType.INT) {
                    raw.toIntOrNull()?.let { num ->
                        val clamped = num.coerceIn(schema.min ?: Int.MIN_VALUE, schema.max ?: Int.MAX_VALUE)
                        viewModel.saveIntSetting(pluginId, schema.key, clamped)
                    }
                } else {
                    viewModel.saveStringSetting(pluginId, schema.key, raw)
                }
            }
            GlassTextField(
                state = textState,
                label = schema.title,
                lineLimits = TextFieldLineLimits.SingleLine,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun RegistryUrlDialog(
    show: Boolean,
    currentUrl: String,
    backdrop: Backdrop?,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val focusManager = LocalFocusManager.current
    val textState = rememberTextFieldState(initialText = currentUrl)
    LaunchedEffect(show, currentUrl) {
        if (show) textState.setTextAndPlaceCursorAtEnd(currentUrl)
    }
    GlassDialog(
        show = show,
        backdrop = backdrop,
        title = stringResource(R.string.plugins_registry_settings),
        summary = stringResource(R.string.plugins_registry_hint),
        onDismissRequest = {
            focusManager.clearFocus()
            onDismiss()
        },
    ) {
        GlassTextField(
            state = textState,
            lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 1, maxHeightInLines = 6),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            GlassDialogButton(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.Reject)
                    focusManager.clearFocus()
                    onSave(PluginStoreRepository.DEFAULT_GITHUB_INDEX_URL)
                    onDismiss()
                },
                modifier = Modifier.weight(1f),
                role = GlassDialogButtonRole.Normal,
            ) {
                Text(
                    text = stringResource(R.string.plugins_registry_reset),
                    style = MiuixTheme.textStyles.button,
                )
            }
            GlassDialogButton(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                    focusManager.clearFocus()
                    onSave(textState.text.toString().replace("\r", "").replace("\n", "").trim())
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
private fun ScopeRequestConfirmDialog(
    prompt: PendingScopePrompt,
    backdrop: Backdrop?,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    GlassDialog(
        show = true,
        backdrop = backdrop,
        title = stringResource(R.string.plugins_scope_prompt_title),
        summary = stringResource(R.string.plugins_scope_prompt_summary, prompt.pluginName),
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            MetaLine(stringResource(R.string.plugins_targets), prompt.missingPackages.joinToString(", "))
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            GlassDialogButton(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.Reject)
                    onDismiss()
                },
                modifier = Modifier.weight(1f),
                role = GlassDialogButtonRole.Normal,
            ) {
                Text(text = stringResource(android.R.string.cancel), style = MiuixTheme.textStyles.button)
            }
            GlassDialogButton(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                    onConfirm()
                },
                modifier = Modifier.weight(1f),
                role = GlassDialogButtonRole.Primary,
            ) {
                Text(text = stringResource(R.string.plugins_scope_prompt_confirm), style = MiuixTheme.textStyles.button)
            }
        }
    }
}

@Composable
private fun ConflictEnableConfirmDialog(
    prompt: PendingConflictEnablePrompt,
    backdrop: Backdrop?,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    GlassDialog(
        show = true,
        backdrop = backdrop,
        title = stringResource(R.string.plugins_conflict_title),
        summary = stringResource(R.string.plugins_conflict_summary, formatConflictList(prompt.conflicts)),
        onDismissRequest = onDismiss,
    ) {
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            GlassDialogButton(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.Reject)
                    onDismiss()
                },
                modifier = Modifier.weight(1f),
                role = GlassDialogButtonRole.Normal,
            ) {
                Text(text = stringResource(android.R.string.cancel), style = MiuixTheme.textStyles.button)
            }
            GlassDialogButton(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                    onConfirm()
                },
                modifier = Modifier.weight(1f),
                role = GlassDialogButtonRole.Primary,
            ) {
                Text(text = stringResource(R.string.plugins_conflict_enable_confirm), style = MiuixTheme.textStyles.button)
            }
        }
    }
}

@Composable
private fun EmptyStateCard(title: String, summary: String) {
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

@Composable
private fun PluginIconAvatar(
    name: String,
    modifier: Modifier = Modifier,
    iconFilePath: String = "",
    iconBytes: ByteArray? = null,
    remotePluginId: String = "",
    remoteIconUrl: String = "",
    remoteCacheVersion: String = "",
    viewModel: PluginViewModel? = null,
    size: androidx.compose.ui.unit.Dp = 40.dp,
) {
    var bitmap by remember(iconFilePath, iconBytes, remoteIconUrl, remoteCacheVersion) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(iconFilePath, iconBytes, remotePluginId, remoteIconUrl, remoteCacheVersion) {
        bitmap = withContext(Dispatchers.IO) {
            runCatching {
                when {
                    iconBytes != null && iconBytes.isNotEmpty() ->
                        BitmapFactory.decodeByteArray(iconBytes, 0, iconBytes.size)?.asImageBitmap()
                    iconFilePath.isNotBlank() && File(iconFilePath).isFile ->
                        BitmapFactory.decodeFile(iconFilePath)?.asImageBitmap()
                    remoteIconUrl.isNotBlank() && viewModel != null -> {
                        val file = viewModel.loadStoreIconFile(remotePluginId, remoteIconUrl, remoteCacheVersion)
                        file?.takeIf { it.isFile }?.let { BitmapFactory.decodeFile(it.absolutePath)?.asImageBitmap() }
                    }
                    else -> null
                }
            }.getOrNull()
        }
    }

    val loaded = bitmap
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(10.dp))
            .then(
                if (loaded == null) Modifier.background(colorScheme.primaryContainer.copy(alpha = 0.55f))
                else Modifier
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (loaded != null) {
            Image(
                bitmap = loaded,
                contentDescription = name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            val glyph = name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "P"
            Text(
                text = glyph,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = colorScheme.onPrimaryContainer,
            )
        }
    }
}

@Composable
private fun SmallBadge(text: String, bg: Color, fg: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .padding(horizontal = 7.dp, vertical = 2.dp),
    ) {
        Text(text = text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = fg)
    }
}

@Composable
private fun MetaLine(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            color = colorScheme.onSurfaceVariantSummary,
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = value,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            color = colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun kindLabel(kind: PluginKind): String = when (kind) {
    PluginKind.APP_HOOK -> stringResource(R.string.plugins_kind_app_hook)
    PluginKind.RESOLVER -> stringResource(R.string.plugins_kind_resolver)
    PluginKind.HYBRID -> stringResource(R.string.plugins_kind_hybrid)
}

private fun formatConflictList(conflicts: List<ScopeConflictDetector.ScopeConflict>): String =
    conflicts.joinToString("; ") { c ->
        "${c.otherPluginName} (${c.overlappingPackages.joinToString(", ")})"
    }

private fun showScopeCleanupToasts(
    context: android.content.Context,
    removed: List<String>,
    retained: List<String>,
) {
    if (removed.isNotEmpty()) {
        Toast.makeText(
            context,
            context.getString(R.string.plugins_scope_removed_toast, removed.joinToString(", ")),
            Toast.LENGTH_LONG,
        ).show()
    }
    if (retained.isNotEmpty()) {
        Toast.makeText(
            context,
            context.getString(R.string.plugins_scope_retained_toast, retained.joinToString(", ")),
            Toast.LENGTH_LONG,
        ).show()
    }
}

private data class MetaTuple(
    val name: String,
    val id: String,
    val version: String,
    val author: String,
    val kind: PluginKind,
    val targets: List<String>,
    val perms: List<String>,
    val sha: String,
    val conflicts: List<ScopeConflictDetector.ScopeConflict>,
)
