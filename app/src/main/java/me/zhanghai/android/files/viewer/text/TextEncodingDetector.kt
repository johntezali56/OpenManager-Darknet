/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.text

import android.os.Build
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets

/**
 * The encoding a text file opens with (3.5.9, Telegram, Valknut_077: a Russian .txt in
 * Windows-1251 opened as UTF-8 showed only "�", where MT Manager shows the text). In order:
 * a byte order mark, UTF-16 without a mark, valid UTF-8 (plain ASCII too), then ICU's detector
 * (Android 7+) for the legacy code pages, else a Cyrillic guess (Windows-1251, KOI8-R, CP866).
 * Binary bytes, or anything unsure, stay UTF-8 as before.
 */
internal object TextEncodingDetector {
    private const val SAMPLE_SIZE = 256 * 1024
    private const val MIN_ICU_CONFIDENCE = 25

    fun detect(bytes: ByteArray, useIcu: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N): Charset {
        bom(bytes)?.let { return it }
        val size = minOf(bytes.size, SAMPLE_SIZE)
        if (size == 0) return StandardCharsets.UTF_8
        // Before UTF-8: ASCII in UTF-16 is valid UTF-8 too (a NUL in every other byte).
        utf16WithoutBom(bytes, size)?.let { return it }
        if (looksUtf8(bytes, size, truncated = size < bytes.size)) return StandardCharsets.UTF_8
        // NUL bytes that are not UTF-16: a binary file, shown as before.
        for (i in 0 until size) if (bytes[i] == 0.toByte()) return StandardCharsets.UTF_8
        if (useIcu) {
            runCatching { icu(bytes, size) }.getOrNull()?.let { return it }
        }
        return cyrillic(bytes, size) ?: StandardCharsets.UTF_8
    }

    private fun bom(b: ByteArray): Charset? {
        fun at(i: Int) = if (i < b.size) b[i].toInt() and 0xFF else -1
        return when {
            at(0) == 0xEF && at(1) == 0xBB && at(2) == 0xBF -> StandardCharsets.UTF_8
            at(0) == 0xFF && at(1) == 0xFE && at(2) == 0 && at(3) == 0 -> charsetOrNull("UTF-32LE")
            at(0) == 0 && at(1) == 0 && at(2) == 0xFE && at(3) == 0xFF -> charsetOrNull("UTF-32BE")
            at(0) == 0xFF && at(1) == 0xFE -> StandardCharsets.UTF_16LE
            at(0) == 0xFE && at(1) == 0xFF -> StandardCharsets.UTF_16BE
            else -> null
        }
    }

    /**
     * Valid UTF-8, or UTF-8 with a stray bad byte or two (a file edited with mixed tools): at most
     * one bad byte per 50 good multi-byte characters. A sequence cut by the sample's end is fine.
     */
    internal fun looksUtf8(b: ByteArray, size: Int, truncated: Boolean): Boolean {
        var i = 0
        var good = 0
        var bad = 0
        while (i < size) {
            val c = b[i].toInt() and 0xFF
            if (c < 0x80) {
                i++
                continue
            }
            val length = when {
                c in 0xC2..0xDF -> 2
                c in 0xE0..0xEF -> 3
                c in 0xF0..0xF4 -> 4
                else -> 0
            }
            if (length == 0) {
                bad++
                i++
                continue
            }
            if (i + length > size) {
                if (!truncated) bad++
                break
            }
            var ok = true
            for (k in 1 until length) {
                if ((b[i + k].toInt() and 0xC0) != 0x80) {
                    ok = false
                    break
                }
            }
            if (ok) {
                good++
                i += length
            } else {
                bad++
                i++
            }
        }
        return bad == 0 || (good > 0 && bad * 50 <= good)
    }

    /** Mostly ASCII text in UTF-16: a NUL in every other byte, on the same side. */
    private fun utf16WithoutBom(b: ByteArray, size: Int): Charset? {
        if (size < 8) return null
        var evenZeros = 0
        var oddZeros = 0
        for (i in 0 until size - 1 step 2) {
            if (b[i] == 0.toByte()) evenZeros++
            if (b[i + 1] == 0.toByte()) oddZeros++
        }
        val pairs = size / 2
        return when {
            oddZeros * 10 >= pairs * 7 && evenZeros * 10 <= pairs -> StandardCharsets.UTF_16LE
            evenZeros * 10 >= pairs * 7 && oddZeros * 10 <= pairs -> StandardCharsets.UTF_16BE
            else -> null
        }
    }

    private fun icu(b: ByteArray, size: Int): Charset? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return null
        val detector = android.icu.text.CharsetDetector()
        detector.setText(if (size == b.size) b else b.copyOf(size))
        for (match in detector.detectAll() ?: return null) {
            if (match.confidence < MIN_ICU_CONFIDENCE) break
            val name = match.name ?: continue
            if (name.equals("UTF-8", true)) return StandardCharsets.UTF_8
            // ISO-8859-1 by ICU is Windows-1252 in practice (and its superset: “ ” – € …).
            val charset = charsetOrNull(if (name.equals("ISO-8859-1", true)) "windows-1252" else name)
                ?: continue
            // A Russian file in a Latin code page is the old bug again: let the Cyrillic guess
            // overrule ICU when it is sure.
            cyrillic(b, size)?.let { if (!isCyrillic(charset)) return it }
            return charset
        }
        return null
    }

    private fun isCyrillic(charset: Charset): Boolean =
        charset.name().let {
            it.equals("windows-1251", true) || it.equals("KOI8-R", true) || it.equals("KOI8-U", true) ||
                it.equals("IBM866", true) || it.equals("ISO-8859-5", true)
        }

    /**
     * Russian text in one of the three usual code pages, told apart by its lowercase letters: they
     * are most of any running text, and each code page puts them elsewhere. Null when no code
     * page reads most of the high bytes as lowercase Cyrillic, or when they are few next to the
     * ASCII letters.
     */
    internal fun cyrillic(b: ByteArray, size: Int): Charset? {
        var high = 0
        var cp1251 = 0
        var koi8 = 0
        var cp866 = 0
        var latin = 0
        for (i in 0 until size) {
            val c = b[i].toInt() and 0xFF
            if (c < 0x80) {
                if (c in 0x41..0x5A || c in 0x61..0x7A) latin++
                continue
            }
            high++
            if (c >= 0xE0 || c == 0xB8) cp1251++
            if (c in 0xC0..0xDF || c == 0xA3) koi8++
            if (c in 0xA0..0xAF || c in 0xE0..0xEF || c == 0xF1) cp866++
        }
        // Accented Latin (é, à, ü in Windows-1252) sits where Cyrillic lowercase does, but it is a
        // few letters among many ASCII ones; Russian text is mostly high bytes.
        if (high < 4 || high * 2 < latin) return null
        val best = maxOf(cp1251, koi8, cp866)
        if (best * 10 < high * 6) return null
        return when (best) {
            cp1251 -> charsetOrNull("windows-1251")
            koi8 -> charsetOrNull("KOI8-R")
            else -> charsetOrNull("IBM866")
        }
    }

    private fun charsetOrNull(name: String): Charset? =
        try {
            if (Charset.isSupported(name)) Charset.forName(name) else null
        } catch (_: Exception) {
            null
        }
}
