/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.extensions

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.net.URLEncoder

/**
 * Sandboxed executor for declarative `.omplugin` actions.
 * No arbitrary code is loaded: every action goes through a strict allowlisted runner.
 */
object OmActionExecutor {
    private const val MAX_RESPONSE_BYTES = 128 * 1024

    fun buildTerminalInvocation(
        action: OmPluginAction,
        filePath: String
    ): Pair<String, String?> {
        val template = action.runner.commandTemplate
            ?: throw OmFormatException("Missing commandTemplate")
        val normalized = filePath.replace('\\', '/')
        val lastSlash = normalized.lastIndexOf('/')
        val dir = if (lastSlash > 0) normalized.substring(0, lastSlash) else "/"
        val name = if (lastSlash >= 0) normalized.substring(lastSlash + 1) else normalized
        val command = OmPackageSecurity.buildSafeCommand(template, normalized, dir, name)
        val cwd = OmPackageSecurity.resolveWorkingDirectory(action.runner.cwd, dir)
        return command to cwd
    }

    fun applyTransform(transform: String, text: String): String = when (transform) {
        "uppercase" -> text.uppercase()
        "lowercase" -> text.lowercase()
        "trim" -> text.trim()
        "base64_encode" -> Base64.encodeToString(text.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        "base64_decode" -> String(Base64.decode(text.trim(), Base64.DEFAULT), Charsets.UTF_8)
        "url_encode" -> OmPackageSecurity.percentEncode(text)
        "url_decode" -> java.net.URLDecoder.decode(text, "UTF-8")
        "sha256" -> OmPackageSecurity.sha256Hex(text.toByteArray(Charsets.UTF_8))
        else -> throw OmSecurityException("Unsupported transform: $transform")
    }

    suspend fun runEditorSelectionAction(
        context: Context,
        action: OmPluginAction,
        selectedText: String,
        targetLangOverride: String? = null
    ): Result<String> = runCatching {
        when (action.runner.kind) {
            OmRunnerKind.HTTP_TRANSLATE -> {
                val endpoint = action.runner.endpoint ?: throw OmFormatException("Missing endpoint")
                val targetLang = (targetLangOverride ?: action.runner.defaultTargetLang ?: "en").trim()
                val timeout = action.runner.timeoutMs
                withContext(Dispatchers.IO) {
                    translateHttps(endpoint, selectedText, targetLang, timeout)
                }
            }
            OmRunnerKind.COPY_TRANSFORMED -> {
                val transform = action.runner.transform ?: throw OmFormatException("Missing transform")
                val output = applyTransform(transform, selectedText)
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText(action.title, output))
                output
            }
            OmRunnerKind.OPEN_URL -> {
                val template = action.runner.urlTemplate ?: throw OmFormatException("Missing urlTemplate")
                val url = OmPackageSecurity.buildSafeUrl(template, mapOf("text" to selectedText))
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                url
            }
            else -> throw OmSecurityException("Unsupported editor action runner: ${action.runner.kind}")
        }
    }

    private fun translateHttps(
        endpoint: String,
        text: String,
        targetLang: String,
        timeoutMs: Int
    ): String {
        val query = "client=gtx&sl=auto&tl=${URLEncoder.encode(targetLang, "UTF-8")}" +
            "&dt=t&q=${URLEncoder.encode(text.take(4000), "UTF-8")}"
        val fullUrl = if ('?' in endpoint) "$endpoint&$query" else "$endpoint?$query"
        if (!OmPackageSecurity.isSafeHttpsUrl(fullUrl)) {
            throw OmSecurityException("Blocked unsafe translation URL")
        }
        val url = URL(fullUrl)
        val addresses = InetAddress.getAllByName(url.host)
        if (addresses.isEmpty() || addresses.any { !OmPackageSecurity.isPublicAddress(it, resolved = true) }) {
            throw OmSecurityException("Translation host resolves to a non-public address")
        }
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            instanceFollowRedirects = false
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "OpenManager-Plugin")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw OmFormatException("HTTP $code from translator")
            val body = readBoundedUtf8(conn.inputStream, MAX_RESPONSE_BYTES)
            return parseTranslateResponse(body)
        } finally {
            conn.disconnect()
        }
    }

    /** Parses Google's `[[["translated","source",...],...],...]` array response. */
    fun parseTranslateResponse(body: String): String {
        val trimmed = body.trim()
        if (trimmed.startsWith("[")) {
            val outer = JSONArray(trimmed)
            val segments = outer.optJSONArray(0) ?: throw OmFormatException("Unexpected translation response")
            val sb = StringBuilder()
            for (i in 0 until segments.length()) {
                val seg = segments.optJSONArray(i) ?: continue
                val piece = seg.optString(0, "")
                if (piece.isNotEmpty()) sb.append(piece)
            }
            if (sb.isNotEmpty()) return sb.toString()
        }
        val obj = OmJson.parseObject(trimmed)
        val direct = obj.stringOrNull("translatedText") ?: obj.stringOrNull("translation")
        if (!direct.isNullOrEmpty()) return direct
        throw OmFormatException("No translated text in response")
    }

    internal fun readBoundedUtf8(stream: java.io.InputStream, maxBytes: Int): String {
        stream.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > maxBytes) throw OmSecurityException("Response exceeds $maxBytes bytes")
                out.write(buf, 0, n)
            }
            return out.toString(Charsets.UTF_8.name())
        }
    }
}
