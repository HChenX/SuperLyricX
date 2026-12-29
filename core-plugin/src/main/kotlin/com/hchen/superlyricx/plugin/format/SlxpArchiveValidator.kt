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

package com.hchen.superlyricx.plugin.format

import com.hchen.superlyricx.plugin.api.PluginApiConstants
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream

/**
 * Validates `.slxp` archives before installation or execution.
 *
 * Enforces:
 * - Archive & decompressed size bounds (DoS / zip-bomb guard)
 * - Entry path traversal rejection (Zip-Slip guard)
 * - Strict `manifest.json` schema, plugin ID regex, API version, host min version, entry rules
 * - Required `classes.dex` presence
 * - Optional `META-INF/SHA256SUMS` per-entry integrity & archive SHA-256 verification
 */
object SlxpArchiveValidator {
    const val MAX_ARCHIVE_BYTES = 20L * 1024L * 1024L
    const val MAX_UNCOMPRESSED_BYTES = 48L * 1024L * 1024L
    const val MAX_ENTRIES = 512
    const val MAX_ICON_BYTES = 256 * 1024

    private val PLUGIN_ID_REGEX = Regex("^[a-z][a-z0-9_]*(\\.[a-z0-9_]+)+$")
    private val PACKAGE_NAME_REGEX = Regex("^(\\*|[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+)$")
    private val CLASS_NAME_REGEX = Regex("^[a-zA-Z_][a-zA-Z0-9_]*(\\.[a-zA-Z_$][a-zA-Z0-9_$]*)+$")
    private val HOOK_ONLY_PERMISSIONS = setOf("HOOK_TARGET_APP", "DEXKIT")

