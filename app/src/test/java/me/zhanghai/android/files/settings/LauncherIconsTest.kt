/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/** 3.5.8: Settings > Launcher icon switches launcher aliases; it used to change nothing. */
class LauncherIconsTest {

    private val main: File = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")

    private fun aliases(): List<Element> {
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(File(main, "AndroidManifest.xml"))
        val nodes = doc.getElementsByTagName("activity-alias")
        return (0 until nodes.length).map { nodes.item(it) as Element }
    }

    private fun Element.android(name: String) = getAttributeNS("http://schemas.android.com/apk/res/android", name)

    @Test
    fun oldAndUnknownValuesKeepTheDefaultIcon() {
        assertEquals("me.zhanghai.android.files.LauncherDefault", LauncherIcons.aliasFor("0"))
        assertEquals("me.zhanghai.android.files.LauncherDuotone", LauncherIcons.aliasFor(LauncherIcons.DUOTONE))
        for (old in listOf(null, "1", "2", "x")) {
            assertEquals("me.zhanghai.android.files.LauncherDefault", LauncherIcons.aliasFor(old))
        }
    }

    @Test
    fun everyAliasIsInTheManifestAndOnlyTheDefaultStartsEnabled() {
        val byName = aliases().associateBy { it.android("name") }
        for (alias in LauncherIcons.ALIASES.values) {
            val element = byName[alias] ?: error("$alias missing from the manifest")
            assertEquals("me.zhanghai.android.files.filelist.FileListActivity", element.android("targetActivity"))
            assertTrue(alias, element.getElementsByTagName("category").let { c ->
                (0 until c.length).any { (c.item(it) as Element).android("name") == "android.intent.category.LAUNCHER" }
            })
            val enabled = element.android("enabled") != "false"
            assertEquals(alias, alias == LauncherIcons.aliasFor(LauncherIcons.DEFAULT), enabled)
        }
        // The values the setting offers are the ones LauncherIcons knows.
        val prefs = File(main, "res/values/donottranslate_prefs.xml").readText()
        val values = Regex("""<string-array name="pref_entry_values_launcher_icon">(.*?)</string-array>""", RegexOption.DOT_MATCHES_ALL)
            .find(prefs)!!.groupValues[1].let { Regex("<item>(.*?)</item>").findAll(it).map { m -> m.groupValues[1] }.toList() }
        assertEquals(LauncherIcons.ALIASES.keys.toList(), values)
        // FileListActivity itself is no longer a phone launcher entry (two icons otherwise).
        val manifest = File(main, "AndroidManifest.xml").readText()
        val activity = manifest.substringAfter("android:name=\"me.zhanghai.android.files.filelist.FileListActivity\"")
            .substringBefore("</activity>")
        assertTrue(!activity.contains("android.intent.category.LAUNCHER\""))
    }
}
