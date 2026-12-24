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
