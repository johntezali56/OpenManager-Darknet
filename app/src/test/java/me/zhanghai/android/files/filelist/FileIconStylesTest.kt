/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

import me.zhanghai.android.files.R
import me.zhanghai.android.files.file.MimeTypeIcon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The icon styles (3.0.0, Desktop 3.0.4): every icon has its 3D, Paper and Desktop version, safe on Android 6. */
class FileIconStylesTest {

    private fun res(): File =
        File("src/main/res").takeIf { it.isDirectory }
            ?: File("app/src/main/res").takeIf { it.isDirectory }
            ?: error("Could not locate app/src/main/res from ${File(".").absolutePath}")

    @Test
    fun everyFileTypeIconHasA3dAndAPaperVersion() {
        val classic = MimeTypeIcon.values().map { it.resourceId } +
            listOf(R.drawable.file_parent_directory_icon, R.drawable.ic_exec_elf_generic, R.drawable.file_directory_thumbnail)
        for (icon in classic) {
            assertTrue("no style row for $icon", icon in FileIconStyles.classicIcons)
            val three = FileIconStyles.styled(icon, FileIconStyles.THREE_D)
            val paper = FileIconStyles.styled(icon, FileIconStyles.PAPER)
            val desktop = FileIconStyles.styled(icon, FileIconStyles.DESKTOP)
            assertNotEquals(icon, three)
            assertNotEquals(icon, paper)
            assertNotEquals(three, paper)
            assertNotEquals(icon, desktop)
            assertNotEquals(three, desktop)
            assertNotEquals(paper, desktop)
            // 3.0.8: Material (amber) and Material You (Monet) have their own drawables.
            val material = FileIconStyles.styled(icon, FileIconStyles.MATERIAL)
            val you = FileIconStyles.styled(icon, FileIconStyles.MATERIAL_YOU)
            assertNotEquals(icon, material)
            assertNotEquals(material, you)
            assertNotEquals(desktop, material)
            // 3.5.8: Duotone has its own drawables too.
            val duo = FileIconStyles.styled(icon, FileIconStyles.DUOTONE)
            assertNotEquals(icon, duo)
            assertNotEquals(you, duo)
            assertNotEquals(material, duo)
            assertEquals(icon, FileIconStyles.styled(icon, FileIconStyles.CLASSIC))
            // A styled icon maps to itself (MimeType.iconRes is styled, the list styles it again).
            assertEquals(three, FileIconStyles.styled(three, FileIconStyles.THREE_D))
        }
        // Drawables the styles do not cover stay as they are.
        assertEquals(R.drawable.arrow_back_icon_white_24dp, FileIconStyles.styled(R.drawable.arrow_back_icon_white_24dp, FileIconStyles.PAPER))
    }

    @Test
    fun styleValuesAreReadSafely() {
        assertEquals(FileIconStyles.CLASSIC, FileIconStyles.parse(null))
        assertEquals(FileIconStyles.CLASSIC, FileIconStyles.parse("7"))
        assertEquals(FileIconStyles.CLASSIC, FileIconStyles.parse("x"))
        assertEquals(FileIconStyles.THREE_D, FileIconStyles.parse("1"))
        assertEquals(FileIconStyles.PAPER, FileIconStyles.parse("2"))
        assertEquals(FileIconStyles.DESKTOP, FileIconStyles.parse("3"))
        assertEquals(FileIconStyles.MATERIAL, FileIconStyles.parse("4"))
        assertEquals(FileIconStyles.MATERIAL_YOU, FileIconStyles.parse("5"))
        assertEquals(FileIconStyles.DUOTONE, FileIconStyles.parse("6"))
    }

