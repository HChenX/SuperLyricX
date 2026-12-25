package com.hchen.superlyricx.ui.data

import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.unit.dp
import com.hchen.superlyricx.ui.viewmodel.MainViewModel
import com.hchen.superlyricx.ui.viewmodel.PluginViewModel
import top.yukonga.miuix.kmp.blur.Backdrop

object UIConstants {
    const val HOME_PAGE_INDEX = 0
    const val PLUGINS_PAGE_INDEX = 1
    const val API_PAGE_INDEX = 2
    const val ABOUT_PAGE_INDEX = 3
    const val PAGE_COUNT = 4

    val WIDE_SCREEN_THRESHOLD = 840.dp
    val MEDIUM_WIDTH_THRESHOLD = 600.dp
    const val PORTRAIT_ASPECT_RATIO_THRESHOLD = 1.2f

    fun isWideScreen(widthDp: Float, heightDp: Float): Boolean {
        if (widthDp >= WIDE_SCREEN_THRESHOLD.value) return true
        return widthDp >= MEDIUM_WIDTH_THRESHOLD.value &&
            (heightDp / widthDp) < PORTRAIT_ASPECT_RATIO_THRESHOLD
    }
}

val LocalViewModel = compositionLocalOf<MainViewModel> { error("MainViewModel not provided") }
val LocalPluginViewModel = compositionLocalOf<PluginViewModel> { error("PluginViewModel not provided") }
val LocalPagerState = compositionLocalOf<PagerState> { error("PagerState not provided") }
val LocalHandlePagerChange = compositionLocalOf<(Boolean, Int) -> Unit> { error("PagerChange handler not provided") }
val LocalGlassBackdrop = compositionLocalOf<Backdrop?> { null }
