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

object PayloadLimits {
    const val MAX_PAYLOAD_BYTES = 4 * 1024 * 1024
    const val MAX_INFLATED_BYTES = 8 * 1024 * 1024
}

class DecodeException(message: String, cause: Throwable? = null) : Exception(message, cause)

object PayloadBytes {
    @JvmStatic
    fun decode(raw: String?): ByteArray {
        if (raw.isNullOrBlank()) return ByteArray(0)
        val trimmed = raw.trim()
        if (trimmed.length >= 2 && trimmed.length % 2 == 0 && isHex(trimmed)) {
            return hexToBytes(trimmed)
        }
        return runCatching {
            java.util.Base64.getMimeDecoder().decode(trimmed)
        }.getOrElse {
            trimmed.toByteArray(Charsets.UTF_8)
        }
    }

    private fun isHex(s: String): Boolean {
        for (c in s) {
            val ok = (c in '0'..'9') || (c in 'a'..'f') || (c in 'A'..'F')
            if (!ok) return false
        }
        return true
    }

    private fun hexToBytes(hex: String): ByteArray {
        val out = ByteArray(hex.length / 2)
        var i = 0
        while (i < hex.length) {
            out[i / 2] = ((Character.digit(hex[i], 16) shl 4) + Character.digit(hex[i + 1], 16)).toByte()
            i += 2
        }
        return out
    }
}

object Zlib {
    @JvmStatic
    @Throws(DecodeException::class)
    fun inflateToString(compressed: ByteArray): String {
        val inflater = java.util.zip.Inflater()
        return try {
            inflater.setInput(compressed)
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            var total = 0
            while (!inflater.finished()) {
                val count = inflater.inflate(buffer)
                if (count == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) break
                }
                total += count
                if (total > PayloadLimits.MAX_INFLATED_BYTES) {
                    throw DecodeException("zlib inflated payload exceeds limit")
                }
                out.write(buffer, 0, count)
            }
            if (out.size() == 0) {
                throw DecodeException("zlib produced empty output")
            }
            out.toString(Charsets.UTF_8)
        } catch (e: DecodeException) {
            throw e
        } catch (e: Throwable) {
            throw DecodeException("zlib inflate failed: ${e.message}", e)
        } finally {
            inflater.end()
        }
    }
}
