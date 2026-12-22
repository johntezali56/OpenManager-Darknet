/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.extensions

import me.zhanghai.android.files.theme.custom.OpenManagerPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OmExtensionIndexTest {
    @Test
    fun githubRepoUrlsNormalizeToMainAndMaster() {
        assertEquals(
            listOf(
                "https://raw.githubusercontent.com/uamo11/OpenManager-Plugins/main/registry.json",
                "https://raw.githubusercontent.com/uamo11/OpenManager-Plugins/master/registry.json"
            ),
            OmStoreClient.normalizeRegistryUrls("uamo11/OpenManager-Plugins")
        )
        assertEquals(
            listOf(
                "https://raw.githubusercontent.com/uamo11/OpenManager-Plugins/main/registry.json",
                "https://raw.githubusercontent.com/uamo11/OpenManager-Plugins/master/registry.json"
            ),
            OmStoreClient.normalizeRegistryUrls("https://github.com/uamo11/OpenManager-Plugins/")
        )
        assertEquals(
            listOf("https://example.com/custom/registry.json"),
            OmStoreClient.normalizeRegistryUrls("https://example.com/custom/registry.json")
        )
        assertTrue(OmStoreClient.normalizeRegistryUrls("http://evil.com/registry.json").isEmpty())
    }

    @Test
    fun themeColorsOverridePaletteAndStayFast() {
        val base = OpenManagerPalette.compute(isDark = true, isAmoled = false, accentColor = 0xFF2196F3.toInt())
        val colors = OmThemeColors.fromMap(
            mapOf(
                "accent" to "#10B981",
                "toolbarBg" to "#0B1110",
                "drawerBg" to "#0E1614"
            )
        )
        val startNs = System.nanoTime()
        val overridden = colors.applyTo(base, OmThemeMode.DARK)
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
        assertEquals(0xFF10B981.toInt(), overridden.accentColor)
        assertEquals(0xFF0B1110.toInt(), overridden.toolbarBg)
        assertEquals(0xFF0E1614.toInt(), overridden.drawerBg)
        assertTrue("Theme apply must be under 100ms, was ${elapsedMs}ms", elapsedMs < 100)
    }

    @Test
    fun buildTerminalInvocationQuotesSpecialChars() {
        val action = OmPluginAction(
            id = "run_py",
            type = OmActionType.FILE_ACTION,
            title = "Run Python",
            extensions = listOf("py"),
            icon = "terminal",
            runner = OmRunner(
                kind = OmRunnerKind.TERMINAL_COMMAND,
                commandTemplate = "python3 {path}",
                cwd = "{dir}"
            )
        )
        val (cmd, cwd) = OmActionExecutor.buildTerminalInvocation(action, "/storage/emulated/0/My Scripts/hello world.py")
        assertEquals("python3 '/storage/emulated/0/My Scripts/hello world.py'", cmd)
        assertEquals("/storage/emulated/0/My Scripts", cwd)
    }

    @Test
    fun officialTransformsWork() {
        assertEquals("HELLO", OmActionExecutor.applyTransform("uppercase", "hello"))
        assertEquals("hello", OmActionExecutor.applyTransform("lowercase", "HELLO"))
        assertEquals("aGVsbG8=", OmActionExecutor.applyTransform("base64_encode", "hello"))
        assertEquals("hello", OmActionExecutor.applyTransform("base64_decode", "aGVsbG8="))
        assertEquals("hello%20world", OmActionExecutor.applyTransform("url_encode", "hello world"))
    }
}
