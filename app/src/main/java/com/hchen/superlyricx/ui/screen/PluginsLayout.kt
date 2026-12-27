package com.hchen.superlyricx.ui.screen

import android.annotation.SuppressLint
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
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
import com.hchen.superlyricx.ui.effect.BlurredBar
import com.hchen.superlyricx.ui.effect.rememberBlurBackdrop
import com.hchen.superlyricx.ui.viewmodel.PendingConflictEnablePrompt
import com.hchen.superlyricx.ui.viewmodel.PendingPluginInstall
import com.hchen.superlyricx.ui.viewmodel.PendingScopePrompt
import com.hchen.superlyricx.ui.viewmodel.PluginViewModel
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.AddCircle
import top.yukonga.miuix.kmp.icon.symbol.More
import top.yukonga.miuix.kmp.icon.symbol.Refresh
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
    val viewModel = LocalPluginViewModel.current
    val pagerState = LocalPagerState.current
    val uiState by viewModel.state.collectAsState()

    val backdrop = rememberBlurBackdrop()
    val glassBackdrop = LocalGlassBackdrop.current ?: backdrop
    val blurActive = backdrop != null
    val scrollBehavior = MiuixScrollBehavior()

    var selectedTab by remember { mutableIntStateOf(0) } // 0 = Installed, 1 = Store
    var selectedDetailPlugin by remember { mutableStateOf<InstalledPluginRecord?>(null) }
    var showRegistryDialog by remember { mutableStateOf(false) }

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

    LaunchedEffect(pagerState.currentPage) {
        if (pagerState.currentPage == UIConstants.PLUGINS_PAGE_INDEX) {
            viewModel.refreshInstalledAndRuntime()
            if (uiState.storeItems.isEmpty() && uiState.storeError == null) {
                viewModel.refreshStore()
            }
        }
    }

    val topActions: @Composable () -> Unit = {
        Row(
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(end = 8.dp),
        ) {
            IconButton(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                    importLauncher.launch(arrayOf("*/*"))
                },
            ) {
                Icon(
                    imageVector = MiuixIcons.Symbol.AddCircle.toImageVector(),
                    contentDescription = stringResource(R.string.plugins_import_local),
                    tint = colorScheme.onSurface,
                    modifier = Modifier.size(22.dp),
                )
            }
            IconButton(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                    viewModel.refreshInstalledAndRuntime()
                    viewModel.refreshStore()
                },
            ) {
                Icon(
                    imageVector = MiuixIcons.Symbol.Refresh.toImageVector(),
                    contentDescription = stringResource(R.string.plugins_refresh_store),
                    tint = colorScheme.onSurface,
                    modifier = Modifier.size(22.dp),
                )
            }
            IconButton(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                    showRegistryDialog = true
                },
            ) {
                Icon(
                    imageVector = MiuixIcons.Symbol.More.toImageVector(),
                    contentDescription = stringResource(R.string.plugins_registry_settings),
                    tint = colorScheme.onSurface,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            BlurredBar(backdrop = backdrop, blurEnabled = blurActive) {
                if (isWideScreen) {
                    SmallTopAppBar(
                        title = stringResource(R.string.plugins),
                        defaultWindowInsetsPadding = false,
                        color = if (blurActive) Color.Transparent else colorScheme.surface,
                        actions = { topActions() },
                    )
                } else {
                    TopAppBar(
                        title = stringResource(R.string.plugins),
                        defaultWindowInsetsPadding = false,
                        color = if (blurActive) Color.Transparent else colorScheme.surface,
                        scrollBehavior = scrollBehavior,
                        actions = { topActions() },
                    )
                }
            }
        },
        popupHost = {},
    ) { topPadding ->
        val contentPadding = PaddingValues(
            top = topPadding.calculateTopPadding() + 8.dp,
            bottom = paddingValues.calculateBottomPadding() + 16.dp,
        )
        Box(modifier = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .overScrollVertical()
                    .scrollEndHaptic()
                    .nestedScroll(scrollBehavior.nestedScrollConnection),
                contentPadding = contentPadding,
            ) {
                item(key = "segmented_tabs") {
                    SegmentedPluginTabs(
                        selectedTab = selectedTab,
                        installedCount = uiState.installed.size,
                        storeCount = uiState.storeItems.size,
                        onSelect = { selectedTab = it },
                    )
                }

                if (uiState.isInstalling) {
                    item(key = "installing_banner") {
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
                }

                if (selectedTab == 0) {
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
                                onToggleEnabled = { enabled ->
                                    haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                                    viewModel.onTogglePluginEnabled(record, enabled) { removed, retained ->
                                        showScopeCleanupToasts(context, removed, retained)
                                    }
                                },
                                onClick = { selectedDetailPlugin = record },
                            )
                        }
                    }
                } else {
                    item(key = "risk_banner") {
                        RiskDisclaimerCard(
                            extraDisclaimer = uiState.storeDisclaimer,
                        )
                    }

                    item(key = "store_filters") {
                        StoreSearchAndFilters(
                            query = uiState.searchQuery,
                            selectedKind = uiState.selectedKindFilter,
                            onQueryChange = viewModel::updateSearchQuery,
                            onSelectKind = viewModel::selectKindFilter,
                        )
                    }

                    if (uiState.isLoadingStore) {
                        item(key = "store_loading") {
                            EmptyStateCard(
                                title = stringResource(R.string.plugins_loading_store),
                                summary = uiState.storeRegistryUrl,
                            )
                        }
                    } else if (uiState.storeError != null && uiState.storeItems.isEmpty()) {
                        item(key = "store_error") {
                            EmptyStateCard(
                                title = stringResource(R.string.warn),
                                summary = stringResource(R.string.plugins_store_error, uiState.storeError.orEmpty()),
                            )
                        }
                    } else {
                        val filtered = uiState.storeItems.filter { item ->
                            val kindOk = uiState.selectedKindFilter == null || item.kind == uiState.selectedKindFilter
                            val q = uiState.searchQuery.trim()
                            val queryOk = q.isEmpty() ||
                                item.name.contains(q, ignoreCase = true) ||
                                item.id.contains(q, ignoreCase = true) ||
                                item.description.contains(q, ignoreCase = true) ||
                                item.targetPackages.any { it.contains(q, ignoreCase = true) }
                            kindOk && queryOk
                        }
                        if (filtered.isEmpty()) {
                            item(key = "store_empty") {
                                EmptyStateCard(
                                    title = stringResource(R.string.plugins_empty_store),
                                    summary = uiState.storeRegistryUrl,
                                )
                            }
                        } else {
                            val installedMap = uiState.installed.associateBy { it.manifest.id }
                            items(filtered, key = { it.id }) { item ->
                                val existing = installedMap[item.id]
                                StorePluginCard(
                                    item = item,
                                    installedVersionCode = existing?.manifest?.versionCode,
                                    onInstallClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.Confirm)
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
        }
    }

    val pendingInstall = uiState.pendingInstall
    if (pendingInstall != null) {
        PluginRiskConfirmDialog(
            pending = pendingInstall,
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
private fun SegmentedPluginTabs(
    selectedTab: Int,
    installedCount: Int,
    storeCount: Int,
    onSelect: (Int) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(colorScheme.surfaceContainerHigh)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        SegmentChip(
            label = "${stringResource(R.string.plugins_tab_installed)} ($installedCount)",
            selected = selectedTab == 0,
            modifier = Modifier.weight(1f),
            onClick = { onSelect(0) },
        )
        SegmentChip(
            label = "${stringResource(R.string.plugins_tab_store)} ($storeCount)",
            selected = selectedTab == 1,
            modifier = Modifier.weight(1f),
            onClick = { onSelect(1) },
        )
    }
}

@Composable
private fun SegmentChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) colorScheme.primary else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) colorScheme.onPrimary else colorScheme.onSurfaceVariantSummary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun RiskDisclaimerCard(extraDisclaimer: String) {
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
                text = extraDisclaimer.ifBlank { stringResource(R.string.plugins_risk_banner_body) },
                fontSize = 12.sp,
                color = colorScheme.onSurfaceVariantSummary,
                lineHeight = 17.sp,
            )
        }
    }
}

