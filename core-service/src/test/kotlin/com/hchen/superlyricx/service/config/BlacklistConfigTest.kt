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

package com.hchen.superlyricx.service.config

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BlacklistConfigTest {

    @Test
    fun `encode and decode package set round-trips and excludes protected core packages`() {
        val raw = setOf(
            "tv.danmaku.bili",
            "com.ss.android.ugc.aweme",
            "  tv.danmaku.bili  ",
            "",
            "android",
            "com.android.systemui",
            "com.hchen.superlyricx",
        )
        val encoded = SlxPrefs.encodePackageSet(raw)
        assertEquals("com.ss.android.ugc.aweme\ntv.danmaku.bili", encoded)

        val decoded = SlxPrefs.decodePackageSet(encoded)
        assertEquals(setOf("com.ss.android.ugc.aweme", "tv.danmaku.bili"), decoded)
        assertFalse("android" in decoded)
        assertFalse("com.android.systemui" in decoded)
        assertFalse("com.hchen.superlyricx" in decoded)
    }

    @Test
    fun `decode blank or null string returns empty set`() {
        assertTrue(SlxPrefs.decodePackageSet(null).isEmpty())
        assertTrue(SlxPrefs.decodePackageSet("   \n  ").isEmpty())
    }

    @Test
    fun `EngineStatusSnapshot preserves offset calibration state and defaults`() {
        val defaultSnap = EngineStatusSnapshot()
        assertEquals(OffsetCalibrationState.IDLE, defaultSnap.offsetCalibrationState)
        assertEquals(OffsetCalibrationMethod.NONE, defaultSnap.offsetCalibrationMethod)
        assertEquals(0, defaultSnap.offsetCheckpointIndex)
        assertEquals(null, defaultSnap.offsetProvisionalMs)

        val snapshot = EngineStatusSnapshot(
            activePackage = "cn.wenyu.bodian",
            resolutionState = EngineResolutionState.MATCHED,
            lyricSource = EngineLyricSource.METADATA_ONLINE,
            offsetMs = 0L,
            offsetCalibrationState = OffsetCalibrationState.NEED_CONFIRMATION,
            offsetCalibrationMethod = OffsetCalibrationMethod.FINGERPRINT,
            offsetCheckpointIndex = 1,
            offsetCheckpointTotal = 3,
            offsetProvisionalMs = 1200L,
            title = "Test",
            artist = "Artist",
            updatedAtMs = 123456L,
        )
        assertEquals(OffsetCalibrationState.NEED_CONFIRMATION, snapshot.offsetCalibrationState)
        assertEquals(OffsetCalibrationMethod.FINGERPRINT, snapshot.offsetCalibrationMethod)
        assertEquals(1200L, snapshot.offsetProvisionalMs)
    }

    @Test
    fun `EngineSettings JSON round-trip preserves blacklist and log level`() {
        val original = EngineSettings(
            privilegedCaptureEnabled = false,
            hookCaptureBypassEnabled = true,
            auddApiKey = "secret-key",
            offsetCalibrationEnabled = false,
            blacklistedPackages = setOf("tv.danmaku.bili", "com.ss.android.ugc.aweme", "android"),
        )
        val json = original.toJson(logLevelIndex = 3)
        val parsed = EngineSettings.fromJson(json)
        assertTrue(parsed != null)
        val (restored, logLevel) = parsed!!
        assertEquals(false, restored.privilegedCaptureEnabled)
        assertEquals(true, restored.hookCaptureBypassEnabled)
        assertEquals("secret-key", restored.auddApiKey)
        assertEquals(false, restored.offsetCalibrationEnabled)
        assertEquals(setOf("com.ss.android.ugc.aweme", "tv.danmaku.bili"), restored.blacklistedPackages)
        assertEquals(3, logLevel)
    }
}
