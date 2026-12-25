package com.hchen.superlyricx.plugin

import com.hchen.superlyricx.plugin.fault.PluginCircuitBreaker
import com.hchen.superlyricx.plugin.fault.PluginRuntimeStatus
import com.hchen.superlyricx.plugin.format.PluginKind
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
    fun validatorRejectsZipSlipMissingDexAndWildcardAppHook() {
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
    fun filteringClassLoaderBlocksSuperLyricApiAndInternalsWhileAllowingApiAndDexKit() {
        assertTrue(HostApiFilteringClassLoader.isExplicitlyBlocked("com.hchen.superlyricapi.SuperLyric"))
        assertTrue(HostApiFilteringClassLoader.isExplicitlyBlocked("com.hchen.superlyricapi.v4.ISuperLyricService"))
        assertTrue(HostApiFilteringClassLoader.isExplicitlyBlocked("com.hchen.superlyricx.service.core.LyricRuntime"))

        assertFalse(HostApiFilteringClassLoader.isExplicitlyBlocked("com.hchen.superlyricx.plugin.api.PluginLyricDoc"))
        assertTrue(HostApiFilteringClassLoader.isAllowedHostContract("com.hchen.superlyricx.plugin.api.PluginLyricDoc"))
        assertTrue(HostApiFilteringClassLoader.isAllowedHostContract("org.luckypray.dexkit.DexKitBridge"))
        assertTrue(HostApiFilteringClassLoader.isAllowedHostContract("io.github.libxposed.api.XposedInterface"))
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
