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

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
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
    val isRailAnimating: () -> Boolean = { false },
) {
    /** Keeps the last in-view clearance while [hidden], avoiding off-screen relayout during rail morphs. */
    fun whenHidden(hidden: () -> Boolean): WideScreenChrome = copy(
        contentStartPadding = contentStartPadding.frozenWhile(hidden),
        searchTopPadding = searchTopPadding.frozenWhile(hidden),
    )
}

private fun (() -> Dp).frozenWhile(frozen: () -> Boolean): () -> Dp {
    val live = this
    var last = Dp.Unspecified
    return {
        val held = last
        if (frozen() && held != Dp.Unspecified) held else live().also { last = it }
    }
}

/** Applies horizontal wide-screen rail clearance strictly in the layout phase (zero recomposition). */
fun Modifier.wideScreenHorizontalPadding(chrome: WideScreenChrome): Modifier = layout { measurable, constraints ->
    val startPx = chrome.contentStartPadding().roundToPx().coerceAtLeast(0)
    val endPx = chrome.contentEndPadding().roundToPx().coerceAtLeast(0)
    val horizontal = startPx + endPx
    val placeable = measurable.measure(constraints.offset(horizontal = -horizontal))
    val width = constraints.constrainWidth(placeable.width + horizontal)
    val height = constraints.constrainHeight(placeable.height)
    layout(width, height) {
        placeable.placeRelative(startPx, 0)
    }
}

/** Applies search overlay clearance below the collapsed rail capsule strictly in the layout phase. */
fun Modifier.wideScreenSearchPadding(chrome: WideScreenChrome): Modifier = layout { measurable, constraints ->
    val startPx = chrome.contentStartPadding().roundToPx().coerceAtLeast(0)
    val endPx = chrome.contentEndPadding().roundToPx().coerceAtLeast(0)
    val topPx = chrome.searchTopPadding().roundToPx().coerceAtLeast(0)
    val horizontal = startPx + endPx
    val placeable = measurable.measure(constraints.offset(horizontal = -horizontal, vertical = -topPx))
    val width = constraints.constrainWidth(placeable.width + horizontal)
    val height = constraints.constrainHeight(placeable.height + topPx)
    layout(width, height) {
        placeable.placeRelative(startPx, topPx)
    }
}

/** Returns a stable [PaddingValues] whose horizontal insets are read lazily during LazyColumn layout. */
@Composable
fun WideScreenChrome.contentPaddingValues(
    top: Dp = 0.dp,
    bottom: Dp = 0.dp,
): PaddingValues = remember(this, top, bottom) {
    object : PaddingValues {
        override fun calculateLeftPadding(layoutDirection: LayoutDirection): Dp =
            if (layoutDirection == LayoutDirection.Ltr) contentStartPadding() else contentEndPadding()

        override fun calculateRightPadding(layoutDirection: LayoutDirection): Dp =
            if (layoutDirection == LayoutDirection.Ltr) contentEndPadding() else contentStartPadding()

        override fun calculateTopPadding(): Dp = top

        override fun calculateBottomPadding(): Dp = bottom
    }
}

val LocalViewModel = compositionLocalOf<MainViewModel> { error("MainViewModel not provided") }
val LocalPluginViewModel = compositionLocalOf<PluginViewModel> { error("PluginViewModel not provided") }
val LocalPagerState = compositionLocalOf<PagerState> { error("PagerState not provided") }
val LocalHandlePagerChange = compositionLocalOf<(Boolean, Int) -> Unit> { error("PagerChange handler not provided") }
val LocalGlassBackdrop = compositionLocalOf<Backdrop?> { null }
val LocalWideScreenChrome = staticCompositionLocalOf { WideScreenChrome() }
