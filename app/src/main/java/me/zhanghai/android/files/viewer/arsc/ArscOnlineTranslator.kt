/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.arsc

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Lightweight online batch translator for ARSC Translation Mode using [HttpURLConnection] with
 * placeholder protection ([ArscTranslationGuard.protect]/[ArscTranslationGuard.restore]).
 */
object ArscOnlineTranslator {

    private const val TIMEOUT_MS = 12_000
    private const val SPLIT_MARKER = "[[OM_SPLIT]]"
    private const val GOOGLE_BATCH_MAX_ITEMS = 12
    private const val GOOGLE_BATCH_MAX_CHARS = 1200

    enum class Engine {
        GOOGLE_GTX,
        MYMEMORY,
        LIBRE_TRANSLATE
    }

    data class Config(
        val engine: Engine,
        val sourceLang: String = "auto",
        val targetLang: String,
        val customEndpoint: String = "",
        val apiKey: String = ""
    )

    val COMMON_TARGET_LANGS: List<Pair<String, String>> = listOf(
        "es" to "Español (es)",
        "en" to "English (en)",
        "zh-CN" to "简体中文 (zh-CN)",
        "zh-TW" to "繁體中文 (zh-TW)",
        "ru" to "Русский (ru)",
        "pt" to "Português (pt)",
        "id" to "Indonesia (id)",
        "vi" to "Tiếng Việt (vi)",
        "ja" to "日本語 (ja)",
        "ko" to "한국어 (ko)",
        "fr" to "Français (fr)",
        "de" to "Deutsch (de)",
        "it" to "Italiano (it)",
        "tr" to "Türkçe (tr)",
        "ar" to "العربية (ar)",
        "uk" to "Українська (uk)",
        "pl" to "Polski (pl)",
        "th" to "ไทย (th)",
        "hi" to "हिन्दी (hi)",
        "nl" to "Nederlands (nl)"
    )

    /** Maps an Android ARSC qualifier (e.g. `"-zh-rCN"`, `"-in"`, `"-es"`) to translate API language code. */
    fun qualifierToTranslateLang(qualifiers: String): String {
        val clean = qualifiers.removePrefix("-").trim()
        if (clean.isEmpty()) return "auto"
        val lower = clean.lowercase(Locale.ROOT)
        return when {
            lower == "zh-rcn" || lower == "zh-rchs" || lower == "zh-hans" -> "zh-CN"
            lower == "zh-rtw" || lower == "zh-rhk" || lower == "zh-rcht" || lower == "zh-hant" -> "zh-TW"
            lower == "in" || lower.startsWith("in-") -> "id"
            lower == "iw" || lower.startsWith("iw-") -> "he"
            lower == "tl" || lower.startsWith("tl-") -> "tl"
            else -> {
                val base = lower.substringBefore('-')
                if (base.length in 2..3) base else "en"
            }
        }
    }

    /**
     * Translates [items], protecting placeholders for each item. Returns a list of the same size
     * where any individual item whose translation failed or broke placeholders is `null`.
     */
    suspend fun translateBatch(
        items: List<String>,
        config: Config,
        onProgress: ((done: Int, total: Int) -> Unit)? = null
    ): List<String?> {
        if (items.isEmpty()) return emptyList()
        val results = MutableList<String?>(items.size) { null }
        when (config.engine) {
            Engine.GOOGLE_GTX -> translateGoogleBatches(items, config, results, onProgress)
            Engine.MYMEMORY, Engine.LIBRE_TRANSLATE -> {
                for (i in items.indices) {
                    currentCoroutineContext().ensureActive()
                    results[i] = translateSingle(items[i], config)
                    onProgress?.invoke(i + 1, items.size)
                }
            }
        }
        return results
    }

    private suspend fun translateGoogleBatches(
        items: List<String>,
        config: Config,
        out: MutableList<String?>,
        onProgress: ((done: Int, total: Int) -> Unit)?
    ) {
        var idx = 0
        while (idx < items.size) {
            currentCoroutineContext().ensureActive()
            val chunkProtected = ArrayList<ArscTranslationGuard.ProtectedText>(GOOGLE_BATCH_MAX_ITEMS)
            val chunkIndices = ArrayList<Int>(GOOGLE_BATCH_MAX_ITEMS)
            var charBudget = 0
            while (idx < items.size && chunkIndices.size < GOOGLE_BATCH_MAX_ITEMS) {
                val p = ArscTranslationGuard.protect(items[idx])
                if (chunkIndices.isNotEmpty() && charBudget + p.masked.length > GOOGLE_BATCH_MAX_CHARS) {
                    break
                }
                chunkProtected.add(p)
                chunkIndices.add(idx)
                charBudget += p.masked.length + SPLIT_MARKER.length + 2
                idx++
            }

            if (chunkIndices.size == 1) {
                val singleIdx = chunkIndices[0]
                out[singleIdx] = translateGoogleSingle(chunkProtected[0], config)
                onProgress?.invoke(idx, items.size)
                continue
            }

            val joined = chunkProtected.joinToString("\n$SPLIT_MARKER\n") { it.masked }
            val rawJoined = runCatching { callGoogleGtx(joined, config.sourceLang, config.targetLang) }.getOrNull()
            val parts = rawJoined?.let { splitGoogleJoined(it) }
            if (parts != null && parts.size == chunkIndices.size) {
                for (k in chunkIndices.indices) {
                    val restored = ArscTranslationGuard.restore(parts[k].trim(), chunkProtected[k])
                    out[chunkIndices[k]] = restored
                }
            } else {
                // Batch delimiter was altered by translation output; fall back to safe single-item calls.
                for (k in chunkIndices.indices) {
                    currentCoroutineContext().ensureActive()
                    out[chunkIndices[k]] = translateGoogleSingle(chunkProtected[k], config)
                }
            }
            onProgress?.invoke(idx, items.size)
        }
    }

