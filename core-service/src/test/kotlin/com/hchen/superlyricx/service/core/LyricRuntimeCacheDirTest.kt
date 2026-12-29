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

package com.hchen.superlyricx.service.core

import android.content.ContextWrapper
import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class LyricRuntimeCacheDirTest {

    @Test
    fun systemServerAndroidContextNeverCallsGetCacheDirAndNeverThrows() {
        var cacheDirCalled = false
        val systemContext = object : ContextWrapper(null) {
            override fun getPackageName(): String = "android"
            override fun getCacheDir(): File {
                cacheDirCalled = true
                throw RuntimeException("No data directory found for package android")
            }
        }

        assertDoesNotThrow {
            LyricRuntime.resolveSystemCacheDir(systemContext)
        }
        assertFalse(cacheDirCalled, "resolveSystemCacheDir must skip Context#getCacheDir() for package 'android'")
    }

    @Test
    fun appContextUsesWritableCacheDir(@TempDir tempDir: File) {
        val appContext = object : ContextWrapper(null) {
            override fun getPackageName(): String = "com.hchen.superlyricx"
            override fun getCacheDir(): File = tempDir
        }

        assertEquals(tempDir, LyricRuntime.resolveSystemCacheDir(appContext))
    }

    @Test
    fun throwingAppContextFallsBackWithoutCrashing() {
        val brokenContext = object : ContextWrapper(null) {
            override fun getPackageName(): String = "com.example.broken"
            override fun getCacheDir(): File {
                throw SecurityException("denied")
            }
        }

        assertDoesNotThrow {
            LyricRuntime.resolveSystemCacheDir(brokenContext)
        }
    }

    @Test
    fun systemUidReceivesBothServicesEvenBeforeAccessPolicyContextInitializes() {
        assertEquals(AccessPolicy.Level.BOTH, AccessPolicy.levelForUid(1000))
    }
}
