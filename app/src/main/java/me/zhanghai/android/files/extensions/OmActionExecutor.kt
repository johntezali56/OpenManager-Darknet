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
        filePath: String,
        settings: Map<String, String> = emptyMap()
    ): Pair<String, String?> {
        val template = action.runner.commandTemplate
            ?: throw OmFormatException("Missing commandTemplate")
        val normalized = filePath.replace('\\', '/')
        val lastSlash = normalized.lastIndexOf('/')
        val dir = if (lastSlash > 0) normalized.substring(0, lastSlash) else "/"
        val name = if (lastSlash >= 0) normalized.substring(lastSlash + 1) else normalized
        val command = OmPackageSecurity.buildSafeCommand(template, normalized, dir, name, settings)
        val cwd = OmPackageSecurity.resolveWorkingDirectory(action.runner.cwd, dir)
        return command to cwd
    }

    fun applyTransform(transform: String, text: String): String = when (transform) {
        "uppercase" -> text.uppercase()
        "lowercase" -> text.lowercase()
        "trim" -> text.trim()
        "base64_encode" -> encodeBase64(text.toByteArray(Charsets.UTF_8))
        "base64_decode" -> String(decodeBase64(text), Charsets.UTF_8)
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

    private const val B64_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

    private fun encodeBase64(bytes: ByteArray): String {
        val sb = StringBuilder(((bytes.size + 2) / 3) * 4)
        var i = 0
        while (i < bytes.size) {
            val b0 = bytes[i++].toInt() and 0xFF
            val hasB1 = i < bytes.size
            val b1 = if (hasB1) bytes[i++].toInt() and 0xFF else 0
            val hasB2 = i < bytes.size
            val b2 = if (hasB2) bytes[i++].toInt() and 0xFF else 0
            sb.append(B64_ALPHABET[b0 ushr 2])
            sb.append(B64_ALPHABET[((b0 and 0x03) shl 4) or (b1 ushr 4)])
            sb.append(if (hasB1) B64_ALPHABET[((b1 and 0x0F) shl 2) or (b2 ushr 6)] else '=')
            sb.append(if (hasB2) B64_ALPHABET[b2 and 0x3F] else '=')
        }
        return sb.toString()
    }

    private fun decodeBase64(input: String): ByteArray {
        val clean = input.filterNot { it.isWhitespace() }
        val out = ByteArrayOutputStream((clean.length * 3) / 4)
        var buffer = 0
        var bits = 0
        for (ch in clean) {
            if (ch == '=') break
            val idx = B64_ALPHABET.indexOf(ch)
            if (idx < 0) throw OmFormatException("Invalid base64 character")
            buffer = (buffer shl 6) or idx
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out.write((buffer ushr bits) and 0xFF)
            }
        }
        return out.toByteArray()
    }
}
