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

package com.hchen.superlyricx.plugin.loader

/**
 * Filtering parent [ClassLoader] for `.slxp` plugins.
 *
 * Security & ABI isolation contract:
 * 1. Explicitly BLOCKS `com.hchen.superlyricapi.` so plugins can NEVER directly access or register
 *    as SuperLyricApi v3/v4 publishers (sole publishing authority belongs to SuperLyricX).
 * 2. Explicitly BLOCKS SuperLyricX internal implementation packages (everything under
 *    `com.hchen.superlyricx.` except `com.hchen.superlyricx.plugin.api.`).
 * 3. Allows only stable host/platform contracts:
 *    - `com.hchen.superlyricx.plugin.api.`
 *    - `io.github.libxposed.api.`
 *    - `org.luckypray.dexkit.`
 *    - `kotlin.` / `kotlinx.` / `androidx.annotation.`
 *    - Standard Android / JDK packages (`java.`, `javax.`, `android.`, `dalvik.`, `org.json.`, `org.xml.`, `org.w3c.`)
 * 4. Any other package (such as plugin-bundled libraries) throws [ClassNotFoundException] from
 *    this parent so the child `InMemoryDexClassLoader` resolves its own copy without conflicts.
 */
class HostApiFilteringClassLoader(
    private val hostClassLoader: ClassLoader,
    bootClassLoader: ClassLoader = ClassLoader.getSystemClassLoader().parent ?: hostClassLoader,
) : ClassLoader(bootClassLoader) {

    @Throws(ClassNotFoundException::class)
    override fun loadClass(name: String, resolve: Boolean): Class<*> {
        if (isExplicitlyBlocked(name)) {
            throw ClassNotFoundException("Blocked host/internal class from plugin ClassLoader: $name")
        }
        if (isPlatformClass(name)) {
            return super.loadClass(name, resolve)
        }
        if (isAllowedHostContract(name)) {
            return hostClassLoader.loadClass(name)
        }
        throw ClassNotFoundException("Non-contract class deferred to plugin dex: $name")
    }

    companion object {
        private val BLOCKED_PREFIXES = arrayOf(
            "com.hchen.superlyricapi.",
            "com.hchen.hooktool.util.prefs.",
            "com.hchen.hooktool.entry.",
        )

        private val PLATFORM_PREFIXES = arrayOf(
            "java.",
            "javax.",
            "android.",
            "dalvik.",
            "org.json.",
            "org.xml.",
            "org.w3c.",
            "sun.",
        )

        private val ALLOWED_HOST_PREFIXES = arrayOf(
            "com.hchen.superlyricx.plugin.api.",
            "io.github.libxposed.api.",
            "org.luckypray.dexkit.",
            "com.hchen.hooktool.kt.",
            "com.hchen.hooktool.hook.",
            "com.hchen.hooktool.reflect.",
            "com.hchen.hooktool.host.",
            "com.hchen.hooktool.config.",
            "com.hchen.hooktool.log.",
            "kotlin.",
            "kotlinx.",
            "androidx.annotation.",
        )

        fun isExplicitlyBlocked(name: String): Boolean {
            for (prefix in BLOCKED_PREFIXES) {
                if (name.startsWith(prefix)) return true
            }
            if (name.startsWith("com.hchen.superlyricx.") &&
                !name.startsWith("com.hchen.superlyricx.plugin.api.")
            ) {
                return true
            }
            return false
        }

        fun isPlatformClass(name: String): Boolean {
            for (prefix in PLATFORM_PREFIXES) {
                if (name.startsWith(prefix)) return true
            }
            return false
        }

        fun isAllowedHostContract(name: String): Boolean {
            for (prefix in ALLOWED_HOST_PREFIXES) {
                if (name.startsWith(prefix)) return true
            }
            return false
        }
    }
}
