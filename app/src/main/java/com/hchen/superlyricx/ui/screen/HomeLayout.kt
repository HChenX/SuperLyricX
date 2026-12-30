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
import com.hchen.superlyricx.R
import com.hchen.superlyricx.network.recognition.RecognitionEngineMode
import com.hchen.superlyricx.service.config.EngineStatusSnapshot
import com.hchen.superlyricx.service.config.OffsetCalibrationMethod
import com.hchen.superlyricx.service.config.OffsetCalibrationState
import com.hchen.superlyricx.ui.data.LocalGlassBackdrop
import com.hchen.superlyricx.ui.data.LocalPagerState
import com.hchen.superlyricx.ui.data.LocalViewModel
import com.hchen.superlyricx.ui.data.UIConstants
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

    val settings by viewModel.settings.collectAsState()
    val logLevel by viewModel.logLevel.collectAsState()
    val status by viewModel.engineStatus.collectAsState()

    val backdrop = rememberBlurBackdrop()
    val glassBackdrop = LocalGlassBackdrop.current ?: backdrop
    val blurActive = backdrop != null
    val scrollBehavior = MiuixScrollBehavior()
    val listState = rememberLazyListState()

    var launcherHidden by remember { mutableStateOf(LauncherIconController.isHidden(context)) }
    var showAuddKeyDialog by remember { mutableStateOf(false) }

    LaunchedEffect(pagerState.currentPage) {
        while (pagerState.currentPage == UIConstants.HOME_PAGE_INDEX) {
            viewModel.refreshStatus()
            delay(2_000L)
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
                isContentScrolled = listState.canScrollBackward,
                expandable = !isWideScreen,
                progressiveBlur = blurActive,
                backdrop = backdrop,
                scrollBehavior = scrollBehavior,
                defaultWindowInsetsPadding = false,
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
                contentPadding = PaddingValues(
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
                            backdrop = glassBackdrop,
                            onSelectedIndexChange = { index ->
                                viewModel.setLogLevel(index)
                            },
                        )
                        ArrowPreference(
                            title = stringResource(R.string.clear_cache),
                            summary = stringResource(R.string.clear_cache_summary),
                            onClick = {
                                viewModel.clearCaches { ok ->
                                    Toast.makeText(
                                        context,
                                        if (ok) R.string.cleared else R.string.clear_failed,
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            },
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
            StatusRow(
                label = stringResource(R.string.engine_active_package),
                value = status.activePackage.ifBlank { stringResource(R.string.engine_none_active) },
            )
            if (status.title.isNotBlank()) {
                StatusRow(
                    label = stringResource(R.string.engine_current_track),
                    value = if (status.artist.isNotBlank()) "${status.title} - ${status.artist}" else status.title,
                )
            }
            StatusRow(
                label = stringResource(R.string.engine_resolution_state),
                value = status.resolutionState.name,
                highlight = true,
            )
            StatusRow(
                label = stringResource(R.string.engine_pollution_status),
                value = stringResource(
                    if (status.pollutionDetected) R.string.engine_pollution_detected
                    else R.string.engine_pollution_clean
                ),
                warn = status.pollutionDetected,
            )
            StatusRow(
                label = stringResource(R.string.engine_lyric_source),
                value = if (status.pluginName.isNotBlank()) {
                    "${status.lyricSource.name} (${status.pluginName})"
                } else {
                    status.lyricSource.name
                },
            )
            StatusRow(
                label = stringResource(R.string.engine_offset_calibration),
                value = offsetCalibrationLabel(status),
                tone = offsetCalibrationTone(status.offsetCalibrationState),
            )
            val offsetPrefix = if (status.offsetMs > 0L) "+" else ""
            StatusRow(
                label = stringResource(R.string.engine_offset_ms),
                value = "${offsetPrefix}${status.offsetMs} ms",
            )
        }
    }
}

private enum class StatusBadgeTone {
    PLAIN,
    PRIMARY,
    SUCCESS,
    AMBER,
    WARN,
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

private fun offsetCalibrationTone(state: OffsetCalibrationState): StatusBadgeTone = when (state) {
    OffsetCalibrationState.IDLE,
    OffsetCalibrationState.DISABLED,
    OffsetCalibrationState.PAUSED -> StatusBadgeTone.PLAIN
    OffsetCalibrationState.WAITING_CHECKPOINT, OffsetCalibrationState.CALIBRATING -> StatusBadgeTone.PRIMARY
    OffsetCalibrationState.NEED_CONFIRMATION -> StatusBadgeTone.AMBER
    OffsetCalibrationState.LOCKED, OffsetCalibrationState.KEEP_ZERO -> StatusBadgeTone.SUCCESS
    OffsetCalibrationState.UNAVAILABLE -> StatusBadgeTone.WARN
}

@Composable
private fun StatusRow(
    label: String,
    value: String,
    highlight: Boolean = false,
    warn: Boolean = false,
    tone: StatusBadgeTone? = null,
) {
    val resolvedTone = tone ?: when {
        warn -> StatusBadgeTone.WARN
        highlight -> StatusBadgeTone.PRIMARY
        else -> StatusBadgeTone.PLAIN
    }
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
        val badgeBg = when (resolvedTone) {
            StatusBadgeTone.WARN -> colorScheme.errorContainer
            StatusBadgeTone.AMBER -> colorScheme.secondaryVariant
            StatusBadgeTone.SUCCESS -> colorScheme.primaryContainer
            StatusBadgeTone.PRIMARY -> colorScheme.tertiaryContainer
            StatusBadgeTone.PLAIN -> Color.Transparent
        }
        val textColor = when (resolvedTone) {
            StatusBadgeTone.WARN -> colorScheme.error
            StatusBadgeTone.AMBER -> colorScheme.onSecondaryVariant
            StatusBadgeTone.SUCCESS -> colorScheme.onPrimaryContainer
            StatusBadgeTone.PRIMARY -> colorScheme.onTertiaryContainer
            StatusBadgeTone.PLAIN -> colorScheme.onSurface
        }
        Box(
            modifier = Modifier
                .weight(1f, fill = false)
                .clip(RoundedCornerShape(6.dp))
                .background(badgeBg)
                .padding(horizontal = if (badgeBg != Color.Transparent) 7.dp else 0.dp, vertical = 2.dp)
        ) {
            Text(
                text = value,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = if (resolvedTone != StatusBadgeTone.PLAIN) FontWeight.SemiBold else FontWeight.Medium,
                color = textColor,
                textAlign = TextAlign.End,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun recognitionModeLabelRes(mode: RecognitionEngineMode): Int = when (mode) {
    RecognitionEngineMode.DUAL -> R.string.recognition_mode_dual
    RecognitionEngineMode.SHAZAM -> R.string.recognition_mode_shazam
    RecognitionEngineMode.NETEASE_AFP -> R.string.recognition_mode_afp
    RecognitionEngineMode.OFF -> R.string.recognition_mode_off
}
