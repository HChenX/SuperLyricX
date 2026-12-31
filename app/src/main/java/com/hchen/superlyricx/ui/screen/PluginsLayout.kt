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
import android.util.LruCache
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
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
import androidx.compose.ui.text.style.TextAlign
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
import com.hchen.superlyricx.ui.data.LocalWideScreenChrome
import com.hchen.superlyricx.ui.data.UIConstants
import com.hchen.superlyricx.ui.data.wideScreenHorizontalPadding
import com.hchen.superlyricx.ui.data.wideScreenSearchPadding
import com.hchen.superlyricx.ui.effect.rememberBlurBackdrop
import com.hchen.superlyricx.ui.viewmodel.PendingConflictEnablePrompt
import com.hchen.superlyricx.ui.viewmodel.PendingPluginInstall
import com.hchen.superlyricx.ui.viewmodel.PendingScopePrompt
import com.hchen.superlyricx.ui.viewmodel.PluginInstallProgress
import com.hchen.superlyricx.ui.viewmodel.PluginInstallStage
import com.hchen.superlyricx.ui.viewmodel.PluginUiState
import com.hchen.superlyricx.ui.viewmodel.PluginViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Badge
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.PullToRefresh
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.TabRowWithContour
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.glass.GlassCard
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
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.icon.symbol.More
import top.yukonga.miuix.kmp.icon.symbol.Search
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import java.io.File
import kotlin.math.roundToInt

private val SheetSectionTitleMargin = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 0.dp)

