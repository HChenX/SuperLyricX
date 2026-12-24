package com.hchen.superlyricx.ui.screen

import android.annotation.SuppressLint
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hchen.superlyricx.R
import com.hchen.superlyricx.network.recognition.RecognitionEngineMode
import com.hchen.superlyricx.service.config.EngineStatusSnapshot
import com.hchen.superlyricx.ui.data.LocalPagerState
import com.hchen.superlyricx.ui.data.LocalViewModel
import com.hchen.superlyricx.ui.data.UIConstants
import com.hchen.superlyricx.ui.effect.BlurredBar
import com.hchen.superlyricx.ui.effect.rememberBlurBackdrop
import com.hchen.superlyricx.utils.LauncherIconController
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Settings
import top.yukonga.miuix.kmp.menu.OverlayIconCascadingDropdownMenu
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import top.yukonga.miuix.kmp.window.WindowDialog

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

    val settings by viewModel.settings.collectAsState()
    val logLevel by viewModel.logLevel.collectAsState()
    val status by viewModel.engineStatus.collectAsState()

    val backdrop = rememberBlurBackdrop()
    val blurActive = backdrop != null
    val scrollBehavior = MiuixScrollBehavior()

    var launcherHidden by remember { mutableStateOf(LauncherIconController.isHidden(context)) }
    var showModeDialog by remember { mutableStateOf(false) }
    var showAuddKeyDialog by remember { mutableStateOf(false) }
    var auddKeyDraft by remember(settings.auddApiKey) { mutableStateOf(settings.auddApiKey) }

    // Poll live system_server engine status while Home is visible
    LaunchedEffect(pagerState.currentPage) {
        while (pagerState.currentPage == UIConstants.HOME_PAGE_INDEX) {
            viewModel.refreshStatus()
            delay(2_000L)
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

    val settingsEntries = remember(logLevel, launcherHidden) {
        listOf(
            DropdownEntry(
                items = listOf(
                    DropdownItem(
                        text = context.getString(R.string.clear_cache),
                        selected = false,
                        onClick = {
                            viewModel.clearCaches { ok ->
                                Toast.makeText(
                                    context,
                                    if (ok) R.string.cleared else R.string.clear_failed,
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        },
                    ),
                    DropdownItem(
                        text = context.getString(if (launcherHidden) R.string.show_icon else R.string.hide_icon),
                        selected = false,
                        onClick = {
                            val next = !launcherHidden
                            if (LauncherIconController.setHidden(context, next)) {
                                launcherHidden = next
                            } else {
                                Toast.makeText(context, R.string.icon_toggle_failed, Toast.LENGTH_SHORT).show()
                            }
                        },
                    ),
                    DropdownItem(
                        text = context.getString(R.string.log_level),
                        children = logLevels.mapIndexed { index, text ->
                            DropdownItem(
                                text = text,
                                selected = logLevel == index,
                                onClick = { viewModel.setLogLevel(index) },
                            )
                        },
                    ),
                )
            )
        )
    }

    val actions: @Composable RowScope.() -> Unit = {
        OverlayIconCascadingDropdownMenu(
            entries = settingsEntries,
            collapseOnSelection = true,
        ) {
            Icon(
                imageVector = MiuixIcons.Settings,
                contentDescription = stringResource(R.string.settings_general_section),
            )
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            BlurredBar(backdrop = backdrop, blurEnabled = blurActive) {
                if (isWideScreen) {
                    SmallTopAppBar(
                        title = stringResource(R.string.app_name),
                        scrollBehavior = scrollBehavior,
                        defaultWindowInsetsPadding = false,
                        color = if (blurActive) Color.Transparent else colorScheme.surface,
                        actions = actions,
                    )
                } else {
                    TopAppBar(
                        title = stringResource(R.string.app_name),
                        scrollBehavior = scrollBehavior,
                        defaultWindowInsetsPadding = false,
                        color = if (blurActive) Color.Transparent else colorScheme.surface,
                        actions = actions,
                    )
                }
            }
        },
    ) { pv ->
        Box(modifier = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .scrollEndHaptic()
                    .overScrollVertical()
                    .nestedScroll(scrollBehavior.nestedScrollConnection),
                contentPadding = PaddingValues(
                    top = pv.calculateTopPadding(),
                    bottom = paddingValues.calculateBottomPadding() + 16.dp,
                ),
                overscrollEffect = null,
            ) {
                item(key = "status_title") {
                    SmallTitle(text = stringResource(R.string.engine_status_section))
                }
                item(key = "status_card") {
                    EngineStatusCard(
                        status = status,
                        onRefresh = { viewModel.refreshStatus() },
                    )
                }

                item(key = "capture_title") {
                    SmallTitle(text = stringResource(R.string.settings_capture_section))
                }
                item(key = "capture_card") {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 4.dp)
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
                        ArrowPreference(
                            title = stringResource(R.string.setting_recognition_engine),
                            summary = recognitionModeLabel(settings.recognitionMode),
                            onClick = { showModeDialog = true },
                        )
                        ArrowPreference(
                            title = stringResource(R.string.setting_audd_key),
                            summary = if (settings.auddApiKey.isNotBlank()) {
                                stringResource(R.string.setting_audd_key_set)
                            } else {
                                stringResource(R.string.setting_audd_key_unset)
                            },
                            onClick = {
                                auddKeyDraft = settings.auddApiKey
                                showAuddKeyDialog = true
                            },
                        )
                        SwitchPreference(
                            checked = settings.offsetCalibrationEnabled,
                            onCheckedChange = { viewModel.setOffsetCalibration(it) },
                            title = stringResource(R.string.setting_offset_calibration),
                            summary = stringResource(R.string.setting_offset_calibration_summary),
                        )
                    }
                }

                item(key = "maintenance_title") {
                    SmallTitle(text = stringResource(R.string.settings_general_section))
                }
                item(key = "maintenance_card") {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                    ) {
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
                        )
                    }
                }
            }
        }

        WindowDialog(
            show = showModeDialog,
            title = stringResource(R.string.setting_recognition_engine),
            onDismissRequest = { showModeDialog = false },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                RecognitionEngineMode.entries.forEach { mode ->
                    val selected = settings.recognitionMode == mode
                    TextButton(
                        text = recognitionModeLabel(mode),
                        onClick = {
                            viewModel.setRecognitionMode(mode)
                            showModeDialog = false
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = if (selected) {
                            ButtonDefaults.textButtonColorsPrimary()
                        } else {
                            ButtonDefaults.textButtonColors()
                        },
                    )
                }
            }
        }

        WindowDialog(
            show = showAuddKeyDialog,
            title = stringResource(R.string.setting_audd_key),
            summary = stringResource(R.string.setting_audd_key_hint),
            onDismissRequest = { showAuddKeyDialog = false },
        ) {
            TextField(
                value = auddKeyDraft,
                onValueChange = { auddKeyDraft = it },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.Absolute.SpaceBetween) {
                TextButton(
                    text = stringResource(android.R.string.cancel),
                    onClick = { showAuddKeyDialog = false },
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(16.dp))
                TextButton(
                    text = stringResource(android.R.string.ok),
                    onClick = {
                        viewModel.setAuddApiKey(auddKeyDraft)
                        showAuddKeyDialog = false
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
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
            .padding(horizontal = 12.dp, vertical = 4.dp),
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
                value = status.lyricSource.name,
            )
            val offsetPrefix = if (status.offsetMs > 0L) "+" else ""
            StatusRow(
                label = stringResource(R.string.engine_offset_ms),
                value = "${offsetPrefix}${status.offsetMs} ms",
            )
        }
    }
}

