package com.musicplayer.android.core.network

import okhttp3.ResponseBody
import java.io.ByteArrayOutputStream
import java.io.InputStream

/**
 * Shared helper to read HTTP response bodies and streams with a strict upper bound in bytes,
 * preventing unbounded RAM allocations and OOMs.
 */
object BoundedHttpReader {
    private const val CHUNK_SIZE = 16 * 1024

    fun readBytesLimited(body: ResponseBody, maxBytes: Long): ByteArray? {
        if (maxBytes <= 0L) return null
        val declaredLength = body.contentLength()
        if (declaredLength > maxBytes) return null
        return body.byteStream().use { stream -> readBytesLimited(stream, maxBytes) }
    }

    fun readBytesLimited(stream: InputStream, maxBytes: Long): ByteArray? {
        if (maxBytes <= 0L) return null
        val out = ByteArrayOutputStream()
        val buf = ByteArray(CHUNK_SIZE)
        var total = 0L
        while (true) {
            val read = stream.read(buf)
            if (read == -1) break
            total += read
            if (total > maxBytes) {
                return null
            }
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }
}
