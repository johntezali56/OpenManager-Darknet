/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.extensions

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL

/**
 * Tiny bounded memory + disk cache for Store icons and plugin/theme detail screenshots.
 * Enforces HTTPS, SSRF blocking, and downsampling so scrolling stays instantaneous.
 */
object OmMediaCache {
    private const val DIR = "om_ext_media"
    private const val MAX_MEMORY_BYTES = 4 * 1024 * 1024
    private const val MAX_DOWNLOAD_BYTES = 2 * 1024 * 1024
    private const val TIMEOUT_MS = 7_000

    private val memory = object : LruCache<String, Bitmap>(MAX_MEMORY_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount.coerceAtLeast(1)
    }

    fun loadLocal(file: File, maxPx: Int): Bitmap? {
        val key = "local:${file.path}:${file.lastModified()}:$maxPx"
        memory.get(key)?.let { return it }
        if (!file.isFile) return null
        val bitmap = decodeDownsampled(file.readBytes(), maxPx) ?: return null
        memory.put(key, bitmap)
        return bitmap
    }

    suspend fun loadRemote(context: Context, url: String, maxPx: Int): Bitmap? {
        if (!OmPackageSecurity.isSafeHttpsUrl(url)) return null
        val key = "url:${OmPackageSecurity.sha256Hex(url.toByteArray(Charsets.UTF_8))}:$maxPx"
        memory.get(key)?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching {
                val cacheDir = File(context.cacheDir, DIR).apply { mkdirs() }
                val cacheFile = File(cacheDir, "${key.substringAfter("url:").replace(':', '_')}.img")
                val bytes = if (cacheFile.isFile && cacheFile.length() in 1..MAX_DOWNLOAD_BYTES) {
                    cacheFile.readBytes()
                } else {
                    val downloaded = downloadHttpsImage(url)
                    runCatching { cacheFile.writeBytes(downloaded) }
                    downloaded
                }
                decodeDownsampled(bytes, maxPx)?.also { memory.put(key, it) }
            }.getOrNull()
        }
    }

    private fun downloadHttpsImage(urlStr: String): ByteArray {
        val url = URL(urlStr)
        val addresses = InetAddress.getAllByName(url.host)
        if (addresses.isEmpty() || addresses.any { !OmPackageSecurity.isPublicAddress(it, resolved = true) }) {
            throw OmSecurityException("Image host resolves to non-public address")
        }
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            instanceFollowRedirects = false
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            setRequestProperty("User-Agent", "OpenManager-Store")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw OmFormatException("HTTP $code")
            val declared = conn.contentLengthLong
            if (declared > MAX_DOWNLOAD_BYTES) throw OmSecurityException("Image too large")
            return conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > MAX_DOWNLOAD_BYTES) throw OmSecurityException("Image too large")
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun decodeDownsampled(bytes: ByteArray, maxPx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxPx || bounds.outHeight / (sample * 2) >= maxPx) {
            sample *= 2
        }
        return BitmapFactory.decodeByteArray(
            bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }
        )
    }
}
