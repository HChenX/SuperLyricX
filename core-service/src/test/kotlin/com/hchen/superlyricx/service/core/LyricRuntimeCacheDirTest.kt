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