    data class ValidatedArchive(
        val manifest: PluginManifest,
        val sha256: String,
        val sizeBytes: Long,
        val dexEntryCount: Int,
        val iconBytes: ByteArray?,
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is ValidatedArchive) return false
            return manifest == other.manifest &&
                sha256 == other.sha256 &&
                sizeBytes == other.sizeBytes &&
                dexEntryCount == other.dexEntryCount &&
                iconBytes.contentEquals(other.iconBytes)
        }

        override fun hashCode(): Int {
            var result = manifest.hashCode()
            result = 31 * result + sha256.hashCode()
            result = 31 * result + sizeBytes.hashCode()
            result = 31 * result + dexEntryCount
            result = 31 * result + (iconBytes?.contentHashCode() ?: 0)
            return result
        }
    }

    sealed class ValidationResult {
        data class Valid(val archive: ValidatedArchive) : ValidationResult()
        data class Invalid(val reason: String) : ValidationResult()
    }

    fun validateFile(
        file: File,
        hostVersionCode: Int,
        expectedSha256: String? = null,
    ): ValidationResult {
        if (!file.isFile || !file.canRead()) {
            return ValidationResult.Invalid("Plugin file is missing or unreadable")
        }
        val size = file.length()
        if (size <= 0L || size > MAX_ARCHIVE_BYTES) {
            return ValidationResult.Invalid("Plugin archive size out of bounds: $size bytes")
        }
        val actualSha = computeFileSha256(file)
        if (!expectedSha256.isNullOrBlank() && !actualSha.equals(expectedSha256.trim(), ignoreCase = true)) {
            return ValidationResult.Invalid("SHA-256 mismatch (expected ${expectedSha256.take(12)}..., got ${actualSha.take(12)}...)")
        }
        return FileInputStream(file).use { input ->
            validateStream(input, size, actualSha, hostVersionCode)
        }
    }

    fun validateStream(
        input: InputStream,
        archiveSizeBytes: Long,
        archiveSha256: String,
        hostVersionCode: Int,
    ): ValidationResult {
        var entryCount = 0
        var totalUncompressed = 0L
        var manifestText: String? = null
        var checksumsText: String? = null
        var dexCount = 0
        var hasPrimaryDex = false
        var iconBytes: ByteArray? = null
        val entryDigests = LinkedHashMap<String, String>()

        try {
            ZipInputStream(input).use { zis ->
                while (true) {
                    val entry: ZipEntry = zis.nextEntry ?: break
                    entryCount++
                    if (entryCount > MAX_ENTRIES) {
                        return ValidationResult.Invalid("Too many entries in archive (>$MAX_ENTRIES)")
                    }
                    val name = entry.name
                    if (!isSafeEntryName(name)) {
                        return ValidationResult.Invalid("Unsafe zip entry path: $name")
                    }
                    if (entry.isDirectory) {
                        zis.closeEntry()
                        continue
                    }

                    val md = MessageDigest.getInstance("SHA-256")
                    val shouldCapture = name == PluginApiConstants.MANIFEST_ENTRY ||
                        name == PluginApiConstants.CHECKSUMS_ENTRY ||
                        name == "icon.webp" || name == "icon.png"
                    val capture = if (shouldCapture) ByteArrayOutputStream() else null
                    val buf = ByteArray(8192)
                    var entryBytes = 0L

                    while (true) {
                        val read = zis.read(buf)
                        if (read <= 0) break
                        entryBytes += read
                        totalUncompressed += read
                        if (totalUncompressed > MAX_UNCOMPRESSED_BYTES) {
                            return ValidationResult.Invalid("Uncompressed archive exceeds safety limit")
                        }
                        md.update(buf, 0, read)
                        if (capture != null) {
                            if ((name == "icon.webp" || name == "icon.png") && entryBytes > MAX_ICON_BYTES) {
                                return ValidationResult.Invalid("Plugin icon exceeds ${MAX_ICON_BYTES / 1024} KB limit")
                            }
                            capture.write(buf, 0, read)
                        }
                    }
                    zis.closeEntry()

                    entryDigests[name] = toHex(md.digest())

                    when {
                        name == PluginApiConstants.MANIFEST_ENTRY -> {
                            if (manifestText != null) {
                                return ValidationResult.Invalid("Duplicate manifest.json")
                            }
                            manifestText = capture?.toByteArray()?.toString(StandardCharsets.UTF_8)
                        }
                        name == PluginApiConstants.CHECKSUMS_ENTRY -> {
                            checksumsText = capture?.toByteArray()?.toString(StandardCharsets.UTF_8)
                        }
                        name == PluginApiConstants.PRIMARY_DEX_ENTRY -> {
                            hasPrimaryDex = true
                            dexCount++
                        }
                        Regex("^classes[2-9]\\d*\\.dex$").matches(name) -> {
                            dexCount++
                        }
                        name == "icon.webp" || (name == "icon.png" && iconBytes == null) -> {
                            iconBytes = capture?.toByteArray()
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            return ValidationResult.Invalid("Corrupted .slxp archive: ${t.message ?: t.javaClass.simpleName}")
        }

        if (manifestText.isNullOrBlank()) {
            return ValidationResult.Invalid("Missing required manifest.json")
        }
        if (!hasPrimaryDex) {
            return ValidationResult.Invalid("Missing required classes.dex")
        }

        if (!checksumsText.isNullOrBlank()) {
            val checksumError = verifyChecksums(checksumsText, entryDigests)
            if (checksumError != null) return ValidationResult.Invalid(checksumError)
        }

        val manifest = try {
            PluginManifest.fromJson(JSONObject(manifestText))
        } catch (t: Throwable) {
            return ValidationResult.Invalid("Invalid manifest.json: ${t.message ?: t.javaClass.simpleName}")
        }

        val manifestError = validateManifest(manifest, hostVersionCode)
        if (manifestError != null) return ValidationResult.Invalid(manifestError)

        return ValidationResult.Valid(
            ValidatedArchive(
                manifest = manifest,
                sha256 = archiveSha256,
                sizeBytes = archiveSizeBytes,
                dexEntryCount = dexCount,
                iconBytes = iconBytes,
            )
        )
    }

    fun validateManifest(manifest: PluginManifest, hostVersionCode: Int): String? {
        if (manifest.schemaVersion != PluginApiConstants.MANIFEST_SCHEMA_VERSION) {
            return "Unsupported manifest schemaVersion: ${manifest.schemaVersion}"
        }
        if (!PLUGIN_ID_REGEX.matches(manifest.id)) {
            return "Invalid plugin id: '${manifest.id}'"
        }
        if (manifest.name.isBlank()) return "Plugin name must not be blank"
        if (manifest.version.isBlank() || manifest.versionCode <= 0) {
            return "Invalid version / versionCode"
        }
        if (manifest.apiVersion !in 1..PluginApiConstants.PLUGIN_API_VERSION) {
            return "Incompatible plugin apiVersion=${manifest.apiVersion} (host supports 1..${PluginApiConstants.PLUGIN_API_VERSION})"
        }
        if (manifest.minHostVersionCode > hostVersionCode) {
            return "Requires SuperLyricX versionCode >= ${manifest.minHostVersionCode} (current: $hostVersionCode)"
        }
        if (manifest.targetPackages.isEmpty()) {
            return "All plugins must explicitly declare non-empty targetPackages (use [\"*\"] for universal resolver plugins)"
        }
        for (pkg in manifest.targetPackages) {
            if (!PACKAGE_NAME_REGEX.matches(pkg)) {
                return "Invalid target package name: '$pkg'"
            }
        }
        if (manifest.supportsAppHook) {
            if (manifest.appHookEntry.isNullOrBlank() || !CLASS_NAME_REGEX.matches(manifest.appHookEntry)) {
                return "APP_HOOK / HYBRID plugin must declare a valid entries.appHook class"
            }
            val concreteTargets = manifest.targetPackages.filter { it != "*" }
            if (concreteTargets.isEmpty()) {
                return "APP_HOOK / HYBRID plugin must declare at least one concrete targetPackage (wildcard '*' is disallowed for app hooks)"
            }
            if (concreteTargets.any { it == "android" || it == "system" || it == "com.hchen.superlyricx" }) {
                return "APP_HOOK plugin cannot target system_server ('android'/'system') or SuperLyricX itself"
            }
        }
        if (manifest.supportsResolver) {
            if (manifest.resolverEntry.isNullOrBlank() || !CLASS_NAME_REGEX.matches(manifest.resolverEntry)) {
                return "RESOLVER / HYBRID plugin must declare a valid entries.resolver class"
            }
        }
        if (manifest.kind == PluginKind.RESOLVER) {
            if (!manifest.appHookEntry.isNullOrBlank()) {
                return "RESOLVER plugin must not declare entries.appHook"
            }
            if (manifest.appHookPolicy != null) {
                return "RESOLVER plugin must not declare appHookPolicy"
            }
            val forbidden = manifest.permissions.filter { it.uppercase(Locale.ROOT) in HOOK_ONLY_PERMISSIONS }
            if (forbidden.isNotEmpty()) {
                return "RESOLVER plugin cannot request hook-only permissions: ${forbidden.joinToString(", ")}"
            }
        }
        if (manifest.kind == PluginKind.APP_HOOK) {
            if (!manifest.resolverEntry.isNullOrBlank()) {
                return "APP_HOOK plugin must not declare entries.resolver"
            }
        }
        return null
    }

    internal fun isSafeEntryName(name: String): Boolean {
        if (name.isBlank()) return false
        if (name.startsWith("/") || name.startsWith("\\") || name.contains('\\')) return false
        if (name.contains('\u0000')) return false
        val segments = name.split('/')
        return segments.none { it == ".." || it == "." }
    }

    private fun verifyChecksums(raw: String, actualDigests: Map<String, String>): String? {
        for (line in raw.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            val parts = trimmed.split(Regex("\\s+"), limit = 2)
            if (parts.size != 2) return "Malformed line in META-INF/SHA256SUMS"
            val expected = parts[0].lowercase(Locale.ROOT)
            val path = parts[1].removePrefix("*").trim()
            if (path == PluginApiConstants.CHECKSUMS_ENTRY) continue
            val actual = actualDigests[path]
                ?: return "Checksum entry missing from archive: $path"
            if (!actual.equals(expected, ignoreCase = true)) {
                return "Checksum mismatch for entry: $path"
            }
        }
        return null
    }

    fun computeFileSha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { fis ->
            val buf = ByteArray(8192)
            while (true) {
                val read = fis.read(buf)
                if (read <= 0) break
                md.update(buf, 0, read)
            }
        }
        return toHex(md.digest())
    }

    private fun toHex(bytes: ByteArray): String = buildString(bytes.size * 2) {
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            append(HEX[v ushr 4])
            append(HEX[v and 0x0F])
        }
    }

    private val HEX = charArrayOf('0', '1', '2', '3', '4', '5', '6', '7', '8', '9', 'a', 'b', 'c', 'd', 'e', 'f')
}
