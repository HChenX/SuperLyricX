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
import android.widget.Toast
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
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
import com.hchen.superlyricx.R
import com.hchen.superlyricx.network.recognition.RecognitionEngineMode
import com.hchen.superlyricx.service.config.EngineLyricSource
import com.hchen.superlyricx.service.config.EngineResolutionState
import com.hchen.superlyricx.service.config.EngineStatusSnapshot
import com.hchen.superlyricx.service.config.OffsetCalibrationMethod
import com.hchen.superlyricx.service.config.OffsetCalibrationState
import com.hchen.superlyricx.ui.data.LocalGlassBackdrop
import com.hchen.superlyricx.ui.data.LocalPagerState
import com.hchen.superlyricx.ui.data.LocalViewModel
import com.hchen.superlyricx.ui.data.LocalWideScreenChrome
import com.hchen.superlyricx.ui.data.UIConstants
import com.hchen.superlyricx.ui.data.contentPaddingValues
import com.hchen.superlyricx.ui.data.wideScreenHorizontalPadding
import com.hchen.superlyricx.ui.effect.rememberBlurBackdrop
import com.hchen.superlyricx.ui.navigation.AppRoute
import com.hchen.superlyricx.ui.navigation.LocalNavigator
import com.hchen.superlyricx.utils.LauncherIconController
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