    @Test
    fun generatedIconsWorkOnAndroid6AndHaveTheirGradientsFromAndroid7() {
        val res = res()
        val drawable = File(res, "drawable")
        val v24 = File(res, "drawable-v24")
        val styled = drawable.listFiles { f -> f.name.startsWith("file3d_") || f.name.startsWith("filepaper_") || f.name.startsWith("filedesk_") ||
            f.name.startsWith("filem3_") || f.name.startsWith("fileyou_") || f.name.startsWith("fileduo_") }!!
        assertTrue("generated icons missing: ${styled.size}", styled.size >= 87 + 58 + 30)
        for (file in styled) {
            val text = file.readText()
            // minSdk 23: no gradients (aapt:attr) in drawable/, they need API 24.
            assertFalse("${file.name} has a gradient in drawable/", text.contains("aapt:attr"))
            assertTrue(file.name, text.contains("<vector") && text.trimEnd().endsWith("</vector>"))
            assertEquals("${file.name}: unbalanced groups", Regex("<group").findAll(text).count(), Regex("</group>").findAll(text).count())
            for (path in Regex("pathData=\"([^\"]*)\"").findAll(text)) {
                assertTrue("${file.name}: bad path ${path.groupValues[1]}", Regex("^[MmLlHhVvCcSsQqTtAaZz0-9.,\\- ]+$").matches(path.groupValues[1]))
            }
            if (file.name.startsWith("file3d_") || file.name.startsWith("filedesk_")) {
                val withGradients = File(v24, file.name)
                assertTrue("${file.name} has no drawable-v24 version", withGradients.isFile)
                assertTrue("${file.name}: drawable-v24 has no gradient", withGradients.readText().contains("<gradient"))
            }
        }
    }

    @Test
    fun materialYouFoldersFollowMonetOnAndroid12AndAmberBefore() {
        val res = res()
        val folder = File(res, "drawable/fileyou_directory_icon.xml").readText()
        assertTrue(folder.contains("@color/om_icon_you_folder"))
        val v31 = File(res, "values-v31/colors_icon_styles.xml").readText()
        assertTrue(v31.contains("@android:color/system_accent1_200"))
        val base = File(res, "values/colors_icon_styles.xml").readText()
        assertTrue(Regex("name=\"om_icon_you_folder\">#").containsMatchIn(base))
        // Material (amber) never depends on the wallpaper.
        assertFalse(File(res, "drawable/filem3_directory_icon.xml").readText().contains("om_icon_you_"))
    }

    /**
     * 3.6.2: the Duotone pack is vector only (sharp at every density), uses classic black/grey
     * folders + expanded extension/folder coverage, and its launcher icon follows the monochrome palette.
     */
    @Test
    fun duotoneIsAllVectorWithItsOwnLauncherIcon() {
        val res = res()
        val duo = File(res, "drawable").listFiles { f -> f.name.startsWith("fileduo_") }!!
        assertEquals(59, duo.size)
        for (file in duo) assertTrue(file.name, file.readText().contains("<vector"))
        assertTrue(res.walkTopDown().none { it.name.startsWith("fileduo_") && !it.name.endsWith(".xml") })
        val folderXml = File(res, "drawable/fileduo_directory_icon.xml").readText()
        assertFalse("Duotone folder must not use old blue colors", folderXml.contains("#4F92E8") || folderXml.contains("#2F6FC4"))
        assertTrue(folderXml.contains("@color/om_icon_duo_folder_front"))
        assertTrue(folderXml.contains("@color/om_icon_duo_folder_bg"))
        assertEquals(R.drawable.fileduo_json_icon, FileIconStyles.duotoneExtensionIcon("json"))
        assertEquals(R.drawable.fileduo_exe_icon, FileIconStyles.duotoneExtensionIcon("EXE"))
        assertEquals(R.drawable.fileduo_kt_icon, FileIconStyles.duotoneExtensionIcon("kt"))
        assertEquals(R.drawable.fileduo_folder_download_icon, FileIconStyles.duotoneFolderIcon("Download"))
        assertEquals(R.drawable.fileduo_directory_icon, FileIconStyles.duotoneFolderIcon("Projects"))
        assertTrue(File(res, "mipmap-anydpi-v26/launcher_icon_duo.xml").readText().contains("<monochrome"))
        assertTrue(File(res, "mipmap/launcher_icon_duo.xml").readText().contains("<vector"))
        val manifest = File(res.parentFile, "AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android:icon=\"@mipmap/launcher_icon_duo\""))
    }
}