@Composable
@SuppressLint("LocalContextGetResourceValueCall")
fun PluginsLayout(
    paddingValues: PaddingValues,
    modifier: Modifier = Modifier,
    isWideScreen: Boolean = false,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val viewModel = LocalPluginViewModel.current
    val mainPagerState = LocalPagerState.current
    val wideChrome = LocalWideScreenChrome.current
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
            if (subPagerState.targetPage == 0) installedListState.canScrollBackward
            else storeListState.canScrollBackward
        }
    }
    val isStoreTabVisible by remember(subPagerState) {
        derivedStateOf { subPagerState.currentPage == 1 || subPagerState.targetPage == 1 }
    }

    var searchExpanded by remember { mutableStateOf(false) }
    val searchBarAlpha by rememberGlassSearchBarAlpha(searchExpanded)
    var selectedDetailPluginId by remember { mutableStateOf<String?>(null) }
    var pendingUninstallPlugin by remember { mutableStateOf<InstalledPluginRecord?>(null) }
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

    LaunchedEffect(subPagerState.targetPage) {
        val state = scrollBehavior.state
        state.overscrollOffset = 0f
        val targetListState = if (subPagerState.targetPage == 0) installedListState else storeListState
        val limit = state.heightOffsetLimit
        if (limit < 0f && limit.isFinite()) {
            val isScrolled = targetListState.canScrollBackward
            val targetHeightOffset = if (isScrolled) limit else 0f
            state.contentOffset = if (isScrolled) minOf(state.contentOffset, limit) else 0f
            if (state.heightOffset != targetHeightOffset && !targetListState.isScrollInProgress) {
                val animJob = launch {
                    animate(
                        initialValue = state.heightOffset,
                        targetValue = targetHeightOffset,
                        animationSpec = scrollBehavior.snapAnimationSpec ?: spring(),
                    ) { value, _ ->
                        state.heightOffset = value
                    }
                }
                val cancelJob = launch {
                    snapshotFlow { targetListState.isScrollInProgress }.first { it }
                    animJob.cancel()
                }
                animJob.join()
                cancelJob.cancel()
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
                    titleAlpha = wideChrome.titleAlpha,
                    centerObstructionStart = wideChrome.centerObstructionStart(),
                    backgroundAlpha = { searchBarAlpha },
                    contentModifier = Modifier
                        .wideScreenHorizontalPadding(wideChrome)
                        .glassSearchBarTransition(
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
                                onClick = { searchExpanded = true },
                            ) {
                                Icon(
                                    imageVector = searchIcon,
                                    contentDescription = stringResource(R.string.plugins_search),
                                    tint = colorScheme.onSurface,
                                )
                            }
                            GlassIconButton(
                                onClick = { importLauncher.launch(arrayOf("*/*")) },
                            ) {
                                Icon(
                                    imageVector = addIcon,
                                    contentDescription = stringResource(R.string.plugins_import_local),
                                    tint = colorScheme.onSurface,
                                )
                            }
                            GlassIconButton(
                                onClick = { showRegistryDialog = true },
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
                            Box(modifier = Modifier.fillMaxWidth()) {
                                MiuixSegmentedTabs(
                                    tabs = topTabs,
                                    selectedIndex = subPagerState.currentPage,
                                    backdrop = backdrop,
                                    onSelect = { target ->
                                        scope.launch { subPagerState.animateScrollToPage(target) }
                                    },
                                )
                                if (uiState.updatableCount > 0) {
                                    Row(modifier = Modifier.matchParentSize()) {
                                        Spacer(Modifier.weight(1f))
                                        Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                                            Badge(
                                                modifier = Modifier
                                                    .align(Alignment.TopEnd)
                                                    .padding(top = 7.dp, end = 16.dp),
                                            )
                                        }
                                    }
                                }
                            }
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
                if (pageBgBackdrop != null && isStoreTabVisible) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .layerBackdrop(pageBgBackdrop)
                            .background(colorScheme.surface),
                    )
                }
                HorizontalPager(
                    state = subPagerState,
                    modifier = Modifier
                        .fillMaxSize()
                        .wideScreenHorizontalPadding(wideChrome),
                    beyondViewportPageCount = 1,
                ) { page ->
                    if (page == 0) {
                        InstalledPluginsPage(
                            uiState = uiState,
                            listState = installedListState,
                            isActivePage = subPagerState.targetPage == 0,
                            topPadding = listTopPadding,
                            bottomPadding = listBottomPadding,
                            scrollBehavior = scrollBehavior,
                            refreshTexts = refreshTexts,
                            onRefresh = { viewModel.refreshInstalledAndRuntime(showRefreshIndicator = true) },
                            onSelectDetail = { selectedDetailPluginId = it.manifest.id },
                        )
                    } else {
                        StorePluginsPage(
                            uiState = uiState,
                            listState = storeListState,
                            isActivePage = subPagerState.targetPage == 1,
                            topPadding = listTopPadding,
                            bottomPadding = listBottomPadding,
                            backdrop = pageBgBackdrop,
                            scrollBehavior = scrollBehavior,
                            refreshTexts = refreshTexts,
                            viewModel = viewModel,
                            onRefresh = { viewModel.refreshStore() },
                            onSelectKind = { kind -> viewModel.selectKindFilter(kind) },
                            onInstallClick = { item -> viewModel.prepareStoreInstall(item) },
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
            modifier = Modifier.wideScreenSearchPadding(wideChrome),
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
                            availableUpdate = uiState.updatableStoreById[record.manifest.id],
                            onClick = {
                                searchExpanded = false
                                selectedDetailPluginId = record.manifest.id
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
                            installedRecord = installedMap[item.id],
                            installProgress = uiState.installingPlugins[item.id],
                            viewModel = viewModel,
                            onInstallClick = {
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
    val pendingUpdate = (pendingInstall as? PendingPluginInstall.FromStore)?.takeIf { it.isUpdate }
    val pendingFreshInstall = pendingInstall?.takeIf { pendingUpdate == null }

    var cachedPendingInstall by remember { mutableStateOf<PendingPluginInstall?>(null) }
    if (pendingFreshInstall != null) cachedPendingInstall = pendingFreshInstall
    PluginRiskConfirmDialog(
        show = pendingFreshInstall != null,
        pending = cachedPendingInstall,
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

    var cachedPendingUpdate by remember { mutableStateOf<PendingPluginInstall.FromStore?>(null) }
    if (pendingUpdate != null) cachedPendingUpdate = pendingUpdate
    PluginUpdateConfirmDialog(
        show = pendingUpdate != null,
        pending = cachedPendingUpdate,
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

    var cachedScopePrompt by remember { mutableStateOf<PendingScopePrompt?>(null) }
    val pendingScopePrompt = uiState.pendingScopePrompt
    if (pendingScopePrompt != null) cachedScopePrompt = pendingScopePrompt
    ScopeRequestConfirmDialog(
        show = pendingScopePrompt != null,
        prompt = cachedScopePrompt,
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

    var cachedConflictEnable by remember { mutableStateOf<PendingConflictEnablePrompt?>(null) }
    val pendingConflictEnable = uiState.pendingConflictEnable
    if (pendingConflictEnable != null) cachedConflictEnable = pendingConflictEnable
    ConflictEnableConfirmDialog(
        show = pendingConflictEnable != null,
        prompt = cachedConflictEnable,
        backdrop = glassBackdrop,
        onDismiss = { viewModel.dismissConflictEnablePrompt() },
        onConfirm = { viewModel.confirmConflictEnable() },
    )

    val currentDetailIndex = selectedDetailPluginId?.let { id ->
        uiState.installed.indexOfFirst { it.manifest.id == id }.takeIf { it >= 0 }
    }
    val currentDetail = currentDetailIndex?.let { uiState.installed[it] }
    var cachedDetailRecord by remember { mutableStateOf<InstalledPluginRecord?>(null) }
    var cachedDetailRank by remember { mutableIntStateOf(0) }
    var cachedDetailTotal by remember { mutableIntStateOf(0) }
    var cachedDetailRuntime by remember { mutableStateOf<PluginRuntimeState?>(null) }
    var cachedDetailConflicts by remember {
        mutableStateOf<List<ScopeConflictDetector.ScopeConflict>>(emptyList())
    }
    if (currentDetail != null) {
        cachedDetailRecord = currentDetail
        cachedDetailRank = currentDetailIndex
        cachedDetailTotal = uiState.installed.size
        cachedDetailRuntime = uiState.runtimeStates[currentDetail.manifest.id]
        cachedDetailConflicts = uiState.conflictsByPluginId[currentDetail.manifest.id].orEmpty()
    }
    val detailUpdateItem = cachedDetailRecord?.let { uiState.updatableStoreById[it.manifest.id] }
    val detailInstallProgress = cachedDetailRecord?.let { uiState.installingPlugins[it.manifest.id] }
    PluginDetailBottomSheet(
        show = currentDetail != null,
        record = cachedDetailRecord,
        rankIndex = cachedDetailRank,
        totalInstalledCount = cachedDetailTotal,
        runtimeState = cachedDetailRuntime,
        activeScope = uiState.activeScope,
        conflicts = cachedDetailConflicts,
        availableUpdate = detailUpdateItem,
        installProgress = detailInstallProgress,
        viewModel = viewModel,
        backdrop = glassBackdrop,
        onDismiss = { selectedDetailPluginId = null },
        onUpdateClick = { item -> viewModel.prepareStoreInstall(item) },
        onRequestUninstall = {
            cachedDetailRecord?.let { pendingUninstallPlugin = it }
        },
    )

    var cachedUninstallTarget by remember { mutableStateOf<InstalledPluginRecord?>(null) }
    val uninstallTarget = pendingUninstallPlugin
    if (uninstallTarget != null) cachedUninstallTarget = uninstallTarget
    UninstallConfirmDialog(
        show = uninstallTarget != null,
        record = cachedUninstallTarget,
        backdrop = glassBackdrop,
        onDismiss = { pendingUninstallPlugin = null },
        onConfirm = {
            val target = pendingUninstallPlugin ?: cachedUninstallTarget ?: return@UninstallConfirmDialog
            pendingUninstallPlugin = null
            selectedDetailPluginId = null
            viewModel.uninstallPlugin(target.manifest.id) { removed, retained ->
                showScopeCleanupToasts(context, removed, retained)
            }
        },
    )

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
    isActivePage: Boolean,
    topPadding: androidx.compose.ui.unit.Dp,
    bottomPadding: androidx.compose.ui.unit.Dp,
    scrollBehavior: top.yukonga.miuix.kmp.basic.ScrollBehavior,
    refreshTexts: List<String>,
    onRefresh: () -> Unit,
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
                .overScrollVertical(
                    onOffsetChanged = {
                        if (isActivePage) {
                            scrollBehavior.state.overscrollOffset = it
                        }
                    },
                )
                .scrollEndHaptic()
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = PaddingValues(top = topPadding, bottom = bottomPadding),
            overscrollEffect = null,
        ) {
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
                        availableUpdate = uiState.updatableStoreById[record.manifest.id],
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
    isActivePage: Boolean,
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
    val filtered = remember(uiState.storeItems, uiState.selectedKindFilter) {
        val kindFilter = uiState.selectedKindFilter
        if (kindFilter == null) uiState.storeItems
        else uiState.storeItems.filter { it.kind == kindFilter }
    }
    val (pinnedItems, regularItems) = remember(filtered, uiState.pinnedStoreUpdateIds, installedMap) {
        val pinnedIds = uiState.pinnedStoreUpdateIds
        val pinned = ArrayList<StorePluginItem>()
        val regular = ArrayList<StorePluginItem>(filtered.size)
        for (item in filtered) {
            val rec = installedMap[item.id]
            if (item.id in pinnedIds || (rec != null && item.versionCode > rec.manifest.versionCode)) {
                pinned.add(item)
            } else {
                regular.add(item)
            }
        }
        pinned to regular
    }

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
                .overScrollVertical(
                    onOffsetChanged = {
                        if (isActivePage) {
                            scrollBehavior.state.overscrollOffset = it
                        }
                    },
                )
                .scrollEndHaptic()
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = PaddingValues(top = topPadding, bottom = bottomPadding),
            overscrollEffect = null,
        ) {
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

            when {
                uiState.isLoadingStore && uiState.storeItems.isEmpty() -> {
                    item(key = "store_loading", contentType = "state_card") {
                        EmptyStateCard(
                            title = stringResource(R.string.plugins_loading_store),
                            summary = stringResource(R.string.plugins_empty_store_summary),
                        )
                    }
                }
                uiState.storeError != null && uiState.storeItems.isEmpty() -> {
                    item(key = "store_error", contentType = "state_card") {
                        EmptyStateCard(
                            title = stringResource(R.string.warn),
                            summary = stringResource(R.string.plugins_store_error, uiState.storeError),
                        )
                    }
                }
                filtered.isEmpty() -> {
                    item(key = "store_empty", contentType = "state_card") {
                        EmptyStateCard(
                            title = stringResource(R.string.plugins_empty_store),
                            summary = stringResource(R.string.plugins_empty_store_summary),
                        )
                    }
                }
                else -> {
                    if (pinnedItems.isNotEmpty()) {
                        item(key = "store_updates_hdr", contentType = "section_header") {
                            SmallTitle(
                                text = stringResource(R.string.plugins_store_updates_section, pinnedItems.size),
                                modifier = Modifier.animateItem(),
                            )
                        }
                        items(
                            items = pinnedItems,
                            key = { "store_pinned_${it.id}" },
                            contentType = { "store_card" },
                        ) { item ->
                            StorePluginCard(
                                item = item,
                                installedRecord = installedMap[item.id],
                                installProgress = uiState.installingPlugins[item.id],
                                viewModel = viewModel,
                                onInstallClick = { onInstallClick(item) },
                                onOpenRepo = { onOpenRepo(item.repoUrl) },
                                modifier = Modifier.animateItem(),
                            )
                        }
                        if (regularItems.isNotEmpty()) {
                            item(key = "store_all_hdr", contentType = "section_header") {
                                SmallTitle(
                                    text = stringResource(R.string.plugins_store_all_section),
                                    modifier = Modifier.animateItem(),
                                )
                            }
                        }
                    }
                    items(
                        items = regularItems,
                        key = { "store_regular_${it.id}" },
                        contentType = { "store_card" },
                    ) { item ->
                        StorePluginCard(
                            item = item,
                            installedRecord = installedMap[item.id],
                            installProgress = uiState.installingPlugins[item.id],
                            viewModel = viewModel,
                            onInstallClick = { onInstallClick(item) },
                            onOpenRepo = { onOpenRepo(item.repoUrl) },
                            modifier = Modifier.animateItem(),
                        )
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
private fun RiskDisclaimerCard() {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        colors = CardDefaults.defaultColors(color = colorScheme.errorContainer),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = stringResource(R.string.plugins_risk_banner_title),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = colorScheme.error,
            )
            Text(
                text = stringResource(R.string.plugins_risk_banner_body),
                fontSize = 12.sp,
                color = colorScheme.onErrorContainer,
                lineHeight = 17.sp,
            )
        }
    }
}

/**
 * Unified full-card clickable entry for an installed plugin.
 * Tapping anywhere on the card navigates cleanly into [PluginDetailBottomSheet]
 * where the enable toggle, declarative settings, metadata, and priority controls live.
 */
@Composable
private fun InstalledPluginCard(
    record: InstalledPluginRecord,
    runtimeState: PluginRuntimeState?,
    scopeMissing: Boolean,
    hasConflict: Boolean,
    availableUpdate: StorePluginItem?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val manifest = record.manifest
    val chevronIcon = remember { MiuixIcons.Symbol.ChevronForward.toImageVector(defaultSize = 18.dp) }
    val (statusText, statusBg, statusFg) = statusBadgeColors(record, runtimeState, scopeMissing)

    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 5.dp),
        showIndication = true,
        onClick = onClick,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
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
                    iconCacheVersion = record.sha256,
                    size = 42.dp,
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = manifest.name,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = buildString {
                            append("v").append(manifest.version)
                            if (availableUpdate != null) {
                                append(" → v").append(availableUpdate.version)
                            }
                            if (manifest.author.isNotBlank()) append(" · ").append(manifest.author)
                        },
                        fontSize = 12.sp,
                        color = colorScheme.onSurfaceVariantSummary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(
                    imageVector = chevronIcon,
                    contentDescription = null,
                    tint = colorScheme.onSurfaceVariantActions,
                    modifier = Modifier.size(18.dp),
                )
            }

            if (manifest.description.isNotBlank()) {
                Text(
                    text = manifest.description,
                    fontSize = 13.sp,
                    color = colorScheme.onSurfaceVariantSummary,
                    lineHeight = 18.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SmallBadge(
                    text = kindLabel(manifest.kind),
                    bg = colorScheme.secondaryVariant,
                    fg = colorScheme.onSecondaryVariant,
                )
                SmallBadge(text = statusText, bg = statusBg, fg = statusFg)
                if (availableUpdate != null) {
                    SmallBadge(
                        text = stringResource(R.string.plugins_updatable_badge),
                        bg = Color(0xFFFF6D00).copy(alpha = 0.14f),
                        fg = Color(0xFFE65100),
                    )
                }
                if (hasConflict) {
                    SmallBadge(
                        text = stringResource(R.string.plugins_status_conflict),
                        bg = colorScheme.errorContainer,
                        fg = colorScheme.error,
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
    installedRecord: InstalledPluginRecord?,
    installProgress: PluginInstallProgress?,
    viewModel: PluginViewModel,
    onInstallClick: () -> Unit,
    onOpenRepo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val installedVersionCode = installedRecord?.manifest?.versionCode
    val isUpdatable = installedRecord != null && item.versionCode > installedRecord.manifest.versionCode
    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 5.dp),
        showIndication = true,
        onClick = onOpenRepo,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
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
                        text = buildString {
                            if (isUpdatable) {
                                append("v").append(installedRecord.manifest.version)
                                append(" → v").append(item.version)
                            } else {
                                append("v").append(item.version)
                            }
                            append(" · ").append(item.author.ifBlank { item.id })
                        },
                        fontSize = 12.sp,
                        color = colorScheme.onSurfaceVariantSummary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(10.dp))
                StoreInstallActionButton(
                    installedVersionCode = installedVersionCode,
                    itemVersionCode = item.versionCode,
                    installProgress = installProgress,
                    onClick = onInstallClick,
                )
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
                    bg = colorScheme.secondaryVariant,
                    fg = colorScheme.onSecondaryVariant,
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

/**
 * App-Store style action pill that smoothly transitions into an inline progress fill
 * while downloading/verifying, preventing duplicate concurrent install requests.
 */
@Composable
private fun StoreInstallActionButton(
    installedVersionCode: Int?,
    itemVersionCode: Int,
    installProgress: PluginInstallProgress?,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(10.dp)
    val buttonModifier = Modifier
        .width(78.dp)
        .height(32.dp)
        .clip(shape)

    if (installProgress != null) {
        if (installProgress.stage == PluginInstallStage.CONNECTING) {
            val pulseTransition = rememberInfiniteTransition(label = "pluginConnectPulse")
            val trackAlpha by pulseTransition.animateFloat(
                initialValue = 0.10f,
                targetValue = 0.22f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 700),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "pluginConnectTrackAlpha",
            )
            Box(
                modifier = buttonModifier.background(colorScheme.primary.copy(alpha = trackAlpha)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.plugins_connecting_short),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colorScheme.primary,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            return
        }

        val targetFraction = if (installProgress.stage == PluginInstallStage.VERIFYING) {
            1f
        } else {
            installProgress.progress.coerceIn(0f, 1f)
        }
        val animatedProgress by animateFloatAsState(
            targetValue = targetFraction,
            animationSpec = tween(durationMillis = 160),
            label = "pluginInstallProgress",
        )
        val label = when (installProgress.stage) {
            PluginInstallStage.DOWNLOADING -> "${(animatedProgress * 100f).roundToInt().coerceIn(0, 100)}%"
            PluginInstallStage.VERIFYING -> stringResource(R.string.plugins_verifying_short)
            PluginInstallStage.CONNECTING -> stringResource(R.string.plugins_connecting_short)
        }
        // Dual-layer clipped text inside a fixed-width pill: pixels over the primary fill are
        // always crisp onPrimary, and pixels over the light track are always crisp primary.
        Box(
            modifier = buttonModifier,
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(colorScheme.primary.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colorScheme.primary,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .drawWithContent {
                        clipRect(right = size.width * animatedProgress) {
                            this@drawWithContent.drawContent()
                        }
                    }
                    .background(colorScheme.primary),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colorScheme.onPrimary,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        return
    }

    val canInstall = installedVersionCode == null || itemVersionCode > installedVersionCode
    val actionLabel = when {
        installedVersionCode == null -> stringResource(R.string.plugins_install)
        itemVersionCode > installedVersionCode -> stringResource(R.string.plugins_update)
        else -> stringResource(R.string.plugins_installed_badge)
    }
    Box(
        modifier = buttonModifier
            .background(if (canInstall) colorScheme.primary else colorScheme.secondaryVariant)
            .clickable(enabled = canInstall, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = actionLabel,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (canInstall) colorScheme.onPrimary else colorScheme.onSurfaceVariantSummary,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun PluginRiskConfirmDialog(
    show: Boolean,
    pending: PendingPluginInstall?,
    viewModel: PluginViewModel,
    backdrop: Backdrop?,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    GlassDialog(
        show = show && pending != null,
        backdrop = backdrop,
        title = stringResource(R.string.plugins_risk_dialog_title),
        onDismissRequest = onDismiss,
    ) {
        if (pending == null) return@GlassDialog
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
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.plugins_risk_banner_body),
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = colorScheme.onSurfaceVariantSummary,
                textAlign = TextAlign.Start,
                modifier = Modifier.fillMaxWidth(),
            )

            if (conflicts.isNotEmpty()) {
                val summary = formatConflictList(conflicts)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(colorScheme.errorContainer)
                        .padding(10.dp),
                ) {
                    Text(
                        text = stringResource(R.string.plugins_conflict_install_warning, summary),
                        fontSize = 12.sp,
                        color = colorScheme.onErrorContainer,
                        lineHeight = 17.sp,
                        textAlign = TextAlign.Start,
                    )
                }
            }

            GlassCard(
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        when (pending) {
                            is PendingPluginInstall.FromLocalFile -> PluginIconAvatar(
                                name = name,
                                iconBytes = pending.iconBytes,
                                size = 42.dp,
                            )
                            is PendingPluginInstall.FromStore -> PluginIconAvatar(
                                name = name,
                                remotePluginId = pending.item.id,
                                remoteIconUrl = pending.item.iconUrl,
                                remoteCacheVersion = pending.item.sha256,
                                viewModel = viewModel,
                                size = 42.dp,
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = name,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "$id · v$version",
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                color = colorScheme.onSurfaceVariantSummary,
                            )
                        }
                    }

                    PluginMetadataFields(
                        author = author,
                        kind = kind,
                        targets = targets,
                        permissions = perms,
                        sha256 = sha,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                GlassDialogButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.Reject)
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f),
                    role = GlassDialogButtonRole.Normal,
                ) {
                    DialogButtonLabel(stringResource(android.R.string.cancel))
                }
                GlassDialogButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                        onConfirm()
                    },
                    modifier = Modifier.weight(1f),
                    role = GlassDialogButtonRole.Primary,
                ) {
                    DialogButtonLabel(stringResource(R.string.plugins_risk_dialog_confirm))
                }
            }
        }
    }
}

/**
 * Dedicated update confirmation dialog displaying version transition and scrollable
 * release notes (with capped height so long changelogs never overflow the dialog).
 */
@Composable
private fun PluginUpdateConfirmDialog(
    show: Boolean,
    pending: PendingPluginInstall.FromStore?,
    viewModel: PluginViewModel,
    backdrop: Backdrop?,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    GlassDialog(
        show = show && pending != null,
        backdrop = backdrop,
        title = stringResource(R.string.plugins_update_dialog_title),
        onDismissRequest = onDismiss,
    ) {
        if (pending == null) return@GlassDialog
        val item = pending.item
        val fromVersion = pending.installedVersion.orEmpty()
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    PluginIconAvatar(
                        name = item.name,
                        remotePluginId = item.id,
                        remoteIconUrl = item.iconUrl,
                        remoteCacheVersion = item.sha256,
                        viewModel = viewModel,
                        size = 42.dp,
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = item.name,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = if (fromVersion.isNotBlank()) {
                                "v$fromVersion → v${item.version}"
                            } else {
                                "v${item.version}"
                            },
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            color = colorScheme.onSurfaceVariantSummary,
                        )
                    }
                }
            }

            GlassCard(
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = stringResource(R.string.plugins_changelog_title),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = colorScheme.onSurfaceVariantSummary,
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 240.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        Text(
                            text = item.changelog.ifBlank { stringResource(R.string.plugins_changelog_empty) },
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                            color = if (item.changelog.isNotBlank()) {
                                colorScheme.onSurface
                            } else {
                                colorScheme.onSurfaceVariantSummary
                            },
                            textAlign = TextAlign.Start,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            if (pending.conflicts.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(colorScheme.errorContainer)
                        .padding(10.dp),
                ) {
                    Text(
                        text = stringResource(
                            R.string.plugins_conflict_install_warning,
                            formatConflictList(pending.conflicts),
                        ),
                        fontSize = 12.sp,
                        color = colorScheme.onErrorContainer,
                        lineHeight = 17.sp,
                        textAlign = TextAlign.Start,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                GlassDialogButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.Reject)
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f),
                    role = GlassDialogButtonRole.Normal,
                ) {
                    DialogButtonLabel(stringResource(android.R.string.cancel))
                }
                GlassDialogButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                        onConfirm()
                    },
                    modifier = Modifier.weight(1f),
                    role = GlassDialogButtonRole.Primary,
                ) {
                    DialogButtonLabel(stringResource(R.string.plugins_update_dialog_confirm))
                }
            }
        }
    }
}