    private fun splitGoogleJoined(raw: String): List<String> =
        raw.split(Regex("""\n?\s*\[\[\s*OM_?SPLIT\s*\]\]\s*\n?""", RegexOption.IGNORE_CASE))

    private fun translateGoogleSingle(protected: ArscTranslationGuard.ProtectedText, config: Config): String? {
        if (protected.masked.isBlank()) return protected.tokens.joinToString("")
        val translated = runCatching {
            callGoogleGtx(protected.masked, config.sourceLang, config.targetLang)
        }.getOrNull() ?: return null
        return ArscTranslationGuard.restore(translated, protected)
    }

    private fun translateSingle(text: String, config: Config): String? {
        val protected = ArscTranslationGuard.protect(text)
        if (protected.masked.isBlank()) return text
        val translated = runCatching {
            when (config.engine) {
                Engine.GOOGLE_GTX -> callGoogleGtx(protected.masked, config.sourceLang, config.targetLang)
                Engine.MYMEMORY -> callMyMemory(protected.masked, config.sourceLang, config.targetLang)
                Engine.LIBRE_TRANSLATE -> callLibreTranslate(
                    protected.masked,
                    config.sourceLang,
                    config.targetLang,
                    config.customEndpoint,
                    config.apiKey
                )
            }
        }.getOrNull() ?: return null
        return ArscTranslationGuard.restore(translated, protected)
    }

    @Throws(IOException::class)
    private fun callGoogleGtx(query: String, sourceLang: String, targetLang: String): String {
        val sl = URLEncoder.encode(sourceLang.ifBlank { "auto" }, "UTF-8")
        val tl = URLEncoder.encode(targetLang, "UTF-8")
        val q = URLEncoder.encode(query, "UTF-8")
        val url = URL("https://translate.googleapis.com/translate_a/single?client=gtx&sl=$sl&tl=$tl&dt=t&q=$q")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            requestMethod = "GET"
            setRequestProperty("User-Agent", "Mozilla/5.0")
        }
        try {
            val code = conn.responseCode
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.use { it.readBytes().toString(StandardCharsets.UTF_8) }
                ?: throw IOException("Empty response (HTTP $code)")
            if (code !in 200..299) throw IOException("HTTP $code: $body")
            val outer = JSONArray(body)
            val segments = outer.getJSONArray(0)
            val sb = StringBuilder()
            for (i in 0 until segments.length()) {
                val seg = segments.optJSONArray(i) ?: continue
                if (!seg.isNull(0)) {
                    sb.append(seg.optString(0, ""))
                }
            }
            return sb.toString()
        } finally {
            conn.disconnect()
        }
    }

    @Throws(IOException::class)
    private fun callMyMemory(query: String, sourceLang: String, targetLang: String): String {
        val effectiveSrc = if (sourceLang.isBlank() || sourceLang.equals("auto", true)) "en" else sourceLang
        val pair = URLEncoder.encode("$effectiveSrc|$targetLang", "UTF-8")
        val q = URLEncoder.encode(query, "UTF-8")
        val url = URL("https://api.mymemory.translated.net/get?q=$q&langpair=$pair")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            requestMethod = "GET"
        }
        try {
            val code = conn.responseCode
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.use { it.readBytes().toString(StandardCharsets.UTF_8) }
                ?: throw IOException("Empty response (HTTP $code)")
            if (code !in 200..299) throw IOException("HTTP $code")
            val root = JSONObject(body)
            val data = root.optJSONObject("responseData") ?: throw IOException("Invalid MyMemory payload")
            val text = data.optString("translatedText", "")
            if (text.isEmpty()) throw IOException("Empty MyMemory result")
            return text
        } finally {
            conn.disconnect()
        }
    }

    @Throws(IOException::class)
    private fun callLibreTranslate(
        query: String,
        sourceLang: String,
        targetLang: String,
        endpoint: String,
        apiKey: String
    ): String {
        val base = endpoint.trim().trimEnd('/').ifEmpty { "https://libretranslate.com" }
        val url = URL(if (base.endsWith("/translate")) base else "$base/translate")
        val payload = JSONObject().apply {
            put("q", query)
            put("source", sourceLang.ifBlank { "auto" })
            put("target", targetLang)
            put("format", "text")
            if (apiKey.isNotBlank()) put("api_key", apiKey.trim())
        }
        val conn = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        }
        try {
            conn.outputStream.use { it.write(payload.toString().toByteArray(StandardCharsets.UTF_8)) }
            val code = conn.responseCode
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.use { it.readBytes().toString(StandardCharsets.UTF_8) }
                ?: throw IOException("Empty response (HTTP $code)")
            if (code !in 200..299) throw IOException("HTTP $code: $body")
            return JSONObject(body).getString("translatedText")
        } finally {
            conn.disconnect()
        }
    }
}
