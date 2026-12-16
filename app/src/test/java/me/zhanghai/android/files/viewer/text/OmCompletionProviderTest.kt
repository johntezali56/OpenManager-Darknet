/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** MT-style suggestions while typing XML and Smali (ag14379030653050290, a875). */
class OmCompletionProviderTest {

    private fun xml(text: String) = OmCompletionProvider.suggest(text, SyntaxLanguage.XML)
    private fun smali(text: String) = OmCompletionProvider.suggest(text, SyntaxLanguage.SMALI)
    private fun labels(list: List<OmCompletionProvider.Suggestion>) = list.map { it.label }

    @Test
    fun booleanValuesInsideQuotes() {
        val s = xml("<application\n    android:debuggable=\"")
        assertEquals(listOf("true", "false"), labels(s))
        assertTrue(s.all { it.prefixLength == 0 })
        // A started value filters and replaces what was typed.
        val t = xml("<application android:allowBackup=\"t")
        assertEquals(listOf("true"), labels(t))
        assertEquals(1, t.single().prefixLength)
        assertEquals("true", t.single().commit)
    }

    @Test
    fun everyBooleanAttributeOfTheBriefOffersTrueFalse() {
        for (attr in listOf(
            "debuggable", "allowBackup", "exported", "enabled", "usesCleartextTraffic",
            "requestLegacyExternalStorage", "enableOnBackInvokedCallback", "grantUriPermissions"
        )) {
            assertEquals(attr, listOf("true", "false"), labels(xml("<activity android:$attr=\"")))
        }
    }

    @Test
    fun enumValues() {
        assertEquals(
            listOf("standard", "singleTop", "singleTask", "singleInstance", "singleInstancePerTask"),
            labels(xml("<activity android:launchMode=\""))
        )
        assertEquals(listOf("singleTop", "singleTask", "singleInstance", "singleInstancePerTask"),
            labels(xml("<activity android:launchMode=\"single")))
        val orientation = labels(xml("<activity android:screenOrientation=\""))
        assertTrue(orientation.containsAll(listOf("unspecified", "portrait", "landscape", "sensor", "fullSensor", "user")))
        assertEquals(listOf("normal", "dangerous", "signature", "signatureOrSystem"),
            labels(xml("<permission android:protectionLevel=\"")))
        // Flags joined by '|': the last one is completed.
        val flags = xml("<activity android:configChanges=\"orientation|scr")
        assertEquals(listOf("screenSize", "screenLayout"), labels(flags))
        assertTrue(flags.all { it.prefixLength == 3 })
    }

    @Test
    fun permissionsInsideUsesPermissionName() {
        val all = labels(xml("<uses-permission android:name=\""))
        for (p in listOf("INTERNET", "ACCESS_NETWORK_STATE", "READ_EXTERNAL_STORAGE", "WRITE_EXTERNAL_STORAGE",
            "POST_NOTIFICATIONS", "FOREGROUND_SERVICE", "WAKE_LOCK")) {
            assertTrue(p, "android.permission.$p" in all)
        }
        // Typed by its short name or in full.
        val short = xml("<uses-permission android:name=\"INT")
        assertEquals(listOf("android.permission.INTERNET"), labels(short))
        assertEquals(3, short.single().prefixLength)
        val full = xml("<uses-permission android:name=\"android.permission.WAKE")
        assertEquals(listOf("android.permission.WAKE_LOCK"), labels(full))
        assertEquals("android.permission.WAKE".length, full.single().prefixLength)
        // android:name of an activity is a class name: no permissions there.
        assertTrue(xml("<activity android:name=\"").isEmpty())
    }

    @Test
    fun attributesAfterSpaceInTag() {
        val s = labels(xml("<application a"))
        assertEquals("android:", s.first())
        assertTrue("android:allowBackup" in s)
        assertTrue("android:absListViewStyle" in s)
        val deb = xml("<application android:deb")
        assertEquals(listOf("android:debuggable"), labels(deb))
        assertEquals("android:deb".length, deb.single().prefixLength)
        // By the local name too.
        assertEquals(listOf("android:usesCleartextTraffic"), labels(xml("<application usesC")))
        // Every attribute named by the brief is known.
        for (a in listOf("debuggable", "allowBackup", "exported", "enabled", "name", "label", "icon", "roundIcon",
            "theme", "permission", "protectionLevel", "usesCleartextTraffic", "requestLegacyExternalStorage",
            "enableOnBackInvokedCallback", "launchMode", "screenOrientation", "configChanges", "authorities",
            "grantUriPermissions", "process", "value", "resource", "versionCode", "versionName",
            "minSdkVersion", "targetSdkVersion")) {
            assertTrue(a, a in OmCompletionProvider.ANDROID_ATTRIBUTES)
        }
    }