/**
 * Standard Miuix [GlassBottomSheet] for plugin enablement, declarative configuration,
 * full non-truncated metadata, dispatch priority ordering, and uninstallation.
 */
@Composable
@SuppressLint("LocalContextGetResourceValueCall")
private fun PluginDetailBottomSheet(
    show: Boolean,
    record: InstalledPluginRecord?,
    rankIndex: Int,
    totalInstalledCount: Int,
    runtimeState: PluginRuntimeState?,
    activeScope: Set<String>,
    conflicts: List<ScopeConflictDetector.ScopeConflict>,
    availableUpdate: StorePluginItem?,
    installProgress: PluginInstallProgress?,
    viewModel: PluginViewModel,
    backdrop: Backdrop?,
    onDismiss: () -> Unit,
    onUpdateClick: (StorePluginItem) -> Unit,
    onRequestUninstall: () -> Unit,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current

    GlassBottomSheet(
        show = show && record != null,
        onDismissRequest = onDismiss,
        backdrop = backdrop,
        title = record?.manifest?.name.orEmpty(),
        enableNestedScroll = true,
        progressiveBlur = backdrop != null,
    ) { contentPadding ->
        if (record == null) return@GlassBottomSheet
        val manifest = record.manifest
        val concreteTargets = manifest.targetPackages.filter { it != "*" }
        val missingScope = manifest.supportsAppHook && concreteTargets.any { it !in activeScope }
        val (statusText, statusBg, statusFg) = statusBadgeColors(record, runtimeState, missingScope)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(
                    top = contentPadding.calculateTopPadding() + 4.dp,
                    bottom = contentPadding.calculateBottomPadding() + 24.dp,
                ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Card 1: Plugin overview, enable toggle, scope action, and diagnostic warnings
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 12.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        PluginIconAvatar(
                            name = manifest.name,
                            iconFilePath = record.iconFilePath,
                            iconCacheVersion = record.sha256,
                            size = 48.dp,
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = "${manifest.id} · v${manifest.version}",
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                color = colorScheme.onSurfaceVariantSummary,
                            )
                            if (manifest.description.isNotBlank()) {
                                Text(
                                    text = manifest.description,
                                    fontSize = 13.sp,
                                    color = colorScheme.onSurface,
                                    lineHeight = 19.sp,
                                )
                            }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(top = 2.dp),
                            ) {
                                SmallBadge(
                                    text = kindLabel(manifest.kind),
                                    bg = colorScheme.secondaryVariant,
                                    fg = colorScheme.onSecondaryVariant,
                                )
                                SmallBadge(text = statusText, bg = statusBg, fg = statusFg)
                            }
                        }
                    }

                    if (availableUpdate != null || installProgress != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.plugins_update_available_title),
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = colorScheme.onSurface,
                                )
                                Text(
                                    text = if (availableUpdate != null) {
                                        "v${manifest.version} → v${availableUpdate.version}"
                                    } else {
                                        "v${manifest.version}"
                                    },
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = colorScheme.onSurfaceVariantSummary,
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            StoreInstallActionButton(
                                installedVersionCode = manifest.versionCode,
                                itemVersionCode = availableUpdate?.versionCode ?: (manifest.versionCode + 1),
                                installProgress = installProgress,
                                onClick = { availableUpdate?.let(onUpdateClick) },
                            )
                        }
                    }

                    SwitchPreference(
                        title = stringResource(R.string.plugins_enable_plugin),
                        summary = statusText,
                        checked = record.enabled,
                        onCheckedChange = { enabled ->
                            viewModel.onTogglePluginEnabled(record, enabled) { removed, retained ->
                                showScopeCleanupToasts(context, removed, retained)
                            }
                        },
                    )

                    if (conflicts.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 16.dp, bottom = 14.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(colorScheme.errorContainer)
                                .padding(10.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.plugins_conflict_install_warning, formatConflictList(conflicts)),
                                fontSize = 12.sp,
                                color = colorScheme.onErrorContainer,
                                lineHeight = 17.sp,
                                textAlign = TextAlign.Start,
                            )
                        }
                    }

                    if (runtimeState != null && runtimeState.lastError.isNotBlank()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 16.dp, bottom = 14.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(colorScheme.errorContainer)
                                .padding(10.dp),
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = stringResource(R.string.plugins_last_error),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colorScheme.error,
                                )
                                Text(
                                    text = runtimeState.lastError,
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = colorScheme.onErrorContainer,
                                    lineHeight = 17.sp,
                                )
                            }
                        }
                    }
                }
            }

            // Card 2: Declarative plugin settings grouped cleanly inside a Miuix GlassCard
            if (manifest.settingsSchema.isNotEmpty()) {
                SmallTitle(
                    text = stringResource(R.string.plugins_settings_section),
                    insideMargin = SheetSectionTitleMargin,
                )
                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        manifest.settingsSchema.forEach { schema ->
                            DeclarativeSettingRow(
                                pluginId = manifest.id,
                                schema = schema,
                                viewModel = viewModel,
                                backdrop = backdrop,
                            )
                        }
                    }
                }
            }

            // Card 3: Structured plugin metadata
            SmallTitle(
                text = stringResource(R.string.plugins_info_section),
                insideMargin = SheetSectionTitleMargin,
            )
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                ) {
                    PluginMetadataFields(
                        author = manifest.author,
                        kind = manifest.kind,
                        targets = manifest.targetPackages,
                        permissions = manifest.permissions,
                        sha256 = record.sha256,
                    )
                }
            }

            // Card 4: Dispatch priority explanation + enabled/disabled move buttons + uninstall
            SmallTitle(
                text = stringResource(R.string.plugins_manage_section),
                insideMargin = SheetSectionTitleMargin,
            )
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = stringResource(R.string.plugins_priority_title),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            color = colorScheme.onSurface,
                        )
                        Text(
                            text = if (totalInstalledCount > 1) {
                                stringResource(R.string.plugins_priority_rank, rankIndex + 1, totalInstalledCount)
                            } else {
                                stringResource(R.string.plugins_priority_only_one)
                            },
                            fontSize = 12.sp,
                            color = colorScheme.onSurfaceVariantSummary,
                            lineHeight = 17.sp,
                        )
                    }

                    if (totalInstalledCount > 1) {
                        val canMoveUp = rankIndex > 0
                        val canMoveDown = rankIndex < totalInstalledCount - 1
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            GlassDialogButton(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
                                    viewModel.movePluginPriority(manifest.id, -1) { newRank, total ->
                                        Toast.makeText(
                                            context,
                                            context.getString(R.string.plugins_priority_moved_toast, newRank, total),
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    }
                                },
                                enabled = canMoveUp,
                                modifier = Modifier.weight(1f),
                                role = GlassDialogButtonRole.Normal,
                            ) {
                                DialogButtonLabel(stringResource(R.string.plugins_priority_up))
                            }
                            GlassDialogButton(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
                                    viewModel.movePluginPriority(manifest.id, 1) { newRank, total ->
                                        Toast.makeText(
                                            context,
                                            context.getString(R.string.plugins_priority_moved_toast, newRank, total),
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    }
                                },
                                enabled = canMoveDown,
                                modifier = Modifier.weight(1f),
                                role = GlassDialogButtonRole.Normal,
                            ) {
                                DialogButtonLabel(stringResource(R.string.plugins_priority_down))
                            }
                        }
                    }

                    GlassDialogButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.Reject)
                            onRequestUninstall()
                        },
                        modifier = Modifier.fillMaxWidth(),
                        role = GlassDialogButtonRole.Destructive,
                    ) {
                        DialogButtonLabel(stringResource(R.string.plugins_uninstall))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PluginMetadataFields(
    author: String,
    kind: PluginKind,
    targets: List<String>,
    permissions: List<String>,
    sha256: String,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (author.isNotBlank()) {
            InfoKeyValueRow(
                label = stringResource(R.string.plugins_author),
                value = author,
                monospace = false,
            )
        }
        InfoKeyValueRow(
            label = stringResource(R.string.plugins_kind),
            value = kindLabel(kind),
            monospace = false,
        )
        TargetAppsSection(targets = targets)
        if (permissions.isNotEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = stringResource(R.string.plugins_permissions),
                    fontSize = 12.sp,
                    color = colorScheme.onSurfaceVariantSummary,
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (perm in permissions) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(colorScheme.secondaryVariant)
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        ) {
                            Text(
                                text = perm,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                color = colorScheme.onSecondaryVariant,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }
        if (sha256.isNotBlank()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(R.string.plugins_sha256),
                    fontSize = 12.sp,
                    color = colorScheme.onSurfaceVariantSummary,
                )
                Text(
                    text = sha256,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = colorScheme.onSurface,
                    lineHeight = 16.sp,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TargetAppsSection(
    targets: List<String>,
) {
    val displayTargets = targets.takeIf { it.isNotEmpty() }
        ?: listOf(stringResource(R.string.plugins_any_app))
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = stringResource(R.string.plugins_targets),
            fontSize = 12.sp,
            color = colorScheme.onSurfaceVariantSummary,
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (pkg in displayTargets) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(colorScheme.secondaryVariant)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = pkg,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = colorScheme.onSecondaryVariant,
                        lineHeight = 15.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun InfoKeyValueRow(
    label: String,
    value: String,
    monospace: Boolean,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            color = colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.padding(end = 12.dp),
        )
        Text(
            text = value,
            fontSize = 12.sp,
            fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
            color = colorScheme.onSurface,
            textAlign = TextAlign.End,
            lineHeight = 17.sp,
            modifier = Modifier.weight(1f, fill = false),
        )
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
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = schema.title,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = colorScheme.onSurface,
                )
                if (schema.summary.isNotBlank()) {
                    Text(
                        text = schema.summary,
                        fontSize = 12.sp,
                        color = colorScheme.onSurfaceVariantSummary,
                        lineHeight = 17.sp,
                    )
                }
                GlassTextField(
                    state = textState,
                    lineLimits = TextFieldLineLimits.SingleLine,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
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
        onDismissRequest = {
            focusManager.clearFocus()
            onDismiss()
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.plugins_registry_hint),
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = colorScheme.onSurfaceVariantSummary,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            GlassTextField(
                state = textState,
                lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 1, maxHeightInLines = 6),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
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
                    DialogButtonLabel(stringResource(R.string.plugins_registry_reset))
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
                    DialogButtonLabel(stringResource(android.R.string.ok))
                }
            }
        }
    }
}