@Composable
private fun StatusRow(
    label: String,
    value: String,
    highlight: Boolean = false,
    warn: Boolean = false,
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
        val badgeBg = when {
            warn -> Color(0xFFE53935).copy(alpha = 0.16f)
            highlight -> colorScheme.primaryContainer.copy(alpha = 0.7f)
            else -> Color.Transparent
        }
        val textColor = when {
            warn -> Color(0xFFD32F2F)
            highlight -> colorScheme.onPrimaryContainer
            else -> colorScheme.onSurface
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(badgeBg)
                .padding(horizontal = if (badgeBg != Color.Transparent) 7.dp else 0.dp, vertical = 2.dp)
        ) {
            Text(
                text = value,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = if (highlight || warn) FontWeight.SemiBold else FontWeight.Medium,
                color = textColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun recognitionModeLabel(mode: RecognitionEngineMode): String = when (mode) {
    RecognitionEngineMode.DUAL -> stringResource(R.string.recognition_mode_dual)
    RecognitionEngineMode.SHAZAM -> stringResource(R.string.recognition_mode_shazam)
    RecognitionEngineMode.NETEASE_AFP -> stringResource(R.string.recognition_mode_afp)
    RecognitionEngineMode.OFF -> stringResource(R.string.recognition_mode_off)
}
