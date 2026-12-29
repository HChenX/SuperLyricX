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

package com.hchen.superlyricx.plugin

import com.hchen.superlyricx.plugin.fault.PluginCircuitBreaker
import com.hchen.superlyricx.plugin.fault.PluginRuntimeStatus
import com.hchen.superlyricx.plugin.format.InstalledPluginRecord
import com.hchen.superlyricx.plugin.format.PluginKind
import com.hchen.superlyricx.plugin.format.PluginManifest
import com.hchen.superlyricx.plugin.format.ScopeConflictDetector
import com.hchen.superlyricx.plugin.format.SlxpArchiveValidator
import com.hchen.superlyricx.plugin.loader.HostApiFilteringClassLoader
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Path
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class CorePluginUnitTest {

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun validatorAcceptsValidSlxpWithSha256Sums() {
        val manifest = """
            {
              "schemaVersion": 1,
              "id": "com.example.slx.applemusic",
              "name": "Apple Music TTML",
              "version": "1.0.0",
              "versionCode": 100,
              "apiVersion": 1,
              "minHostVersionCode": 100,
              "author": "Tester",
              "kind": "APP_HOOK",
              "targetPackages": ["com.apple.android.music"],
              "entries": { "appHook": "com.example.slx.applemusic.Entry" },
              "permissions": ["HOOK_TARGET_APP", "SUBMIT_LYRIC", "DEXKIT"]
            }
        """.trimIndent().toByteArray(StandardCharsets.UTF_8)
        val fakeDex = byteArrayOf(0x64, 0x65, 0x78, 0x0a, 0x30, 0x33, 0x35, 0x00)
        val checksums = "${sha256(manifest)}  manifest.json\n${sha256(fakeDex)}  classes.dex\n"
            .toByteArray(StandardCharsets.UTF_8)

        val file = buildZip(
            "valid.slxp",
            mapOf(
                "manifest.json" to manifest,
                "classes.dex" to fakeDex,
                "META-INF/SHA256SUMS" to checksums,
            ),
        )
        val expectedSha = SlxpArchiveValidator.computeFileSha256(file)
        val res = SlxpArchiveValidator.validateFile(file, hostVersionCode = 100, expectedSha256 = expectedSha)
        assertTrue(res is SlxpArchiveValidator.ValidationResult.Valid)
        val valid = res as SlxpArchiveValidator.ValidationResult.Valid
        assertEquals("com.example.slx.applemusic", valid.archive.manifest.id)
        assertEquals(PluginKind.APP_HOOK, valid.archive.manifest.kind)
        assertEquals(1, valid.archive.dexEntryCount)
    }

    @Test
    fun validatorRejectsZipSlipMissingDexEmptyResolverScopeAndWildcardAppHook() {
        val goodManifest = """
            {
              "schemaVersion": 1,
              "id": "com.example.slx.bad",
              "name": "Bad",
              "version": "1.0.0",
              "versionCode": 1,
              "apiVersion": 1,
              "minHostVersionCode": 100,
              "kind": "RESOLVER",
              "targetPackages": ["*"],
              "entries": { "resolver": "com.example.slx.bad.Resolver" }
            }
        """.trimIndent().toByteArray(StandardCharsets.UTF_8)

        val slip = buildZip(
            "slip.slxp",
            mapOf(
                "manifest.json" to goodManifest,
                "classes.dex" to byteArrayOf(1, 2, 3),
                "../evil.txt" to byteArrayOf(4),
            ),
        )
        assertTrue(SlxpArchiveValidator.validateFile(slip, 100) is SlxpArchiveValidator.ValidationResult.Invalid)

        val noDex = buildZip("nodex.slxp", mapOf("manifest.json" to goodManifest))
        assertTrue(SlxpArchiveValidator.validateFile(noDex, 100) is SlxpArchiveValidator.ValidationResult.Invalid)

        val emptyScopeResolver = """
            {
              "schemaVersion": 1,
              "id": "com.example.slx.noscope",
              "name": "NoScope",
              "version": "1.0.0",
              "versionCode": 1,
              "apiVersion": 1,
              "minHostVersionCode": 100,
              "kind": "RESOLVER",
              "targetPackages": [],
              "entries": { "resolver": "com.example.slx.noscope.Resolver" }
            }
        """.trimIndent().toByteArray(StandardCharsets.UTF_8)
        val noScopeFile = buildZip(
            "noscope.slxp",
            mapOf("manifest.json" to emptyScopeResolver, "classes.dex" to byteArrayOf(1)),
        )
        assertTrue(SlxpArchiveValidator.validateFile(noScopeFile, 100) is SlxpArchiveValidator.ValidationResult.Invalid)

        val wildcardHookManifest = """
            {
              "schemaVersion": 1,
              "id": "com.example.slx.wild",
              "name": "Wild",
              "version": "1.0.0",
              "versionCode": 1,
              "apiVersion": 1,
              "minHostVersionCode": 100,
              "kind": "APP_HOOK",
              "targetPackages": ["*"],
              "entries": { "appHook": "com.example.slx.wild.Hook" }
            }
        """.trimIndent().toByteArray(StandardCharsets.UTF_8)
        val wildFile = buildZip(
            "wild.slxp",
            mapOf("manifest.json" to wildcardHookManifest, "classes.dex" to byteArrayOf(1)),
        )
        assertTrue(SlxpArchiveValidator.validateFile(wildFile, 100) is SlxpArchiveValidator.ValidationResult.Invalid)
    }

    @Test
    fun filteringClassLoaderBlocksSuperLyricApiAndPrefsWhileAllowingHookToolAndDexKit() {
        assertTrue(HostApiFilteringClassLoader.isExplicitlyBlocked("com.hchen.superlyricapi.SuperLyric"))
        assertTrue(HostApiFilteringClassLoader.isExplicitlyBlocked("com.hchen.superlyricapi.v4.ISuperLyricService"))
        assertTrue(HostApiFilteringClassLoader.isExplicitlyBlocked("com.hchen.superlyricx.service.core.LyricRuntime"))
        assertTrue(HostApiFilteringClassLoader.isExplicitlyBlocked("com.hchen.hooktool.util.prefs.PrefsTool"))
        assertTrue(HostApiFilteringClassLoader.isExplicitlyBlocked("com.hchen.hooktool.entry.ModuleEntrance"))

        assertFalse(HostApiFilteringClassLoader.isExplicitlyBlocked("com.hchen.superlyricx.plugin.api.PluginLyricDoc"))
        assertTrue(HostApiFilteringClassLoader.isAllowedHostContract("com.hchen.superlyricx.plugin.api.PluginLyricDoc"))
        assertTrue(HostApiFilteringClassLoader.isAllowedHostContract("org.luckypray.dexkit.DexKitBridge"))
        assertTrue(HostApiFilteringClassLoader.isAllowedHostContract("io.github.libxposed.api.XposedInterface"))
        assertTrue(HostApiFilteringClassLoader.isAllowedHostContract("com.hchen.hooktool.kt.HookKt"))
        assertTrue(HostApiFilteringClassLoader.isAllowedHostContract("com.hchen.hooktool.reflect.Reflect"))
        assertTrue(HostApiFilteringClassLoader.isAllowedHostContract("com.hchen.hooktool.hook.HookFactory"))
    }

    @Test
    fun scopeConflictDetectorAndRefCountedRemovalWorkAccurately() {
        val appleHook1 = InstalledPluginRecord(
            manifest = PluginManifest(
                id = "com.demo.apple1",
                name = "Apple 1",
                version = "1.0",
                versionCode = 1,
                kind = PluginKind.APP_HOOK,
                targetPackages = listOf("com.apple.android.music", "com.spotify.music"),
                appHookEntry = "com.demo.apple1.Hook",
            ),
            sha256 = "a",
            enabled = true,
            priority = 10,
            installedAtMs = 1L,
        )
        val appleHook2 = InstalledPluginRecord(
            manifest = PluginManifest(
                id = "com.demo.apple2",
                name = "Apple 2",
                version = "1.0",
                versionCode = 1,
                kind = PluginKind.APP_HOOK,
                targetPackages = listOf("com.apple.android.music"),
                appHookEntry = "com.demo.apple2.Hook",
            ),
            sha256 = "b",
            enabled = true,
            priority = 20,
            installedAtMs = 2L,
        )
        val universalResolver = InstalledPluginRecord(
            manifest = PluginManifest(
                id = "com.demo.resolver",
                name = "Universal",
                version = "1.0",
                versionCode = 1,
                kind = PluginKind.RESOLVER,
                targetPackages = listOf("*"),
                resolverEntry = "com.demo.resolver.Resolver",
            ),
            sha256 = "c",
            enabled = true,
            priority = 30,
            installedAtMs = 3L,
        )

        val conflicts = ScopeConflictDetector.detectConflicts(appleHook1.manifest, listOf(appleHook1, appleHook2, universalResolver))
        assertEquals(2, conflicts.size)
        assertEquals(listOf("com.apple.android.music"), conflicts[0].overlappingPackages)
        assertFalse(conflicts[0].isWildcardOverlap)
        assertTrue(conflicts[1].isWildcardOverlap)

        // Disabling/uninstalling appleHook1 while appleHook2 is still enabled removes Spotify, retains Apple Music
        val plan = ScopeConflictDetector.computeRemovableHookScopes(
            target = appleHook1,
            remainingRecords = listOf(appleHook2, universalResolver),
            currentLspScope = setOf("system", "com.apple.android.music", "com.spotify.music"),
        )
        assertEquals(listOf("com.spotify.music"), plan.toRemove)
        assertEquals(listOf("com.apple.android.music"), plan.retainedInUse)

        // Disabling/uninstalling universalResolver NEVER removes any LSPosed scope
        val resolverPlan = ScopeConflictDetector.computeRemovableHookScopes(
            target = universalResolver,
            remainingRecords = emptyList(),
            currentLspScope = setOf("system", "com.apple.android.music"),
        )
        assertTrue(resolverPlan.toRemove.isEmpty())
    }

    @Test
    fun circuitBreakerTripsOnThirdConsecutiveFailureAndResetsCleanly() {
        val cb = PluginCircuitBreaker(maxConsecutiveFailures = 3)
        cb.markLoaded("com.demo.p1")
        assertFalse(cb.isTripped("com.demo.p1"))

        cb.recordFailure("com.demo.p1", IllegalStateException("fail 1"))
        assertFalse(cb.isTripped("com.demo.p1"))
        cb.recordFailure("com.demo.p1", IllegalStateException("fail 2"))
        assertFalse(cb.isTripped("com.demo.p1"))
        val state = cb.recordFailure("com.demo.p1", IllegalStateException("fail 3"))
        assertEquals(PluginRuntimeStatus.FAULTED, state.status)
        assertTrue(cb.isTripped("com.demo.p1"))

        cb.reset("com.demo.p1")
        assertFalse(cb.isTripped("com.demo.p1"))
    }

    private fun buildZip(name: String, entries: Map<String, ByteArray>): File {
        val file = tempDir.resolve(name).toFile()
        ZipOutputStream(FileOutputStream(file)).use { zos ->
            for ((path, bytes) in entries) {
                zos.putNextEntry(ZipEntry(path))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return file
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