@Composable
private fun StoreSearchAndFilters(
    query: String,
    selectedKind: PluginKind?,
    onQueryChange: (String) -> Unit,
    onSelectKind: (PluginKind?) -> Unit,
) {
    val searchState = rememberTextFieldState(initialText = query)
    LaunchedEffect(searchState.text) {
        onQueryChange(searchState.text.toString())
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        GlassTextField(
            state = searchState,
            label = stringResource(R.string.plugins_search_hint),
            lineLimits = TextFieldLineLimits.SingleLine,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterPill(
                label = stringResource(R.string.plugins_filter_all),
                selected = selectedKind == null,
                onClick = { onSelectKind(null) },
            )
            FilterPill(
                label = stringResource(R.string.plugins_kind_app_hook),
                selected = selectedKind == PluginKind.APP_HOOK,
                onClick = { onSelectKind(PluginKind.APP_HOOK) },
            )
            FilterPill(
                label = stringResource(R.string.plugins_kind_resolver),
                selected = selectedKind == PluginKind.RESOLVER,
                onClick = { onSelectKind(PluginKind.RESOLVER) },
            )
            FilterPill(
                label = stringResource(R.string.plugins_kind_hybrid),
                selected = selectedKind == PluginKind.HYBRID,
                onClick = { onSelectKind(PluginKind.HYBRID) },
            )
        }
    }
}