    @Test
    fun attributesOnFollowingLinesOfATag() {
        val text = "<manifest>\n    <activity\n        android:name=\".Main\"\n        android:exp"
        assertEquals(listOf("android:exported"), labels(xml(text)))
        // The value of an attribute on its own line, still inside the tag opened above.
        assertEquals(listOf("true", "false"), labels(xml("<receiver\n    android:name=\".R\"\n    android:enabled=\"")))
    }

    @Test
    fun tagsAfterLessThan() {
        val all = labels(xml("<manifest>\n    <"))
        for (t in listOf("application", "activity", "service", "receiver", "provider", "uses-permission",
            "uses-feature", "intent-filter", "action", "category", "data", "meta-data", "queries", "package")) {
            assertTrue(t, t in all)
        }
        assertEquals(listOf("uses-permission", "uses-permission-sdk-23", "uses-feature", "uses-sdk", "uses-library"),
            labels(xml("<us")))
        assertEquals(2, xml("<us").first().prefixLength)
    }

    @Test
    fun nothingOutsideTagsOrInComments() {
        assertTrue(xml("<application>\n    some text").isEmpty())
        assertTrue(xml("<?xml version=\"1.0\" encoding=\"").isEmpty())
        assertTrue(xml("<!-- an android:debu").isEmpty())
        assertTrue(xml("</appl").isEmpty())
        assertTrue(xml("<activity android:exported=\"true\" ").isEmpty())
        // The exact word typed is not offered again.
        assertFalse("android:exported" in labels(xml("<activity android:exported")))
    }

    @Test
    fun smaliDirectives() {
        val s = labels(smali(".m"))
        assertEquals(listOf(".method"), s)
        val end = labels(smali("    .end"))
        assertTrue(end.containsAll(listOf(".end method", ".end annotation", ".end field")))
        for (d in listOf(".class", ".super", ".implements", ".source", ".field", ".method", ".end method",
            ".registers", ".locals", ".param", ".annotation", ".end annotation", ".line", ".prologue")) {
            assertTrue(d, d in OmCompletionProvider.SMALI_DIRECTIVES)
        }
    }

    @Test
    fun smaliOpcodes() {
        val inv = smali("    invoke-")
        assertEquals(
            listOf("invoke-virtual", "invoke-static", "invoke-direct", "invoke-interface", "invoke-super"),
            labels(inv).take(5)
        )
        assertTrue(inv.all { it.prefixLength == "invoke-".length && it.detail == "opcode" })
        assertEquals(listOf("const/4", "const/16", "const/high16"), labels(smali("    const/")))
        assertTrue("return-void" in labels(smali("    ret")))
        for (op in listOf("const-string", "const/4", "const/16", "invoke-virtual", "invoke-static", "invoke-direct",
            "invoke-interface", "invoke-super", "return-void", "return-object", "return", "move-result-object",
            "move-result", "if-eqz", "if-nez", "goto", "new-instance", "sget-object", "iput-object", "iget-object")) {
            assertTrue(op, op in OmCompletionProvider.SMALI_OPCODES)
        }
    }

    @Test
    fun smaliOnlyFirstWordOfLine() {
        // Registers and types after the instruction are not opcodes.
        assertTrue(smali("    const-string v0, \"x\"").isEmpty())
        assertTrue(smali("    invoke-virtual {p0}, Lcom/a/B;->go").isEmpty())
        assertTrue(smali("    ").isEmpty())
        assertTrue(smali("").isEmpty())
    }

    @Test
    fun otherLanguagesAndLimits() {
        assertTrue(OmCompletionProvider.suggest("<activity android:exported=\"", SyntaxLanguage.HTML).isEmpty())
        assertTrue(OmCompletionProvider.suggest("ret", SyntaxLanguage.PLAIN_TEXT).isEmpty())
        assertFalse(OmCompletionProvider.supports(SyntaxLanguage.JAVASCRIPT))
        assertTrue(OmCompletionProvider.supports(SyntaxLanguage.XML))
        assertTrue(OmCompletionProvider.supports(SyntaxLanguage.SMALI))
        assertTrue(xml("<application android:").size <= OmCompletionProvider.MAX_SUGGESTIONS)
    }

    @Test
    fun quickOnLongContext() {
        // A long tag context is cut to MAX_CONTEXT_CHARS: suggestions stay instant.
        val long = "<application " + "android:label=\"x\" ".repeat(2_000) + "android:deb"
        val started = System.nanoTime()
        repeat(200) { xml(long) }
        val ms = (System.nanoTime() - started) / 1_000_000
        assertTrue("took $ms ms", ms < 3_000)
    }
}