@Composable
private fun ScopeRequestConfirmDialog(
    show: Boolean,
    prompt: PendingScopePrompt?,
    backdrop: Backdrop?,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    GlassDialog(
        show = show && prompt != null,
        backdrop = backdrop,
        title = stringResource(R.string.plugins_scope_prompt_title),
        onDismissRequest = onDismiss,
    ) {
        if (prompt == null) return@GlassDialog
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.plugins_scope_prompt_summary, prompt.pluginName),
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = colorScheme.onSurfaceVariantSummary,
                textAlign = TextAlign.Start,
                modifier = Modifier.fillMaxWidth(),
            )
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                ) {
                    TargetAppsSection(targets = prompt.missingPackages)
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                GlassDialogButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.Reject)
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f),
                    role = GlassDialogButtonRole.Normal,
                ) {
                    DialogButtonLabel(stringResource(android.R.string.cancel))
                }
                GlassDialogButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                        onConfirm()
                    },
                    modifier = Modifier.weight(1f),
                    role = GlassDialogButtonRole.Primary,
                ) {
                    DialogButtonLabel(stringResource(R.string.plugins_scope_prompt_confirm))
                }
            }
        }
    }
}

@Composable
private fun ConflictEnableConfirmDialog(
    show: Boolean,
    prompt: PendingConflictEnablePrompt?,
    backdrop: Backdrop?,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    GlassDialog(
        show = show && prompt != null,
        backdrop = backdrop,
        title = stringResource(R.string.plugins_conflict_title),
        onDismissRequest = onDismiss,
    ) {
        if (prompt == null) return@GlassDialog
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = stringResource(R.string.plugins_conflict_summary, formatConflictList(prompt.conflicts)),
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = colorScheme.onSurfaceVariantSummary,
                textAlign = TextAlign.Start,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                GlassDialogButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.Reject)
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f),
                    role = GlassDialogButtonRole.Normal,
                ) {
                    DialogButtonLabel(stringResource(android.R.string.cancel))
                }
                GlassDialogButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                        onConfirm()
                    },
                    modifier = Modifier.weight(1f),
                    role = GlassDialogButtonRole.Primary,
                ) {
                    DialogButtonLabel(stringResource(R.string.plugins_conflict_enable_confirm))
                }
            }
        }
    }
}

