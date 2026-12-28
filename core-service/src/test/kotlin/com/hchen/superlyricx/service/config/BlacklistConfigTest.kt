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
}
