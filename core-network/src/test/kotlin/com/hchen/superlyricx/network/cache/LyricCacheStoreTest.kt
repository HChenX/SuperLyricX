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

package com.hchen.superlyricx.network.cache

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Files

class LyricCacheStoreTest {

    @Test
    fun `writes atomically, reads back, and isolates namespaces`(@TempDir tempDir: File) {
        val store = LyricCacheStore(tempDir)
        assertTrue(store.putSync(LyricCacheStore.NS_NETEASE, "12345", """{"lrc":"hello"}"""))
        assertTrue(store.putSync(LyricCacheStore.NS_KUGOU, "12345", """{"krc":"world"}"""))

        assertEquals("""{"lrc":"hello"}""", store.getText(LyricCacheStore.NS_NETEASE, "12345"))
        assertEquals("""{"krc":"world"}""", store.getText(LyricCacheStore.NS_KUGOU, "12345"))

        assertTrue(store.clearAll())
        assertNull(store.getText(LyricCacheStore.NS_NETEASE, "12345"))
        assertNull(store.getText(LyricCacheStore.NS_KUGOU, "12345"))
    }

    @Test
    fun `version mismatch and corrupted length frames are treated as miss and deleted`(@TempDir tempDir: File) {
        val v1 = LyricCacheStore(tempDir, cacheVersion = 1)
        val payload = byteArrayOf(1, 2, 3, 4, 5)
        assertTrue(v1.putSync(LyricCacheStore.NS_QQ, "mid001", payload))
        assertArrayEquals(payload, v1.getBytes(LyricCacheStore.NS_QQ, "mid001"))

        // Different cache version sees miss and deletes old file
        val v2 = LyricCacheStore(tempDir, cacheVersion = 2)
        assertNull(v2.getBytes(LyricCacheStore.NS_QQ, "mid001"))

        // Truncated/corrupted file is deleted and returns null
        assertTrue(v2.putSync(LyricCacheStore.NS_QQ, "mid002", "valid-payload-json"))
        val cacheFile = File(tempDir, "superlyricx_cache/QQ/mid002.cache")
        assertTrue(cacheFile.exists())
        val raw = Files.readAllBytes(cacheFile.toPath())
        Files.write(cacheFile.toPath(), raw.copyOf(raw.size - 3))
        assertNull(v2.getBytes(LyricCacheStore.NS_QQ, "mid002"))
        assertFalse(cacheFile.exists())
    }

    @Test
    fun `rejects path traversal keys and namespaces`(@TempDir tempDir: File) {
        val store = LyricCacheStore(tempDir)
        assertFalse(store.putSync("../escape", "key", "data"))
        assertFalse(store.putSync(LyricCacheStore.NS_NETEASE, "../escape", "data"))
        assertNull(store.getBytes(LyricCacheStore.NS_NETEASE, "../escape"))
    }
}
