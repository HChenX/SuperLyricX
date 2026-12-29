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

package com.hchen.superlyricx.kernel.decode

/**
 * KuGou KRC payload decryptor (magic "krc1" + 16-byte XOR + zlib).
 */
object KrcCipher {
    private val KRC_KEY = byteArrayOf(
        0x40, 0x47, 0x61, 0x77, 0x5e, 0x32, 0x74, 0x47,
        0x51, 0x36, 0x31, 0x2d, 0xce.toByte(), 0xd2.toByte(), 0x6e, 0x69,
    )
    private val KRC_MAGIC = byteArrayOf(0x6b, 0x72, 0x63, 0x31)

    @JvmStatic
    fun hasKrcMagic(bytes: ByteArray?): Boolean {
        if (bytes == null || bytes.size <= KRC_MAGIC.size) return false
        for (i in KRC_MAGIC.indices) {
            if (bytes[i] != KRC_MAGIC[i]) return false
        }
        return true
    }

    @JvmStatic
    @Throws(DecodeException::class)
    fun decrypt(krcBytes: ByteArray?): String {
        if (krcBytes == null || krcBytes.isEmpty()) {
            throw DecodeException("empty krc payload")
        }
        if (!hasKrcMagic(krcBytes)) {
            return String(krcBytes, Charsets.UTF_8)
        }
        val payload = ByteArray(krcBytes.size - KRC_MAGIC.size)
        for (i in payload.indices) {
            payload[i] = (krcBytes[i + KRC_MAGIC.size].toInt() xor KRC_KEY[i % KRC_KEY.size].toInt()).toByte()
        }
        return Zlib.inflateToString(payload)
    }
}
