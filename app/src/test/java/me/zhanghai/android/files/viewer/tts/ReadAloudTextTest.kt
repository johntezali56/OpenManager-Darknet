/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reading documents aloud: paragraphs and pieces for the speech engine (ag14378883133075338, a868). */
class ReadAloudTextTest {

    @Test
    fun paragraphsSplitOnBlankLinesAndJoinTheirLines() {
        val text = "Джек Лондон\nСЕРДЦА ТРЕХ\n\n  \nСтраницы биографии\r\n\r\nДжек Лондон — знаковая фигура\nамериканской и мировой литературы."
        assertEquals(
            listOf(
                "Джек Лондон СЕРДЦА ТРЕХ",
                "Страницы биографии",
                "Джек Лондон — знаковая фигура американской и мировой литературы."
            ),
            ReadAloudText.paragraphs(text)
        )
    }

    @Test
    fun paragraphsDropEmptyAndDecorativeBlocks() {
        assertEquals(
            listOf("Capítulo 1", "Había una vez…"),
            ReadAloudText.paragraphs("\n\n***\n\nCapítulo 1\n\n — \n\nHabía una vez…\n\n\n")
        )
        assertTrue(ReadAloudText.paragraphs("   \n\n\t").isEmpty())
    }

    @Test
    fun hyphenatedLineBreaksJoinTheWord() {
        assertEquals("Напечатав свой первый рассказ", ReadAloudText.joinLines("Напечатав свой пер-\nвый рассказ"))
        assertEquals("an example here", ReadAloudText.joinLines("an exam-\nple here"))
        // A dash before a capital or a number stays.
        assertEquals("Wi- Fi", ReadAloudText.joinLines("Wi-\nFi"))
        assertEquals("1914 — 1918", ReadAloudText.joinLines("1914 —\n1918"))
    }

    @Test
    fun cjkLinesJoinWithoutSpaces() {
        assertEquals("我们今天去公园散步。", ReadAloudText.joinLines("我们今天去\n公园散步。"))
        assertEquals("東京は 2024 年", ReadAloudText.joinLines("東京は\n2024 年"))
    }

    @Test
    fun shortParagraphIsOneChunk() {
        assertEquals(listOf("Hola, mundo."), ReadAloudText.chunks("  Hola,   mundo. "))
        assertTrue(ReadAloudText.chunks("   ").isEmpty())
    }

    @Test
    fun chunksKeepWholeSentences() {
        val text = "First sentence here. Second one is a bit longer! Third? Fourth sentence ends it."
        val chunks = ReadAloudText.chunks(text, 40)
        assertEquals(
            listOf("First sentence here.", "Second one is a bit longer! Third?", "Fourth sentence ends it."),
            chunks
        )
        assertEquals(text, chunks.joinToString(" "))
    }

    @Test
    fun russianSentencesWithQuotesAndEllipsis() {
        val text = "Он сказал: «Пойдём!» Она молчала… Потом спросила: «Куда?» И они ушли."
        val sentences = ReadAloudText.sentences(text)
        assertEquals(
            listOf("Он сказал: «Пойдём!» ", "Она молчала… ", "Потом спросила: «Куда?» ", "И они ушли."),
            sentences
        )
        ReadAloudText.chunks(text, 30).forEach { assertTrue(it, it.length <= 30) }
    }

    @Test
    fun spanishInvertedMarksAndNumbersDoNotSplit() {
        val text = "¿Cuánto cuesta? Cuesta 3.5 euros. ¡Qué barato!"
        assertEquals(
            listOf("¿Cuánto cuesta? ", "Cuesta 3.5 euros. ", "¡Qué barato!"),
            ReadAloudText.sentences(text)
        )
    }

    @Test
    fun cjkSentencesSplitWithoutSpaces() {
        val text = "今天天气很好。我们去公园吧！你觉得怎么样？好的。"
        assertEquals(listOf("今天天气很好。", "我们去公园吧！", "你觉得怎么样？", "好的。"), ReadAloudText.sentences(text))
        val chunks = ReadAloudText.chunks(text, 14)
        assertEquals(listOf("今天天气很好。我们去公园吧！", "你觉得怎么样？好的。"), chunks)
        assertEquals(text, chunks.joinToString(""))
    }

    @Test
    fun longSentenceSplitsAtCommasThenSpaces() {
        val clause = "una frase con muchas palabras"
        val text = List(6) { clause }.joinToString(", ") + "."
        val chunks = ReadAloudText.chunks(text, 70)
        chunks.forEach { assertTrue(it, it.length <= 70) }
        assertTrue(chunks.dropLast(1).all { it.endsWith(",") })
        assertEquals(text, chunks.joinToString(" "))

        val noCommas = List(40) { "palabra" }.joinToString(" ")
        val pieces = ReadAloudText.chunks(noCommas, 50)
        pieces.forEach { assertTrue(it.length <= 50) }
        assertFalse(pieces.any { it.startsWith(" ") || it.endsWith(" ") })
        assertEquals(noCommas, pieces.joinToString(" "))
    }

    @Test
    fun textWithoutBreaksIsCutHardButKeepsSurrogatePairs() {
        val cjk = "很".repeat(25)
        val pieces = ReadAloudText.chunks(cjk, 10)
        assertEquals(listOf("很".repeat(10), "很".repeat(10), "很".repeat(5)), pieces)

        val emoji = "😀".repeat(6) // 12 chars, 6 code points
        val emojiPieces = ReadAloudText.chunks(emoji, 5)
        emojiPieces.forEach { piece ->
            assertFalse(Character.isHighSurrogate(piece.last()))
            assertFalse(Character.isLowSurrogate(piece.first()))
        }
        assertEquals(emoji, emojiPieces.joinToString(""))
    }

    @Test
    fun languageFollowsTheScript() {
        assertEquals("ru", ReadAloudText.languageTag("Джек Лондон — знаковая фигура (XIX век)"))
        assertEquals("zh", ReadAloudText.languageTag("今天天气很好"))
        assertEquals("ja", ReadAloudText.languageTag("東京はとても大きい都市です"))
        assertEquals("ko", ReadAloudText.languageTag("안녕하세요"))
        assertNull(ReadAloudText.languageTag("Había una vez un niño"))
        assertNull(ReadAloudText.languageTag("Once upon a time"))
        assertNull(ReadAloudText.languageTag("12345 !!!"))
        // Mostly English with a Russian word stays with the engine's language.
        assertNull(ReadAloudText.languageTag("The word привет means hello in Russian"))
    }
}
