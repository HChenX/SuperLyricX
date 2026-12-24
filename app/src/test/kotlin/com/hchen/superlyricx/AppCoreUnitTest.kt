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
