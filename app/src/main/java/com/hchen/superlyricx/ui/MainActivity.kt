package com.hchen.superlyricx.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.hchen.superlyricapi.SuperLyric
import com.hchen.superlyricx.R
import com.hchen.superlyricx.ui.data.LocalHandlePagerChange
import com.hchen.superlyricx.ui.data.LocalPagerState
import com.hchen.superlyricx.ui.data.LocalViewModel
import com.hchen.superlyricx.ui.data.UIConstants
import com.hchen.superlyricx.ui.effect.rememberBlurBackdrop
import com.hchen.superlyricx.ui.screen.AboutLayout
import com.hchen.superlyricx.ui.screen.ApiLayout
import com.hchen.superlyricx.ui.screen.HomeLayout
import com.hchen.superlyricx.ui.viewmodel.MainViewModel
import com.hchen.superlyricx.ui.viewmodel.MainViewModelFactory
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.FloatingNavigationBar
import top.yukonga.miuix.kmp.basic.FloatingNavigationBarItem
import top.yukonga.miuix.kmp.basic.FloatingToolbarDefaults
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.basic.VerticalDivider
import top.yukonga.miuix.kmp.blur.BlendColorEntry
import top.yukonga.miuix.kmp.blur.BlurDefaults
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.textureBlur
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.HorizontalSplit
import top.yukonga.miuix.kmp.icon.symbol.Info
import top.yukonga.miuix.kmp.icon.symbol.Music1
import top.yukonga.miuix.kmp.material.EdgeStrokes
import top.yukonga.miuix.kmp.material.edgeStroke
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels {
        MainViewModelFactory(Application.getAppContext())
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

        var showUnavailable by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            if (!SuperLyric.isAvailable()) showUnavailable = true
        }

        CompositionLocalProvider(
            LocalViewModel provides viewModel,
            LocalPagerState provides pagerState,
            LocalHandlePagerChange provides handlePagerChange,
        ) {
            MiuixTheme(controller = themeController) {
                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val isWideScreen = UIConstants.isWideScreen(maxWidth.value, maxHeight.value)
                    if (isWideScreen) {
                        WideScreenLayout(
                            showUnavailable = showUnavailable,
                            onDismissUnavailable = { showUnavailable = false },
                        )
                    } else {
                        CompactScreenLayout(
                            showUnavailable = showUnavailable,
                            onDismissUnavailable = { showUnavailable = false },
                        )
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
        val backdrop = rememberBlurBackdrop()
        val blurActive = backdrop != null
        val isDark = isSystemInDarkTheme()
        val floatingBarShape = RoundedCornerShape(FloatingToolbarDefaults.CornerRadius)
        val floatingBarColor = if (blurActive) Color.Transparent else colorScheme.surfaceContainer
        val floatingStroke = remember(isDark) {
            if (isDark) EdgeStrokes.MiddleDark else EdgeStrokes.MiddleLight
        }

        Scaffold(
            modifier = modifier.fillMaxSize(),
            bottomBar = {
                FloatingNavigationBar(
                    modifier = if (blurActive) {
                        Modifier
                            .textureBlur(
                                backdrop = backdrop,
                                shape = floatingBarShape,
                                blurRadius = 25f,
                                colors = BlurDefaults.blurColors(
                                    blendColors = listOf(
                                        BlendColorEntry(color = colorScheme.surfaceContainer.copy(alpha = 0.6f)),
                                    ),
                                ),
                            )
                            .edgeStroke(
                                shape = floatingBarShape,
                                stroke = floatingStroke,
                            )
                    } else {
                        Modifier
                    },
                    color = floatingBarColor,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    navigationItems.forEach { item ->
                        FloatingNavigationBarItem(
                            label = stringResource(item.labelRes),
                            icon = item.icon,
                            selected = pagerState.currentPage == item.index,
                            onClick = { handlePagerChange(false, item.index) },
                        )
                    }
                }
            },
        ) { paddingValues ->
            Box(modifier = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier) {
                UiContent(
                    paddingValues = PaddingValues(
                        top = paddingValues.calculateTopPadding(),
                        bottom = paddingValues.calculateBottomPadding(),
                    ),
                    isWideScreen = false,
                )
            }
            ServiceUnavailableDialog(
                show = showUnavailable,
                onDismiss = onDismissUnavailable,
            )
        }
    }

    @Composable
    private fun WideScreenLayout(
        showUnavailable: Boolean,
        onDismissUnavailable: () -> Unit,
        modifier: Modifier = Modifier,
    ) {
        val windowWidth = LocalWindowInfo.current.containerSize.width
        var weight by remember(windowWidth) { mutableFloatStateOf(0.25f) }
        val dragState = rememberDraggableState { delta ->
            if (windowWidth > 0) {
                weight = (weight + delta / windowWidth).coerceIn(0.25f, 0.3f)
            }
        }
        val scrollBehavior = MiuixScrollBehavior()
        val pagerState = LocalPagerState.current
        val handlePagerChange = LocalHandlePagerChange.current

        Scaffold(modifier = modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .background(colorScheme.surface)
            ) {
                Box(modifier = Modifier.weight(weight = weight)) {
                    Scaffold(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(start = 18.dp, end = 12.dp),
                        topBar = {
                            TopAppBar(
                                title = stringResource(R.string.app_name),
                                scrollBehavior = scrollBehavior,
                            )
                        },
                        popupHost = {},
                    ) { paddingValues ->
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(paddingValues)
                                .overScrollVertical()
                                .scrollEndHaptic()
                                .nestedScroll(scrollBehavior.nestedScrollConnection)
                        ) {
                            item {
                                Card(modifier = Modifier.padding(top = 12.dp)) {
                                    navigationItems.forEach { item ->
                                        BasicComponent(
                                            title = stringResource(item.labelRes),
                                            onClick = { handlePagerChange(true, item.index) },
                                            holdDownState = pagerState.currentPage == item.index,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                VerticalDivider(
                    modifier = Modifier.draggable(
                        state = dragState,
                        orientation = Orientation.Horizontal,
                    )
                )
                Box(modifier = Modifier.weight(weight = 1f - weight)) {
                    Scaffold(modifier = Modifier.fillMaxSize(), popupHost = {}) { paddingValues ->
                        UiContent(
                            paddingValues = PaddingValues(
                                top = paddingValues.calculateTopPadding(),
                                bottom = paddingValues.calculateBottomPadding(),
                            ),
                            isWideScreen = true,
                        )
                    }
                }
            }
            ServiceUnavailableDialog(
                show = showUnavailable,
                onDismiss = onDismissUnavailable,
            )
        }
    }

    @Composable
    private fun ServiceUnavailableDialog(
        show: Boolean,
        onDismiss: () -> Unit,
    ) {
        val haptic = LocalHapticFeedback.current
        OverlayDialog(
            show = show,
            title = stringResource(R.string.warn),
            summary = stringResource(R.string.service_unavailable),
            onDismissRequest = onDismiss,
        ) {
            Row(horizontalArrangement = Arrangement.Absolute.SpaceBetween) {
                TextButton(
                    text = stringResource(android.R.string.ok),
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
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
        HorizontalPager(
            modifier = modifier.fillMaxSize(),
            state = pagerState,
            beyondViewportPageCount = 1,
            userScrollEnabled = false,
            verticalAlignment = Alignment.Top,
            overscrollEffect = null,
        ) { page ->
            when (page) {
                UIConstants.HOME_PAGE_INDEX -> HomeLayout(paddingValues, isWideScreen = isWideScreen)
                UIConstants.API_PAGE_INDEX -> ApiLayout(paddingValues)
                UIConstants.ABOUT_PAGE_INDEX -> AboutLayout(paddingValues)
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
            NavigationItemData(UIConstants.HOME_PAGE_INDEX, R.string.home, MiuixIcons.Symbol.HorizontalSplit.toImageVector()),
            NavigationItemData(UIConstants.API_PAGE_INDEX, R.string.api, MiuixIcons.Symbol.Music1.toImageVector()),
            NavigationItemData(UIConstants.ABOUT_PAGE_INDEX, R.string.about, MiuixIcons.Symbol.Info.toImageVector()),
        )
    }
}