@Composable
private fun UninstallConfirmDialog(
    show: Boolean,
    record: InstalledPluginRecord?,
    backdrop: Backdrop?,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    GlassDialog(
        show = show && record != null,
        backdrop = backdrop,
        title = stringResource(R.string.plugins_uninstall_confirm_title),
        onDismissRequest = onDismiss,
    ) {
        if (record == null) return@GlassDialog
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = stringResource(R.string.plugins_uninstall_confirm_body, record.manifest.name),
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = colorScheme.onSurfaceVariantSummary,
                textAlign = TextAlign.Start,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                GlassDialogButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.Reject)
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f),
                    role = GlassDialogButtonRole.Normal,
                ) {
                    DialogButtonLabel(stringResource(android.R.string.cancel))
                }
                GlassDialogButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                        onConfirm()
                    },
                    modifier = Modifier.weight(1f),
                    role = GlassDialogButtonRole.Destructive,
                ) {
                    DialogButtonLabel(stringResource(R.string.plugins_uninstall))
                }
            }
        }
    }
}

@Composable
private fun DialogButtonLabel(
    text: String,
) {
    Text(
        text = text,
        style = MiuixTheme.textStyles.button,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
    )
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

private val PluginIconCache = LruCache<String, ImageBitmap>(64)

@Composable
private fun PluginIconAvatar(
    name: String,
    modifier: Modifier = Modifier,
    iconFilePath: String = "",
    iconCacheVersion: String = "",
    iconBytes: ByteArray? = null,
    remotePluginId: String = "",
    remoteIconUrl: String = "",
    remoteCacheVersion: String = "",
    viewModel: PluginViewModel? = null,
    size: androidx.compose.ui.unit.Dp = 40.dp,
) {
    val cacheKey = remember(iconFilePath, iconCacheVersion, iconBytes, remotePluginId, remoteIconUrl, remoteCacheVersion) {
        when {
            iconBytes != null && iconBytes.isNotEmpty() -> "bytes:${iconBytes.contentHashCode()}:${iconBytes.size}"
            iconFilePath.isNotBlank() -> "file:$iconFilePath:$iconCacheVersion"
            remoteIconUrl.isNotBlank() -> "remote:$remotePluginId:$remoteCacheVersion:$remoteIconUrl"
            else -> null
        }
    }
    var bitmap by remember(cacheKey) {
        mutableStateOf(cacheKey?.let { PluginIconCache.get(it) })
    }

    LaunchedEffect(cacheKey) {
        if (cacheKey == null || bitmap != null) return@LaunchedEffect
        val decoded = withContext(Dispatchers.IO) {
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
        if (decoded != null) {
            PluginIconCache.put(cacheKey, decoded)
            bitmap = decoded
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
        Text(
            text = text,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = fg,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun statusBadgeColors(
    record: InstalledPluginRecord,
    runtimeState: PluginRuntimeState?,
    scopeMissing: Boolean,
): Triple<String, Color, Color> = when {
    !record.enabled -> Triple(
        stringResource(R.string.plugins_status_disabled),
        colorScheme.secondaryVariant,
        colorScheme.onSurfaceVariantSummary,
    )
    runtimeState?.status == PluginRuntimeStatus.FAULTED -> Triple(
        stringResource(R.string.plugins_status_faulted),
        colorScheme.errorContainer,
        colorScheme.error,
    )
    scopeMissing -> Triple(
        stringResource(R.string.plugins_status_scope_needed),
        colorScheme.errorContainer,
        colorScheme.onErrorContainer,
    )
    else -> Triple(
        stringResource(R.string.plugins_status_loaded),
        colorScheme.tertiaryContainer,
        colorScheme.onTertiaryContainer,
    )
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
