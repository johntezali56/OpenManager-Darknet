/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ApkDowngradePromptTest {

    @Test
    fun isVersionDowngradeDetectsOlderApkOnlyWhenInstalledIsNewer() {
        assertTrue(OpenApkDialogFragment.isVersionDowngrade(100L, 120L))
        assertFalse(OpenApkDialogFragment.isVersionDowngrade(120L, 120L))
        assertFalse(OpenApkDialogFragment.isVersionDowngrade(121L, 120L))
        assertFalse(OpenApkDialogFragment.isVersionDowngrade(100L, null))
    }

    @Test
    fun allLocalesDefineDowngradePromptStrings() {
        val base = File("src/main/res").takeIf { it.isDirectory } ?: File("app/src/main/res")
        val files = listOf(
            "values/strings.xml",
            "values-es/strings.xml",
            "values-zh-rCN/strings_om.xml",
            "values-pt-rBR/strings_om.xml",
            "values-ru/strings_om.xml",
            "values-vi/strings_om.xml",
            "values-in/strings_om.xml"
        )
        val keys = listOf(
            "om_apk_newer_installed",
            "om_apk_downgrade_title",
            "om_apk_downgrade_message",
            "om_apk_uninstall_and_install"
        )
        for (rel in files) {
            val content = base.resolve(rel).readText()
            for (key in keys) {
                assertTrue("Missing $key in $rel", content.contains("name=\"$key\""))
            }
        }
    }
}
