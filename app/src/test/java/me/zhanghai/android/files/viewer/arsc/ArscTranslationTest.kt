/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.arsc

import com.reandroid.arsc.chunk.TableBlock
import com.reandroid.arsc.value.ValueType
import me.zhanghai.android.files.viewer.arsc.ArscTranslationDictionary.DictionaryMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class ArscTranslationTest {

    private fun buildSampleArscBytes(): ByteArray {
        val tb = TableBlock()
        val pkg = tb.getOrCreatePackage(0x7f, "com.example.arsc")
        val e1 = pkg.getOrCreate("", "string", "app_name")
        e1.setValueAsString("OpenManager")
        val e2 = pkg.getOrCreate("", "string", "greeting")
        e2.setValueAsString("Hello %1\$s (%2\$d)")
        val e3 = pkg.getOrCreate("", "string", "server_url")
        e3.setValueAsString("https://example.org/api")
        val eAlias = pkg.getOrCreate("", "string", "alias_name")
        eAlias.setValueAsReference(e1.resourceId)

        val e1Es = pkg.getOrCreate("-es", "string", "app_name")
        e1Es.setValueAsString("Gestor Abierto")
        tb.refresh()
        return tb.getBytes()
    }

    @Test
    fun dictionaryMtTextRoundTripEscapesAndModes() {
        val pairs = linkedMapOf(
            "Hello=World\nLine2" to "Привет=Мир\\nСтрока2",
            "Path\\Dir\tTab" to "Путь\\Каталог\tТаб"
        )
        val exported = ArscTranslationDictionary.exportMtText(
            entries = pairs,
            mode = DictionaryMode.SOURCE_TO_TARGET,
            sourceLabel = "default",
            targetLabel = "ru"
        )
        assertTrue(exported.contains("# Mode: SOURCE_TO_TARGET"))
        assertTrue(exported.contains("Hello\\=World\\nLine2=Привет\\=Мир\\\\nСтрока2"))

        val parsed = ArscTranslationDictionary.parse("\uFEFF\n# comment\n// ignore\n$exported")
        assertEquals(DictionaryMode.SOURCE_TO_TARGET, parsed.mode)
        assertEquals(2, parsed.totalEntries)
        assertEquals("Привет=Мир\\nСтрока2", parsed.bySource["Hello=World\nLine2"])
        assertEquals("Путь\\Каталог\tТаб", parsed.bySource["Path\\Dir\tTab"])

        val keyExport = ArscTranslationDictionary.exportMtText(
            entries = linkedMapOf("greeting" to "你好 %1\$s"),
            mode = DictionaryMode.KEY_TO_TARGET,
            sourceLabel = "default",
            targetLabel = "zh-rCN"
        )
        val parsedKey = ArscTranslationDictionary.parse(keyExport)
        assertEquals(DictionaryMode.KEY_TO_TARGET, parsedKey.mode)
        assertEquals("你好 %1\$s", parsedKey.byKey["greeting"])
    }

    @Test
    fun dictionaryJsonAndTsvFormats() {
        val structured = ArscTranslationDictionary.exportJson(
            entries = linkedMapOf("Save" to "Guardar", "Cancel" to "Cancelar"),
            mode = DictionaryMode.SOURCE_TO_TARGET,
            sourceLabel = "en",
            targetLabel = "es"
        )
        val parsedStruct = ArscTranslationDictionary.parse(structured)
        assertEquals("Guardar", parsedStruct.bySource["Save"])
        assertEquals("Cancelar", parsedStruct.bySource["Cancel"])

        val flatJson = """{"Open":"Abrir","Close":"Cerrar"}"""
        val parsedFlat = ArscTranslationDictionary.parse(flatJson)
        assertEquals("Abrir", parsedFlat.bySource["Open"])
        assertEquals("Abrir", parsedFlat.byKey["Open"])

        val tsv = "Save\tСохранить\nExit\tВыход"
        val parsedTsv = ArscTranslationDictionary.parse(tsv)
        assertEquals("Сохранить", parsedTsv.bySource["Save"])
        assertEquals("Выход", parsedTsv.bySource["Exit"])

        assertEquals(
            "dict_DemoApp_default_to_zh-rCN.txt",
            ArscTranslationDictionary.suggestFileName("DemoApp.apk", "", "-zh-rCN", "txt")
        )
    }

    @Test
    fun guardPlaceholdersProtectionAndTechnicalHeuristics() {
        val src = "Copy <b>%1\$s</b> (%2\$.2f MB) to {0} — 100%%"
        assertEquals(listOf("%1\$s", "%2\$.2f", "</b>", "<b>", "{0}"), ArscTranslationGuard.extractPlaceholders(src))
        assertFalse(ArscTranslationGuard.hasPlaceholderMismatch(src, "Copiar <b>%1\$s</b> (%2\$.2f MB) en {0}"))
        assertTrue(ArscTranslationGuard.hasPlaceholderMismatch(src, "Copiar %s en {0}"))
        assertFalse(ArscTranslationGuard.hasPlaceholderMismatch(src, ""))

        val prot = ArscTranslationGuard.protect("Saved %1\$s\nOK!")
        assertEquals("Saved OMPH0XOMPH1XOK!", prot.masked)
        assertEquals("Saved %1\$s\nOK!", ArscTranslationGuard.restore(prot.masked, prot))
        val restored = ArscTranslationGuard.restore("Guardado omph 0 xOMPH1X¡Listo!", prot)
        assertEquals("Guardado %1\$s\n¡Listo!", restored)
        assertNull(ArscTranslationGuard.restore("Missing token", prot))

        assertTrue(ArscTranslationGuard.isLikelyNonTranslatable("url", "https://example.org"))
        assertTrue(ArscTranslationGuard.isLikelyNonTranslatable("color", "#FF2196F3"))
        assertTrue(ArscTranslationGuard.isLikelyNonTranslatable("num", "123.45"))
        assertTrue(ArscTranslationGuard.isLikelyNonTranslatable("ph", "%1\$s (%2\$d)"))
        assertTrue(ArscTranslationGuard.isLikelyNonTranslatable("pref_key_dark", "pref_key_dark"))
        assertFalse(ArscTranslationGuard.isLikelyNonTranslatable("app_name", "OpenManager"))
        assertFalse(ArscTranslationGuard.isLikelyNonTranslatable("ok", "Save"))
    }

    @Test
    fun engineLoadsMultiLocaleAddsNewLanguagePreservesDefaultAndDictionaryApplies() {
        val initialBytes = buildSampleArscBytes()
        val session = ArscTranslationEngine.loadSession(initialBytes)

        assertEquals(2, session.locales.size)
        val defLoc = session.locales.first { it.isDefault }
        val esLoc = session.locales.first { !it.isDefault }
        assertEquals("-es", esLoc.qualifiers)
        assertEquals(3, defLoc.stringCount) // alias_name (REFERENCE) excluded
        assertEquals(1, esLoc.stringCount)

        // Create brand-new zh-rCN configuration & verify against default reference
        val zhQual = ArscTranslationEngine.normalizeQualifier("zh-rCN")
        assertEquals("-zh-rCN", zhQual)

        val entries = ArscTranslationEngine.loadEntries(session, 0x7f, zhQual, "")
        assertEquals(listOf("app_name", "greeting", "server_url"), entries.map { it.key })
        assertTrue(entries.none { it.isTranslated(sameAsReference = false) })

        // Edit via dictionary (SOURCE_TO_TARGET) and single entry update
        val dict = ArscTranslationDictionary.parse("OpenManager=开源管理器\nHello %1\$s (%2\$d)=你好 %1\$s (%2\$d)")
        val applyRes = ArscTranslationEngine.applyDictionary(entries, dict, sameAsReference = false, overwriteExisting = false)
        assertEquals(2, applyRes.matched)
        assertEquals("你好 %1\$s (%2\$d)", entries[1].translatedText)
        assertTrue(entries[1].isEdited)

        // Ensure non-overwriting re-apply skips already translated items
        val dict2 = ArscTranslationDictionary.parse("OpenManager=Otro")
        val skipRes = ArscTranslationEngine.applyDictionary(entries, dict2, sameAsReference = false, overwriteExisting = false)
        assertEquals(0, skipRes.matched)
        assertEquals(1, skipRes.skipped)

        // Serialize ARSC with new -zh-rCN config and verify reload via both TableBlock and ArscEngine
        val outBytes = ArscTranslationEngine.applyChangesAndSerialize(session, 0x7f, zhQual, entries)
        val tbReloaded = TableBlock.load(ByteArrayInputStream(outBytes))
        val pkgReloaded = tbReloaded.getPackageBlockById(0x7f)
        val pair = pkgReloaded.getSpecTypePair("string")
        assertEquals("OpenManager", pair.getTypeBlock("").getEntry("app_name").valueAsString)
        assertEquals(ValueType.REFERENCE, pair.getTypeBlock("").getEntry("alias_name").valueType)
        assertEquals("Gestor Abierto", pair.getTypeBlock("-es").getEntry("app_name").valueAsString)
        assertEquals("开源管理器", pair.getTypeBlock("-zh-rCN").getEntry("app_name").valueAsString)
        assertEquals("你好 %1\$s (%2\$d)", pair.getTypeBlock("-zh-rCN").getEntry("greeting").valueAsString)

        // Verify ArscEngine still parses the modified binary cleanly
        val arscModel = ArscEngine.parse(outBytes)
        assertTrue(arscModel.strings.any { it.value == "开源管理器" })

        // Generate dictionary from translated entries
        val generated = ArscTranslationEngine.generateDictionary(
            entries = entries,
            mode = DictionaryMode.SOURCE_TO_TARGET,
            onlyModified = true,
            sameAsReference = false
        )
        assertEquals("开源管理器", generated["OpenManager"])
        assertEquals("你好 %1\$s (%2\$d)", generated["Hello %1\$s (%2\$d)"])
    }

    @Test
    fun onlineTranslatorQualifierMappingMatchesGoogleApi() {
        assertEquals("auto", ArscOnlineTranslator.qualifierToTranslateLang(""))
        assertEquals("zh-CN", ArscOnlineTranslator.qualifierToTranslateLang("-zh-rCN"))
        assertEquals("zh-TW", ArscOnlineTranslator.qualifierToTranslateLang("-zh-rTW"))
        assertEquals("id", ArscOnlineTranslator.qualifierToTranslateLang("-in"))
        assertEquals("he", ArscOnlineTranslator.qualifierToTranslateLang("-iw"))
        assertEquals("es", ArscOnlineTranslator.qualifierToTranslateLang("-es"))
        assertEquals("pt", ArscOnlineTranslator.qualifierToTranslateLang("-pt-rBR"))
    }
}
