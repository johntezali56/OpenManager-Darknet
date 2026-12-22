/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** The side bar: one row per tool (the owner did not want a grid of circles), About and Exit
 *  pinned at the bottom so Exit always shows. */
class DrawerLayoutTest {

    private val main = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")
    private val layout = File(main, "res/layout/file_list_activity.xml").readText()
    private val activity =
        File(main, "java/me/zhanghai/android/files/filelist/FileListActivity.kt").readText()

    @Test
    fun toolsAreFullRowsInTheScrollingList() {
        assertFalse("no grid of tiles", layout.contains("<GridLayout"))
        val scroll = layout.substringAfter("@+id/drawerScrollView").substringBefore("@+id/drawerFooter\"")
        for (id in listOf(
            "drawerItemApktool", "drawerItemInstalledApps", "drawerItemRunningApps",
            "drawerItemTextEditor", "drawerItemTerminal", "drawerItemConnections",
            "drawerItemRecycleBin"
        )) {
            val row = scroll.substringAfter("@+id/$id\"").substringBefore("</LinearLayout>")
            assertTrue("$id is a full-width row", row.contains("android:layout_width=\"match_parent\""))
        }
    }

    @Test
    fun aboutAndExitArePinnedBelowTheScrollingList() {
        val scroll = layout.substringAfter("@+id/drawerScrollView").substringBefore("@+id/drawerFooter\"")
        val footer = layout.substringAfter("@+id/drawerFooter\"")
        for (id in listOf("drawerItemAbout", "drawerItemExit")) {
            assertFalse("$id no longer scrolls away", scroll.contains("@+id/$id\""))
            assertTrue("$id is in the pinned footer", footer.contains("@+id/$id\""))
        }
        // The footer, not the list, keeps clear of the navigation bar.
        assertTrue(activity.contains("R.id.drawerFooter)?.updatePadding("))
    }

    /**
     * The owner: never shrink the side bar's icons or text below a readable size. v3.5.0 made
     * rows 40 dp, badges 32 dp and headers smaller when bookmarks did not fit; now the sections
     * fold instead.
     */
    @Test
    fun rowsAndTextKeepAReadableSize() {
        val drawer = layout.substringAfter("@+id/navigationDrawerView")
        val item = File(main, "res/layout/drawer_custom_storage_item.xml").readText()
        for (text in listOf(drawer, item)) {
            for (size in Regex("""android:textSize="([0-9.]+)sp"""").findAll(text).map { it.groupValues[1].toFloat() }) {
                assertTrue("text of ${size}sp in the side bar", size >= 11.5f)
            }
            for (badge in Regex("""<FrameLayout\s+android:layout_width="(\d+)dp"""").findAll(text)) {
                assertTrue("icon badge of ${badge.groupValues[1]}dp", badge.groupValues[1].toInt() >= 36)
            }
        }
        // Titles (white in the layout) are 14.5 sp.
        val titles = Regex("""android:textColor="#FFFFFF"\s+android:textSize="([0-9.]+)sp"""").findAll(drawer)
            .map { it.groupValues[1].toFloat() }.toList()
        assertTrue(titles.size >= 10)
        for (size in titles.drop(1)) assertTrue("row title of ${size}sp", size >= 14f)
        for (row in Regex("""android:layout_height="(\d+)dp"""").findAll(drawer.substringAfter("@+id/drawerScrollView"))) {
            val dp = row.groupValues[1].toInt()
            assertFalse("a 40 dp row", dp == 40)
        }
        assertFalse("no compact mode", activity.contains("setDrawerCompact"))
        assertFalse("no bookmarks box squeezed", layout.contains("drawerBookmarksScroll"))
    }

    @Test
    fun sectionsFoldUnderTheirHeaders() {
        for ((header, content) in listOf(
            "tvDrawerLocalHeader" to "drawerSectionLocal",
            "tvDrawerBookmarksHeader" to "layoutDrawerBookmarks",
            "tvDrawerToolsHeader" to "drawerSectionTools"
        )) {
            assertTrue(layout.contains("@+id/$header\""))
            assertTrue(layout.contains("@+id/$content\""))
            assertTrue(activity.contains("R.id.$header, R.id.$content"))
        }
    }

    /**
     * The footer stays on the bottom edge with few rows too (3.6.19 left an empty gap under it):
     * only the list takes the spare room, and nothing comes after the footer.
     */
    @Test
    fun footerIsLastAndOnlyTheListTakesTheSpareRoom() {
        val android = "http://schemas.android.com/apk/res/android"
        val document = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(File(main, "res/layout/file_list_activity.xml"))
        val all = document.getElementsByTagName("*")
        val drawer = (0 until all.length).map { all.item(it) as Element }
            .single { it.getAttributeNS(android, "id") == "@+id/navigationDrawerView" }
        assertEquals("match_parent", drawer.getAttributeNS(android, "layout_height"))
        val children = (0 until drawer.childNodes.length).mapNotNull { drawer.childNodes.item(it) as? Element }
        assertEquals(
            listOf("layoutDrawerHeader", "drawerScrollView", "drawerFooterDivider", "drawerFooter"),
            children.map { it.getAttributeNS(android, "id").removePrefix("@+id/") }
        )
        val list = children.single { it.hasAttributeNS(android, "layout_weight") }
        assertEquals("@+id/drawerScrollView", list.getAttributeNS(android, "id"))
        assertEquals("1", list.getAttributeNS(android, "layout_weight"))
        assertEquals("0dp", list.getAttributeNS(android, "layout_height"))
        // No code resizes the list or adds room under the footer.
        assertFalse(activity.contains("fitDrawerContent"))
    }

    @Test
    fun settingsIsOnlyTheHeaderGear() {
        assertFalse(layout.contains("@+id/drawerItemSettings"))
        assertTrue(layout.contains("@+id/btnDrawerSettings"))
        assertFalse(activity.contains("R.id.drawerItemSettings"))
    }

    /**
     * Owner, 3.5.4: no "More tools" row (a tap to reach tools hidden away); every tool has its row.
     * The side bar is shorter by spacing only: rows 44 dp (icon badges stay 36 dp, text 14.5 sp),
     * section headers 28 dp, storage rows 4 dp above and below their bar.
     */
    @Test
    fun everyToolHasItsRowAndTheSpacingIsTight() {
        assertFalse(layout.contains("drawerItemMoreTools"))
        assertFalse(activity.contains("showMoreDrawerTools"))
        assertFalse(activity.contains("showManageDrawerTools"))
        assertFalse(activity.contains("drawer_hidden_tools"))
        val drawer = layout.substringAfter("@+id/navigationDrawerView")
        val rows = Regex("""android:layout_height="(\d+)dp"""").findAll(drawer).map { it.groupValues[1].toInt() }.toList()
        assertFalse("a 48 dp row is left", rows.contains(48))
        assertTrue("rows of 44 dp", rows.count { it == 44 } >= 10)
        assertFalse("a 30 dp header is left", rows.contains(30))
        assertFalse("rows below 44 dp", rows.any { it in 37..43 })
    }
}
