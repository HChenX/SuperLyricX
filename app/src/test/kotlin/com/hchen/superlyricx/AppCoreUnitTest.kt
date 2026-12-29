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

package com.hchen.superlyricx

import com.hchen.hooktool.config.HookConfig
import com.hchen.superlyricx.ui.data.UIConstants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AppCoreUnitTest {

    @Test
    fun `maps log level indices consistently`() {
        assertEquals(HookConfig.LOG_I, HookEntrance.mapLogLevel(0))
        assertEquals(HookConfig.LOG_W, HookEntrance.mapLogLevel(1))
        assertEquals(HookConfig.LOG_E, HookEntrance.mapLogLevel(2))
        assertEquals(HookConfig.LOG_D, HookEntrance.mapLogLevel(3))
        assertEquals(HookConfig.LOG_I, HookEntrance.mapLogLevel(99))
    }

    @Test
    fun `adaptive wide screen predicate matches phone vs tablet thresholds`() {
        assertFalse(UIConstants.isWideScreen(412f, 915f))
        assertTrue(UIConstants.isWideScreen(840f, 900f))
        assertTrue(UIConstants.isWideScreen(700f, 600f))
        assertFalse(UIConstants.isWideScreen(650f, 900f))
    }
}
