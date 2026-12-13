/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets

/**
 * 3.5.9 (Telegram, Valknut_077): a Russian .txt in Windows-1251 opened as "�" in every line. The
 * editor now opens a file in its own encoding; plain UTF-8 and binary files open as before.
 */
class TextEncodingDetectorTest {
    private val russian = """
        Анекдоты. Часть 1.

        ***********

        - Доктор, меня мучает бессонница!
        - Примите слабительное.
        - И я от него усну?
        - Нет, но по крайней мере вам будет чем заняться.

        - Татьяна Ивановна, а ваш Коля ругался матом!
        - Не знаю, милочка, что с ним и делать?! Сорок лет мужику - а ведёт себя как ребёнок.
    """.trimIndent().replace("\n", "\r\n")

    private fun detect(bytes: ByteArray): Charset = TextEncodingDetector.detect(bytes)

    @Test
    fun theReportedFileOpensAsWindows1251() {
        // The first bytes of the file from the report.
        val head = byteArrayOf(
            0xC0, 0xED, 0xE5, 0xEA, 0xE4, 0xEE, 0xF2, 0xFB, 0x2E, 0x20, 0xD7, 0xE0, 0xF1, 0xF2, 0xFC, 0x20, 0x31, 0x2E
        ).map { it.toByte() }.toByteArray()
        assertEquals("windows-1251", detect(head).name())
        assertEquals("Анекдоты. Часть 1.", String(head, detect(head)))
        val bytes = russian.toByteArray(Charset.forName("windows-1251"))
        assertEquals("windows-1251", detect(bytes).name())
        val (text, crlf) = TextEditorViewModel.decodeNormalizingLineEndings(bytes, detect(bytes))
        assertEquals(russian.replace("\r\n", "\n"), text)
        assertTrue(crlf)
    }

    @Test
    fun theOtherRussianCodePages() {
        assertEquals("KOI8-R", detect(russian.toByteArray(Charset.forName("KOI8-R"))).name())
        assertEquals("IBM866", detect(russian.toByteArray(Charset.forName("IBM866"))).name())
        // Russian comments in code: still mostly Cyrillic letters.
        val code = "// комментарий по-русски\nval x = foo(bar) // ещё один комментарий\n"
        assertEquals("windows-1251", detect(code.toByteArray(Charset.forName("windows-1251"))).name())
    }

    @Test
    fun utf8AndMarksStayAsTheyWere() {
        assertEquals(StandardCharsets.UTF_8, detect(russian.toByteArray(StandardCharsets.UTF_8)))
        assertEquals(StandardCharsets.UTF_8, detect("plain ASCII".toByteArray()))
        assertEquals(StandardCharsets.UTF_8, detect(ByteArray(0)))
        assertEquals(StandardCharsets.UTF_8, detect(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "x".toByteArray()))
        assertEquals(StandardCharsets.UTF_16LE, detect(byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "hi".toByteArray(StandardCharsets.UTF_16LE)))
        assertEquals(StandardCharsets.UTF_16BE, detect(byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + "hi".toByteArray(StandardCharsets.UTF_16BE)))
        // UTF-16 without a mark (Windows tools).
        assertEquals(StandardCharsets.UTF_16LE, detect("Hello, world".toByteArray(StandardCharsets.UTF_16LE)))
        // UTF-8 cut in the middle of a letter by the sample's end is still UTF-8.
        val long = ("a" + "я".repeat(200_000)).toByteArray(StandardCharsets.UTF_8)
        assertEquals(StandardCharsets.UTF_8, detect(long))
    }

    @Test
    fun chineseInGb18030() {
        val chinese = "这是一个用于测试的中文文本文件，里面有很多汉字。我们希望编辑器能够正确地显示它们。"
        assertEquals("GB18030", detect(chinese.toByteArray(Charset.forName("GB18030"))).name())
        // And Russian is not taken for Chinese.
        assertEquals("windows-1251", detect(russian.toByteArray(Charset.forName("windows-1251"))).name())
    }

    @Test
    fun westernTextAndBinary() {
        val french = "Le cœur a ses raisons que la raison ne connaît point. Où est la bibliothèque? Déjà vu, très élégant."
        assertEquals("windows-1252", detect(french.toByteArray(Charset.forName("windows-1252"))).name())
        val binary = ByteArray(4096) { (it * 31 + 7).toByte() }
        assertEquals(StandardCharsets.UTF_8, detect(binary))
    }

    @Test
    fun theEditorDetectsOnceAndKeepsAChoice() {
        val main = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")
        val viewModel = File(main, "java/me/zhanghai/android/files/viewer/text/TextEditorViewModel.kt").readText()
        assertTrue(viewModel.contains("TextEncodingDetector.detect(data)"))
        assertTrue(viewModel.contains("if (!isEncodingDetected)"))
    }
}
