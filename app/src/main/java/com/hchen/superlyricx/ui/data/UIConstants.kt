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

package com.hchen.superlyricx.ui.data

import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.unit.Dp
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

@Stable
data class WideScreenChrome(
    val contentStartPadding: () -> Dp = { 0.dp },
    val contentEndPadding: () -> Dp = { 0.dp },
    val searchTopPadding: () -> Dp = { 0.dp },
    val titleAlpha: () -> Float = { 1f },
    val centerObstructionStart: () -> Dp = { Dp.Unspecified },
)

val LocalViewModel = compositionLocalOf<MainViewModel> { error("MainViewModel not provided") }
val LocalPluginViewModel = compositionLocalOf<PluginViewModel> { error("PluginViewModel not provided") }
val LocalPagerState = compositionLocalOf<PagerState> { error("PagerState not provided") }
val LocalHandlePagerChange = compositionLocalOf<(Boolean, Int) -> Unit> { error("PagerChange handler not provided") }
val LocalGlassBackdrop = compositionLocalOf<Backdrop?> { null }
val LocalWideScreenChrome = compositionLocalOf { WideScreenChrome() }
