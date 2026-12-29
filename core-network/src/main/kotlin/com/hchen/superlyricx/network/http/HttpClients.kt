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

package com.hchen.superlyricx.network.http

import okhttp3.OkHttpClient
import okhttp3.ResponseBody
import okhttp3.brotli.BrotliInterceptor
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

object HttpClients {
    const val MAX_BODY_BYTES = 4 * 1024 * 1024

    val standard: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .addInterceptor(BrotliInterceptor)
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .writeTimeout(8, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }
}

fun ResponseBody.readTextBounded(maxBytes: Int = HttpClients.MAX_BODY_BYTES): String {
    val bytes = readBytesBounded(maxBytes)
    return String(bytes, StandardCharsets.UTF_8)
}

fun ResponseBody.readBytesBounded(maxBytes: Int = HttpClients.MAX_BODY_BYTES): ByteArray {
    val contentLength = contentLength()
    if (contentLength > maxBytes) {
        throw IOException("Response body too large: $contentLength > $maxBytes")
    }
    byteStream().use { input ->
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val read = input.read(buf)
            if (read < 0) break
            total += read
            if (total > maxBytes) {
                throw IOException("Response stream exceeded limit $maxBytes bytes")
            }
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }
}

/**
 * Injectable lightweight logger so :core-network runs cleanly in JVM unit tests
 * while forwarding to XposedLog inside system_server.
 */
object NetworkDiag {
    const val TAG = "SLXDiag"

    interface Logger {
        fun d(tag: String, msg: String)
        fun w(tag: String, msg: String, t: Throwable? = null)
    }

    @Volatile
    var logger: Logger = object : Logger {
        override fun d(tag: String, msg: String) = Unit
        override fun w(tag: String, msg: String, t: Throwable?) = Unit
    }

    fun d(source: String, msg: String) = logger.d(TAG, "[$source] $msg")
    fun w(source: String, msg: String, t: Throwable? = null) = logger.w(TAG, "[$source] $msg", t)
}
