/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.extensions

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL

/**
 * Fetches multi-plugin / multi-theme GitHub repositories (`registry.json` v1) and installs
 * packages with SHA-256 verification and strict HTTPS / SSRF protection.
 */
object OmStoreClient {
    private const val MAX_REGISTRY_BYTES = 1024 * 1024
    private const val TIMEOUT_MS = 8_000
    private const val MAX_REDIRECTS = 3

    private val GITHUB_SHORTHAND = Regex("^([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+)$")
    private val GITHUB_URL = Regex("^https://github\\.com/([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+?)(?:\\.git)?(?:/.*)?$", RegexOption.IGNORE_CASE)

    /** Normalizes `owner/repo`, `https://github.com/owner/repo`, or a direct `registry.json` URL. */
    fun normalizeRegistryUrls(input: String): List<String> {
        val trimmed = input.trim().trimEnd('/')
        if (trimmed.isEmpty()) return emptyList()
        val shorthand = GITHUB_SHORTHAND.matchEntire(trimmed)
        if (shorthand != null) {
            val (owner, repo) = shorthand.destructured
            return listOf(
                "https://raw.githubusercontent.com/$owner/$repo/main/registry.json",
                "https://raw.githubusercontent.com/$owner/$repo/master/registry.json"
            )
        }
        val gh = GITHUB_URL.matchEntire(trimmed)
        if (gh != null) {
            val (owner, repo) = gh.destructured
            return listOf(
                "https://raw.githubusercontent.com/$owner/$repo/main/registry.json",
                "https://raw.githubusercontent.com/$owner/$repo/master/registry.json"
            )
        }
        if (OmPackageSecurity.isSafeHttpsUrl(trimmed)) {
            return listOf(trimmed)
        }
        return emptyList()
    }

    suspend fun fetchRegistry(repoInput: String): Result<OmRegistry> = withContext(Dispatchers.IO) {
        val candidates = normalizeRegistryUrls(repoInput)
        if (candidates.isEmpty()) {
            return@withContext Result.failure(OmFormatException("Invalid GitHub repository or registry URL"))
        }
        var lastError: Throwable? = null
        for (url in candidates) {
            val attempt = runCatching {
                val bytes = downloadBytes(url, MAX_REGISTRY_BYTES)
                OmRegistry.parse(String(bytes, Charsets.UTF_8))
            }
            if (attempt.isSuccess) return@withContext attempt
            lastError = attempt.exceptionOrNull()
        }
        Result.failure(lastError ?: OmFormatException("Could not load registry.json"))
    }

    suspend fun downloadAndInstall(
        context: Context,
        item: OmRegistryItem,
        autoApplyTheme: Boolean = true
    ): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            val startNs = System.nanoTime()
            val maxBytes = OmPackageSecurity.MAX_PACKAGE_FILE_BYTES.toInt()
            val bytes = downloadBytes(item.downloadUrl, maxBytes)
            if (item.isPlugin) {
                OmPluginManager.installFromBytes(context.filesDir, bytes, item.sha256).getOrThrow()
            } else {
                OmThemeManager.installFromBytes(
                    context.filesDir, bytes, item.sha256, autoApply = autoApplyTheme
                ).getOrThrow()
            }
            (System.nanoTime() - startNs) / 1_000_000L
        }
    }

    private fun downloadBytes(startUrl: String, maxBytes: Int): ByteArray {
        var current = startUrl
        repeat(MAX_REDIRECTS + 1) {
            if (!OmPackageSecurity.isSafeHttpsUrl(current)) {
                throw OmSecurityException("Unsafe URL blocked: $current")
            }
            val url = URL(current)
            val addresses = InetAddress.getAllByName(url.host)
            if (addresses.isEmpty() || addresses.any { !OmPackageSecurity.isPublicAddress(it, resolved = true) }) {
                throw OmSecurityException("Host resolves to a non-public address: ${url.host}")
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
                if (code in listOf(301, 302, 303, 307, 308)) {
                    val loc = conn.getHeaderField("Location") ?: throw OmFormatException("Redirect without Location")
                    current = URL(url, loc).toString()
                    return@repeat
                }
                if (code !in 200..299) throw OmFormatException("HTTP $code downloading $current")
                val declared = conn.contentLengthLong
                if (declared > maxBytes) throw OmSecurityException("Download exceeds $maxBytes bytes")
                return conn.inputStream.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    var total = 0
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > maxBytes) throw OmSecurityException("Download exceeds $maxBytes bytes")
                        out.write(buf, 0, n)
                    }
                    out.toByteArray()
                }
            } finally {
                conn.disconnect()
            }
        }
        throw OmSecurityException("Too many redirects")
    }
}
