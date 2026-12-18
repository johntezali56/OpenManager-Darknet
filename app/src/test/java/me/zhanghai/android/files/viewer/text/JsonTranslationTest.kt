/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.text

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class JsonTranslationTest {

    private val text = """
        {
          "app": {"title": "Files", "count": 3, "ok": true},
          "menu" : [ "Open", "Save \"as\"", null ],
          "path": "a\/b \u00e9",
          "multi": "line1\nline2",
        }
    """.trimIndent()

    @Test
    fun keysAndValues() {
        val entries = JsonTranslation.scan(text)
        assertEquals(
            listOf("app.title", "menu[0]", "menu[1]", "path", "multi"),
            entries.map { it.key }
        )
        assertEquals(listOf("Files", "Open", "Save \"as\"", "a/b é", "line1\nline2"), entries.map { it.value })
        // Each token is the quoted text in the file.
        assertEquals("\"Save \\\"as\\\"\"", text.substring(entries[2].start, entries[2].end))
    }

    @Test
    fun onlyEditedValuesChangeTheText() {
        val entries = JsonTranslation.scan(text)
        val out = JsonTranslation.apply(text, entries, mapOf(0 to "Archivos", 2 to "Guardar \"como\"\n", 3 to "a/b é"))
        // Same layout, the untouched escaped value stays as it was written.
        assertEquals(
            text.replace("\"Files\"", "\"Archivos\"").replace("\"Save \\\"as\\\"\"", "\"Guardar \\\"como\\\"\\n\""),
            out
        )
        val again = JsonTranslation.scan(out)
        assertEquals("Guardar \"como\"\n", again[2].value)
        assertEquals("a/b é", again[3].value)
    }

    @Test
    fun controlCharactersAreEscaped() {
        assertEquals("\"a\\tb\\u0001\"", JsonTranslation.encode("a\tb\u0001"))
        assertEquals("x\u0001y", JSONObject("{\"k\":${JsonTranslation.encode("x\u0001y")}}").getString("k"))
    }

    @Test
    fun invalidJsonIsRefused() {
        assertThrows(JsonTranslation.ParseException::class.java) { JsonTranslation.scan("{\"a\": }") }
        assertThrows(JsonTranslation.ParseException::class.java) { JsonTranslation.scan("{\"a\": \"x}") }
        assertThrows(JsonTranslation.ParseException::class.java) { JsonTranslation.scan("{\"a\": 1} x") }
    }

    @Test
    fun theTargetLanguageComesFromTheFileName() {
        assertEquals("vi", JsonTranslation.targetLangFromFileName("vi.json"))
        assertEquals("vi", JsonTranslation.targetLangFromFileName("vi-VN.json"))
        assertEquals("zh-CN", JsonTranslation.targetLangFromFileName("zh_CN.json"))
        assertEquals("zh-TW", JsonTranslation.targetLangFromFileName("zh-rTW.json"))
        assertEquals("pt", JsonTranslation.targetLangFromFileName("pt_BR.json"))
        assertEquals("id", JsonTranslation.targetLangFromFileName("in.json"))
        assertEquals(null, JsonTranslation.targetLangFromFileName("strings.json"))
        assertEquals(null, JsonTranslation.targetLangFromFileName("config.json"))
    }
}