@Composable
private fun FilterPill(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(if (selected) colorScheme.primaryContainer else colorScheme.surfaceContainerHigh)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) colorScheme.onPrimaryContainer else colorScheme.onSurfaceVariantSummary,
        )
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
) {
    val manifest = record.manifest
    Card(
        modifier = Modifier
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
    onInstallClick: () -> Unit,
    onOpenRepo: () -> Unit,
) {
    Card(
        modifier = Modifier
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

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassDialogButton(
                    onClick = { viewModel.movePluginPriority(manifest.id, -1) },
                    modifier = Modifier.weight(1f),
                    role = GlassDialogButtonRole.Normal,
                ) {
                    Text(text = stringResource(R.string.plugins_priority_up), fontSize = 12.sp)
                }
                GlassDialogButton(
                    onClick = { viewModel.movePluginPriority(manifest.id, 1) },
                    modifier = Modifier.weight(1f),
                    role = GlassDialogButtonRole.Normal,
                ) {
                    Text(text = stringResource(R.string.plugins_priority_down), fontSize = 12.sp)
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                    onClick = onDismiss,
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
    val textState = rememberTextFieldState(initialText = currentUrl)
    LaunchedEffect(show, currentUrl) {
        if (show) textState.setTextAndPlaceCursorAtEnd(currentUrl)
    }
    GlassDialog(
        show = show,
        backdrop = backdrop,
        title = stringResource(R.string.plugins_registry_settings),
        summary = stringResource(R.string.plugins_registry_hint),
        onDismissRequest = onDismiss,
    ) {
        GlassTextField(
            state = textState,
            label = stringResource(R.string.plugins_registry_settings),
            lineLimits = TextFieldLineLimits.SingleLine,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassDialogButton(
                onClick = {
                    onSave(PluginStoreRepository.DEFAULT_GITHUB_INDEX_URL)
                    onDismiss()
                },
                modifier = Modifier.weight(1f),
                role = GlassDialogButtonRole.Normal,
            ) {
                Text(text = stringResource(R.string.plugins_registry_reset), fontSize = 12.sp)
            }
            GlassDialogButton(
                onClick = {
                    onSave(textState.text.toString())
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