@Composable
@SuppressLint("LocalContextGetResourceValueCall")
fun HomeLayout(
    paddingValues: PaddingValues,
    modifier: Modifier = Modifier,
    isWideScreen: Boolean = false,
) {
    val context = LocalContext.current
    val viewModel = LocalViewModel.current
    val pagerState = LocalPagerState.current
    val navigator = LocalNavigator.current
    val wideChrome = LocalWideScreenChrome.current

    val settings by viewModel.settings.collectAsState()
    val logLevel by viewModel.logLevel.collectAsState()
    val status by viewModel.engineStatus.collectAsState()

    val backdrop = rememberBlurBackdrop()
    val glassBackdrop = LocalGlassBackdrop.current ?: backdrop
    val blurActive = backdrop != null
    val scrollBehavior = MiuixScrollBehavior()
    val listState = rememberLazyListState()
    val isContentScrolled by remember(listState) {
        derivedStateOf { listState.canScrollBackward }
    }
    val lifecycleOwner = LocalLifecycleOwner.current

    var launcherHidden by remember { mutableStateOf(LauncherIconController.isHidden(context)) }
    var showAuddKeyDialog by remember { mutableStateOf(false) }
    var showClearCacheDialog by remember { mutableStateOf(false) }

    LaunchedEffect(pagerState.currentPage, lifecycleOwner) {
        if (pagerState.currentPage != UIConstants.HOME_PAGE_INDEX) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                viewModel.refreshStatus()
                delay(2_000L)
            }
        }
    }

    val recognitionModes = RecognitionEngineMode.entries
    val recognitionModeLabels = remember {
        recognitionModes.map { mode ->
            context.getString(recognitionModeLabelRes(mode))
        }
    }
    val logLevels = remember {
        listOf(
            context.getString(R.string.log_I),
            context.getString(R.string.log_W),
            context.getString(R.string.log_E),
            context.getString(R.string.log_D),
        )
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        popupHost = {},
        topBar = {
            GlassTopAppBar(
                title = stringResource(R.string.app_name),
                isContentScrolled = isContentScrolled,
                expandable = !isWideScreen,
                progressiveBlur = blurActive,
                backdrop = backdrop,
                scrollBehavior = scrollBehavior,
                defaultWindowInsetsPadding = false,
                contentModifier = Modifier.wideScreenHorizontalPadding(wideChrome),
                titleAlpha = wideChrome.titleAlpha,
                centerObstructionStart = wideChrome.centerObstructionStart(),
            )
        },
    ) { pv ->
        Box(modifier = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .scrollEndHaptic()
                    .overScrollVertical(
                        onOffsetChanged = { scrollBehavior.state.overscrollOffset = it },
                    )
                    .nestedScroll(scrollBehavior.nestedScrollConnection),
                contentPadding = wideChrome.contentPaddingValues(
                    top = pv.calculateTopPadding(),
                    bottom = paddingValues.calculateBottomPadding() + 12.dp,
                ),
                overscrollEffect = null,
            ) {
                item(key = "status_title") {
                    SmallTitle(
                        text = stringResource(R.string.engine_status_section),
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                item(key = "status_card") {
                    EngineStatusCard(
                        status = status,
                        onRefresh = { viewModel.refreshStatus() },
                    )
                }

                item(key = "capture_title") {
                    SmallTitle(
                        text = stringResource(R.string.settings_capture_section),
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                item(key = "capture_card") {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp)
                            .padding(bottom = 12.dp)
                    ) {
                        SwitchPreference(
                            checked = settings.privilegedCaptureEnabled,
                            onCheckedChange = { viewModel.setPrivilegedCapture(it) },
                            title = stringResource(R.string.setting_privileged_capture),
                            summary = stringResource(R.string.setting_privileged_capture_summary),
                        )
                        SwitchPreference(
                            checked = settings.hookCaptureBypassEnabled,
                            onCheckedChange = { viewModel.setHookCaptureBypass(it) },
                            title = stringResource(R.string.setting_hook_capture_bypass),
                            summary = stringResource(R.string.setting_hook_capture_bypass_summary),
                        )
                        GlassDropdownPreference(
                            items = recognitionModeLabels,
                            selectedIndex = recognitionModes.indexOf(settings.recognitionMode).coerceAtLeast(0),
                            title = stringResource(R.string.setting_recognition_engine),
                            summary = stringResource(R.string.setting_recognition_engine_summary),
                            backdrop = glassBackdrop,
                            onSelectedIndexChange = { index ->
                                recognitionModes.getOrNull(index)?.let { viewModel.setRecognitionMode(it) }
                            },
                        )
                        ArrowPreference(
                            title = stringResource(R.string.setting_audd_key),
                            summary = if (settings.auddApiKey.isNotBlank()) {
                                stringResource(R.string.setting_audd_key_set)
                            } else {
                                stringResource(R.string.setting_audd_key_unset)
                            },
                            onClick = { showAuddKeyDialog = true },
                        )
                        SwitchPreference(
                            checked = settings.offsetCalibrationEnabled,
                            onCheckedChange = { viewModel.setOffsetCalibration(it) },
                            title = stringResource(R.string.setting_offset_calibration),
                            summary = stringResource(R.string.setting_offset_calibration_summary),
                        )
                        ArrowPreference(
                            title = stringResource(R.string.blacklist_title),
                            summary = if (settings.blacklistedPackages.isNotEmpty()) {
                                stringResource(
                                    R.string.blacklist_entry_summary_count,
                                    settings.blacklistedPackages.size,
                                )
                            } else {
                                stringResource(R.string.blacklist_entry_summary_empty)
                            },
                            onClick = {
                                navigator.push(AppRoute.Blacklist)
                            },
                        )
                    }
                }

                item(key = "general_title") {
                    SmallTitle(
                        text = stringResource(R.string.settings_general_section),
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                item(key = "general_card") {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp)
                            .padding(bottom = 12.dp)
                    ) {
                        GlassDropdownPreference(
                            items = logLevels,
                            selectedIndex = logLevel.coerceIn(0, logLevels.lastIndex),
                            title = stringResource(R.string.log_level),
                            summary = stringResource(R.string.log_level_summary),
                            backdrop = glassBackdrop,
                            onSelectedIndexChange = { index ->
                                viewModel.setLogLevel(index)
                            },
                        )
                        ArrowPreference(
                            title = stringResource(R.string.clear_cache),
                            summary = stringResource(R.string.clear_cache_summary),
                            onClick = { showClearCacheDialog = true },
                        )
                        SwitchPreference(
                            checked = launcherHidden,
                            onCheckedChange = { hidden ->
                                if (LauncherIconController.setHidden(context, hidden)) {
                                    launcherHidden = hidden
                                } else {
                                    Toast.makeText(context, R.string.icon_toggle_failed, Toast.LENGTH_SHORT).show()
                                }
                            },
                            title = stringResource(R.string.hide_icon),
                            summary = stringResource(R.string.hide_icon_summary),
                        )
                    }
                }
            }
        }

        AuddKeyDialog(
            show = showAuddKeyDialog,
            initialKey = settings.auddApiKey,
            backdrop = glassBackdrop,
            onDismiss = { showAuddKeyDialog = false },
            onSave = { viewModel.setAuddApiKey(it) },
        )

        ClearCacheConfirmDialog(
            show = showClearCacheDialog,
            backdrop = glassBackdrop,
            onDismiss = { showClearCacheDialog = false },
            onConfirm = {
                showClearCacheDialog = false
                viewModel.clearCaches { ok ->
                    Toast.makeText(
                        context,
                        if (ok) R.string.cleared else R.string.clear_failed,
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            },
        )
    }
}

@Composable
private fun ClearCacheConfirmDialog(
    show: Boolean,
    backdrop: Backdrop?,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    GlassDialog(
        show = show,
        backdrop = backdrop,
        title = stringResource(R.string.clear_cache_confirm_title),
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = stringResource(R.string.clear_cache_confirm_body),
                fontSize = 14.sp,
                lineHeight = 20.sp,
                color = colorScheme.onSurfaceVariantSummary,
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
                    Text(
                        text = stringResource(android.R.string.cancel),
                        style = MiuixTheme.textStyles.button,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                GlassDialogButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                        onConfirm()
                    },
                    modifier = Modifier.weight(1f),
                    role = GlassDialogButtonRole.Primary,
                ) {
                    Text(
                        text = stringResource(R.string.clear_cache_confirm_action),
                        style = MiuixTheme.textStyles.button,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun AuddKeyDialog(
    show: Boolean,
    initialKey: String,
    backdrop: Backdrop?,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val focusManager = LocalFocusManager.current
    val textFieldState = rememberTextFieldState(initialKey)

    LaunchedEffect(show) {
        if (show) {
            textFieldState.setTextAndPlaceCursorAtEnd(initialKey)
        }
    }

    GlassDialog(
        show = show,
        backdrop = backdrop,
        title = stringResource(R.string.setting_audd_key),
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
                text = stringResource(R.string.setting_audd_key_hint),
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = colorScheme.onSurfaceVariantSummary,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            GlassTextField(
                state = textFieldState,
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
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f),
                    role = GlassDialogButtonRole.Normal,
                ) {
                    Text(
                        text = stringResource(android.R.string.cancel),
                        style = MiuixTheme.textStyles.button,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                GlassDialogButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                        focusManager.clearFocus()
                        onSave(textFieldState.text.toString().replace("\r", "").replace("\n", "").trim())
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f),
                    role = GlassDialogButtonRole.Primary,
                ) {
                    Text(
                        text = stringResource(android.R.string.ok),
                        style = MiuixTheme.textStyles.button,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun EngineStatusCard(
    status: EngineStatusSnapshot,
    onRefresh: () -> Unit,
) {
    val hasSession = status.activePackage.isNotBlank() || status.title.isNotBlank()
    val headline = when {
        status.title.isNotBlank() -> status.title
        status.activePackage.isNotBlank() -> status.activePackage
        else -> stringResource(R.string.engine_idle_headline)
    }
    val subtitle = when {
        status.title.isNotBlank() -> listOfNotNull(
            status.artist.takeIf { it.isNotBlank() },
            status.activePackage.takeIf { it.isNotBlank() },
        ).joinToString(" · ")
        status.activePackage.isNotBlank() -> stringResource(R.string.engine_active_package)
        else -> stringResource(R.string.engine_idle_subtitle)
    }
    val headerTone = resolutionBadgeTone(status.resolutionState)
    val (pillBg, pillFg) = when (headerTone) {
        HeaderPillTone.ACTIVE -> colorScheme.primaryContainer to colorScheme.onPrimaryContainer
        HeaderPillTone.WARN -> colorScheme.errorContainer to colorScheme.error
        HeaderPillTone.NEUTRAL -> colorScheme.tertiaryContainer to colorScheme.onTertiaryContainer
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .padding(bottom = 12.dp),
        showIndication = true,
        onClick = onRefresh,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = headline,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (subtitle.isNotBlank()) {
                        Text(
                            text = subtitle,
                            fontSize = 12.sp,
                            color = colorScheme.onSurfaceVariantSummary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(pillBg)
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = resolutionStateLabel(status.resolutionState),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = pillFg,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }

            Spacer(Modifier.height(2.dp))

            StatusRow(
                label = stringResource(R.string.engine_lyric_source),
                value = lyricSourceLabel(status),
                valueColor = if (status.lyricSource == EngineLyricSource.NONE) {
                    colorScheme.onSurfaceVariantSummary
                } else {
                    colorScheme.onSurface
                },
            )
            StatusRow(
                label = stringResource(R.string.engine_offset_calibration),
                value = offsetCalibrationLabel(status),
                valueColor = offsetCalibrationTextColor(status.offsetCalibrationState),
            )
            val offsetPrefix = if (status.offsetMs > 0L) "+" else ""
            StatusRow(
                label = stringResource(R.string.engine_offset_ms),
                value = "${offsetPrefix}${status.offsetMs} ms",
                valueColor = if (status.offsetMs != 0L) colorScheme.primary else colorScheme.onSurface,
                monospace = true,
            )
            if (hasSession) {
                StatusRow(
                    label = stringResource(R.string.engine_pollution_status),
                    value = stringResource(
                        if (status.pollutionDetected) R.string.engine_pollution_detected
                        else R.string.engine_pollution_clean
                    ),
                    valueColor = if (status.pollutionDetected) {
                        colorScheme.error
                    } else {
                        colorScheme.onSurfaceVariantSummary
                    },
                )
            }
        }
    }
}

private enum class HeaderPillTone {
    NEUTRAL,
    ACTIVE,
    WARN,
}

private fun resolutionBadgeTone(state: EngineResolutionState): HeaderPillTone = when (state) {
    EngineResolutionState.MATCHED,
    EngineResolutionState.NATIVE_API,
    EngineResolutionState.PLUGIN_HOLDING,
    EngineResolutionState.PLUGIN_RESOLVING,
    EngineResolutionState.RESOLVING_METADATA,
    EngineResolutionState.AUDIO_CAPTURING -> HeaderPillTone.ACTIVE
    EngineResolutionState.TRANSIENT_FAILURE -> HeaderPillTone.WARN
    EngineResolutionState.IDLE,
    EngineResolutionState.NO_LYRICS -> HeaderPillTone.NEUTRAL
}

@Composable
private fun resolutionStateLabel(state: EngineResolutionState): String = when (state) {
    EngineResolutionState.IDLE -> stringResource(R.string.engine_state_idle)
    EngineResolutionState.NATIVE_API -> stringResource(R.string.engine_state_native_api)
    EngineResolutionState.PLUGIN_HOLDING -> stringResource(R.string.engine_state_plugin_holding)
    EngineResolutionState.PLUGIN_RESOLVING -> stringResource(R.string.engine_state_plugin_resolving)
    EngineResolutionState.RESOLVING_METADATA -> stringResource(R.string.engine_state_resolving_metadata)
    EngineResolutionState.AUDIO_CAPTURING -> stringResource(R.string.engine_state_audio_capturing)
    EngineResolutionState.MATCHED -> stringResource(R.string.engine_state_matched)
    EngineResolutionState.NO_LYRICS -> stringResource(R.string.engine_state_no_lyrics)
    EngineResolutionState.TRANSIENT_FAILURE -> stringResource(R.string.engine_state_transient_failure)
}

@Composable
private fun lyricSourceLabel(status: EngineStatusSnapshot): String {
    val providerName = lyricProviderLabel(status.lyricProvider)
    val base = when (status.lyricSource) {
        EngineLyricSource.NONE -> stringResource(R.string.engine_source_none)
        EngineLyricSource.NATIVE_API -> stringResource(R.string.engine_source_native_api)
        EngineLyricSource.PLUGIN -> return if (status.pluginName.isNotBlank()) {
            stringResource(R.string.engine_source_plugin_named, status.pluginName)
        } else {
            stringResource(R.string.engine_source_plugin)
        }
        EngineLyricSource.METADATA_ONLINE -> stringResource(R.string.engine_source_metadata_online)
        EngineLyricSource.SHAZAM -> stringResource(R.string.engine_source_shazam)
        EngineLyricSource.NETEASE_AFP -> stringResource(R.string.engine_source_netease_afp)
        EngineLyricSource.AUDD -> stringResource(R.string.engine_source_audd)
    }
    return if (providerName.isNotEmpty()) {
        stringResource(R.string.engine_source_with_detail, base, providerName)
    } else {
        base
    }
}

@Composable
private fun lyricProviderLabel(provider: String): String = when (provider.lowercase()) {
    "qq" -> stringResource(R.string.engine_provider_qq)
    "kugou" -> stringResource(R.string.engine_provider_kugou)
    "netease" -> stringResource(R.string.engine_provider_netease)
    "lrclib" -> stringResource(R.string.engine_provider_lrclib)
    else -> ""
}

@Composable
private fun offsetCalibrationLabel(status: EngineStatusSnapshot): String {
    val methodName = offsetMethodLabel(status.offsetCalibrationMethod)
    return when (status.offsetCalibrationState) {
        OffsetCalibrationState.IDLE -> stringResource(R.string.engine_offset_cal_idle)
        OffsetCalibrationState.DISABLED -> stringResource(R.string.engine_offset_cal_disabled)
        OffsetCalibrationState.WAITING_CHECKPOINT -> if (status.offsetCheckpointTotal > 0) {
            stringResource(
                R.string.engine_offset_cal_waiting_cp,
                status.offsetCheckpointIndex.coerceAtLeast(1),
                status.offsetCheckpointTotal,
            )
        } else {
            stringResource(R.string.engine_offset_cal_waiting)
        }
        OffsetCalibrationState.PAUSED -> stringResource(R.string.engine_offset_cal_paused)
        OffsetCalibrationState.CALIBRATING -> stringResource(
            R.string.engine_offset_cal_calibrating,
            status.offsetCheckpointIndex.coerceAtLeast(1),
            status.offsetCheckpointTotal.coerceAtLeast(1),
        )
        OffsetCalibrationState.NEED_CONFIRMATION -> {
            val prov = status.offsetProvisionalMs ?: 0L
            val sign = if (prov > 0L) "+" else ""
            stringResource(R.string.engine_offset_cal_confirming, "${sign}${prov} ms")
        }
        OffsetCalibrationState.LOCKED -> if (methodName.isNotEmpty()) {
            stringResource(R.string.engine_offset_cal_locked_method, methodName)
        } else {
            stringResource(R.string.engine_offset_cal_locked)
        }
        OffsetCalibrationState.KEEP_ZERO -> if (methodName.isNotEmpty()) {
            stringResource(R.string.engine_offset_cal_keep_zero_method, methodName)
        } else {
            stringResource(R.string.engine_offset_cal_keep_zero)
        }
        OffsetCalibrationState.UNAVAILABLE -> stringResource(R.string.engine_offset_cal_unavailable)
    }
}

@Composable
private fun offsetMethodLabel(method: OffsetCalibrationMethod): String = when (method) {
    OffsetCalibrationMethod.NONE -> ""
    OffsetCalibrationMethod.CACHE -> stringResource(R.string.engine_offset_method_cache)
    OffsetCalibrationMethod.BLUETOOTH -> stringResource(R.string.engine_offset_method_bluetooth)
    OffsetCalibrationMethod.RECOGNITION -> stringResource(R.string.engine_offset_method_recognition)
    OffsetCalibrationMethod.FINGERPRINT -> stringResource(R.string.engine_offset_method_fingerprint)
    OffsetCalibrationMethod.ENVELOPE -> stringResource(R.string.engine_offset_method_envelope)
    OffsetCalibrationMethod.PLUGIN -> stringResource(R.string.engine_offset_method_plugin)
}

@Composable
private fun offsetCalibrationTextColor(state: OffsetCalibrationState): Color = when (state) {
    OffsetCalibrationState.IDLE,
    OffsetCalibrationState.DISABLED,
    OffsetCalibrationState.PAUSED -> colorScheme.onSurfaceVariantSummary
    OffsetCalibrationState.WAITING_CHECKPOINT,
    OffsetCalibrationState.CALIBRATING,
    OffsetCalibrationState.NEED_CONFIRMATION -> colorScheme.primary
    OffsetCalibrationState.LOCKED,
    OffsetCalibrationState.KEEP_ZERO -> colorScheme.onSurface
    OffsetCalibrationState.UNAVAILABLE -> colorScheme.error
}

@Composable
private fun StatusRow(
    label: String,
    value: String,
    valueColor: Color = colorScheme.onSurface,
    monospace: Boolean = false,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            color = colorScheme.onSurfaceVariantSummary,
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = value,
            modifier = Modifier.weight(1f, fill = false),
            fontSize = 13.sp,
            fontFamily = if (monospace) FontFamily.Monospace else null,
            fontWeight = FontWeight.Medium,
            color = valueColor,
            textAlign = TextAlign.End,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun recognitionModeLabelRes(mode: RecognitionEngineMode): Int = when (mode) {
    RecognitionEngineMode.DUAL -> R.string.recognition_mode_dual
    RecognitionEngineMode.SHAZAM -> R.string.recognition_mode_shazam
    RecognitionEngineMode.NETEASE_AFP -> R.string.recognition_mode_afp
    RecognitionEngineMode.OFF -> R.string.recognition_mode_off
}
