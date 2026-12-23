/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.extensions

import me.zhanghai.android.files.theme.custom.OpenManagerPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class OmExtensionIndexTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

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

    @Test
    fun officialRegistryParsesCompletely() {
        val registry = OmRegistry.parse(OFFICIAL_REGISTRY)

        assertEquals(1, registry.schemaVersion)
        assertEquals("OpenManager Plugins", registry.name)
        assertEquals("https://github.com/uamo11/OpenManager-Plugins", registry.homepage)
        assertEquals(0, registry.skippedItems)
        assertEquals(
            listOf(
                "org.openmanager.run-python",
                "org.openmanager.text-translator",
                "org.openmanager.theme.cyber-emerald"
            ),
            registry.items.map { it.id }
        )

        val python = registry.items[0]
        assertTrue(python.isPlugin)
        assertEquals("Python Runner", python.name)
        assertEquals("c950a5e9d011cca91768626f232024da5c646618369a3eea980959dc4fd39784", python.sha256)
        assertEquals(2156L, python.sizeBytes)
        assertEquals(listOf(OmPermission.TERMINAL_EXEC, OmPermission.FILE_READ), python.permissions)
        assertTrue(python.downloadUrl.endsWith("/main/dist/run-python-1.0.0.omplugin"))

        val translator = registry.items[1]
        assertEquals(listOf(OmPermission.NETWORK_HTTPS, OmPermission.EDITOR_SELECTION), translator.permissions)
        assertTrue(translator.matches("translat"))

        val theme = registry.items[2]
        assertFalse(theme.isPlugin)
        assertTrue(theme.permissions.isEmpty())
        assertEquals(listOf("theme", "dark"), theme.tags)

        // The catalog cache stores toJson(): nothing may be lost on the way.
        assertEquals(registry, OmRegistry.fromJson(registry.toJson()))
    }

    @Test
    fun registrySkipsOnlyTheBrokenItems() {
        val badHash = OFFICIAL_REGISTRY.replace("c950a5e9d011cca9", "not-a-hash")
        val registry = OmRegistry.parse(badHash)
        assertEquals(1, registry.skippedItems)
        assertEquals(2, registry.items.size)

        assertThrows(OmFormatException::class.java) {
            OmRegistry.parse(OFFICIAL_REGISTRY.replace("\"schemaVersion\": 1", "\"schemaVersion\": 2"))
        }
    }

    @Test
    fun pluginFileActionsMatchByExtensionOnlyWhileEnabled() {
        val runPython = OmPluginAction(
            id = "run_py",
            type = OmActionType.FILE_ACTION,
            title = "Run Python",
            extensions = listOf("py"),
            runner = OmRunner(kind = OmRunnerKind.TERMINAL_COMMAND, commandTemplate = "python3 {path}")
        )
        val manifest = OmPluginManifest(
            id = "org.openmanager.run-python", name = "Python Runner", version = "1.0.0", author = "uamo11",
            description = "", permissions = listOf(OmPermission.TERMINAL_EXEC, OmPermission.FILE_READ),
            actions = listOf(runPython)
        )
        val record = OmExtensionStorage.InstalledPluginRecord(manifest, enabled = true, installedAtMs = 0, sha256 = null)
        try {
            OmPluginManager.rebuildFrom(OmExtensionStorage.ExtensionIndex(plugins = listOf(record)))
            assertEquals(listOf(manifest to runPython), OmPluginManager.fileActionsFor("PY"))
            assertTrue(OmPluginManager.fileActionsFor("txt").isEmpty())
            assertTrue(OmPluginManager.fileActionsFor("").isEmpty())

            OmPluginManager.rebuildFrom(
                OmExtensionStorage.ExtensionIndex(plugins = listOf(record.copy(enabled = false)))
            )
            assertTrue(OmPluginManager.fileActionsFor("py").isEmpty())
        } finally {
            OmPluginManager.rebuildFrom(OmExtensionStorage.ExtensionIndex())
        }
    }

    @Test
    fun themeChangesNotifyAndResetGivesBackTheBuiltInIcons() {
        val filesDir = tempFolder.newFolder()
        var changes = 0
        val listener: () -> Unit = { changes++ }
        OmExtensionStorage.resetCacheForTests()
        OmThemeManager.addThemeChangeListener(listener)
        try {
            val first = OmThemeManager.revision
            OmThemeManager.installFromBytes(filesDir, themeZip("1.0.0")).getOrThrow()
            assertNull("Installing does not apply it", OmThemeManager.iconFile("terminal_send"))
            assertEquals(first, OmThemeManager.revision)

            OmThemeManager.applyTheme(filesDir, THEME_ID)
            assertEquals(THEME_ID, OmThemeManager.activeThemeId)
            assertTrue(OmThemeManager.iconFile("terminal_send")!!.isFile)
            assertNull("A slot the theme leaves out", OmThemeManager.iconFile("toolbar_menu"))
            assertEquals(first + 1, OmThemeManager.revision)

            // Same id and colors, other icons: screens must redraw anyway.
            OmThemeManager.installFromBytes(filesDir, themeZip("1.0.1")).getOrThrow()
            assertEquals(first + 2, OmThemeManager.revision)

            OmThemeManager.applyTheme(filesDir, null)
            assertNull(OmThemeManager.activeThemeId)
            assertNull(OmThemeManager.iconFile("terminal_send"))
            val base = OpenManagerPalette.compute(isDark = true, isAmoled = false, accentColor = 0xFF2196F3.toInt())
            assertEquals(base, OmThemeManager.applyColorOverrides(base))

            OmThemeManager.applyTheme(filesDir, THEME_ID)
            OmThemeManager.uninstall(filesDir, THEME_ID)
            assertNull(OmThemeManager.activeThemeId)
            assertTrue(OmThemeManager.installedThemes().isEmpty())
            assertEquals(first + 5, OmThemeManager.revision)
            assertEquals(5, changes)

            OmThemeManager.removeThemeChangeListener(listener)
            OmThemeManager.applyTheme(filesDir, null)
            assertEquals(5, changes)
        } finally {
            OmThemeManager.removeThemeChangeListener(listener)
            OmThemeManager.applyTheme(filesDir, null)
            OmExtensionStorage.resetCacheForTests()
        }
    }

    @Test
    fun themeIconsMeasure24dpAndStaySmallInMemory() {
        // 96 px at 640 dpi are 24 dp, whatever the shape.
        assertEquals(640, OmThemeManager.iconDensity(96, 96))
        assertEquals(640, OmThemeManager.iconDensity(48, 96))
        assertEquals(160, OmThemeManager.iconDensity(24, 24))
        assertEquals(1, OmThemeManager.iconDensity(0, 0))

        assertEquals(1, OmThemeManager.iconSampleSize(96, 96))
        assertEquals(1, OmThemeManager.iconSampleSize(192, 192))
        assertEquals(2, OmThemeManager.iconSampleSize(193, 10))
        assertEquals(32, OmThemeManager.iconSampleSize(4096, 4096))
        // What BitmapFactory reports for an image it can not read.
        assertEquals(1, OmThemeManager.iconSampleSize(-1, -1))
    }

    private fun themeZip(version: String): ByteArray {
        val manifest = OmThemeManifest(
            id = THEME_ID, name = "Test", version = version, author = "uamo11", description = "",
            mode = OmThemeMode.DARK, colors = mapOf("accent" to "#10B981"),
            icons = mapOf("terminal_send" to "icons/terminal_send.png")
        )
        val png = byteArrayOf(0x89.toByte()) + "PNG\r\n".toByteArray() + ByteArray(8)
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(manifest.toJson().toString().toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("icons/terminal_send.png"))
            zip.write(png)
            zip.closeEntry()
        }
        return bytes.toByteArray()
    }

    @Test
    fun translationLanguageIsRememberedAndFallsBack() {
        val languages = OmTranslateLanguages
        assertEquals("ja", languages.resolve("ja", "es"))
        assertEquals("es", languages.resolve(null, "es"))
        assertEquals("en", languages.resolve(null, null))
        assertEquals("zh-CN", languages.resolve("zh", null))
        assertEquals("pt", languages.resolve(null, "pt-BR"))
        // A plugin made for another language offers it too; other plugins do not inherit it.
        assertEquals(languages.CODES + "it", languages.optionsFor("it"))
        assertEquals("it", languages.resolve(null, "it"))
        assertEquals("es", languages.resolve("it", "es"))
        assertEquals(languages.CODES, languages.optionsFor("zh-cn"))
        assertEquals("Español", languages.displayName("es"))
    }

    @Test
    fun registryItemParsesCategoryIconScreenshotsAndSettingsSafely() {
        val json = """
            {
              "schemaVersion": 1,
              "name": "Store v1.1",
              "items": [
                {
                  "format": "omplugin",
                  "id": "org.openmanager.run-python",
                  "name": "Python Runner",
                  "version": "1.1.0",
                  "author": "uamo11",
                  "description": "Run Python scripts",
                  "downloadUrl": "https://raw.githubusercontent.com/uamo11/OpenManager-Plugins/main/dist/run-python-1.1.0.omplugin",
                  "sha256": "${"a".repeat(64)}",
                  "sizeBytes": 3000,
                  "permissions": ["terminal.exec", "file.read"],
                  "tags": ["plugin", "scripting"],
                  "category": "Scripting",
                  "iconUrl": "https://raw.githubusercontent.com/uamo11/OpenManager-Plugins/main/plugins/run-python/icon.png",
                  "screenshots": [
                    "https://raw.githubusercontent.com/uamo11/OpenManager-Plugins/main/plugins/run-python/preview.png",
                    "http://insecure.example.com/bad.png",
                    "https://127.0.0.1/ssrf.png"
                  ],
                  "settings": [
                    {
                      "key": "python_bin",
                      "title": "Python binary",
                      "type": "string",
                      "defaultValue": "",
                      "description": "Optional path"
                    }
                  ]
                }
              ]
            }
        """.trimIndent()
        val registry = OmRegistry.parse(json)
        val item = registry.items.single()
        assertEquals("Scripting", item.displayCategory)
        assertTrue(item.matches("scripting"))
        assertEquals(
            "https://raw.githubusercontent.com/uamo11/OpenManager-Plugins/main/plugins/run-python/icon.png",
            item.iconUrl
        )
        assertEquals(
            listOf("https://raw.githubusercontent.com/uamo11/OpenManager-Plugins/main/plugins/run-python/preview.png"),
            item.screenshots
        )
        assertEquals(1, item.settings.size)
        assertEquals("python_bin", item.settings[0].key)
        assertEquals(registry, OmRegistry.fromJson(registry.toJson()))
    }

    private companion object {
        const val THEME_ID = "org.openmanager.theme.test"

        /** registry.json of github.com/uamo11/OpenManager-Plugins, as published with v3.6.20. */
        val OFFICIAL_REGISTRY = """
            {
              "schemaVersion": 1,
              "name": "OpenManager Plugins",
              "description": "Official plugins (.omplugin) and themes (.omtheme) for OpenManager",
              "homepage": "https://github.com/uamo11/OpenManager-Plugins",
              "items": [
                {
                  "format": "omplugin",
                  "id": "org.openmanager.run-python",
                  "name": "Python Runner",
                  "version": "1.0.0",
                  "author": "uamo11",
                  "description": "Run .py scripts directly from OpenManager files in the built-in terminal",
                  "downloadUrl": "https://raw.githubusercontent.com/uamo11/OpenManager-Plugins/main/dist/run-python-1.0.0.omplugin",
                  "sha256": "c950a5e9d011cca91768626f232024da5c646618369a3eea980959dc4fd39784",
                  "sizeBytes": 2156,
                  "permissions": [
                    "terminal.exec",
                    "file.read"
                  ],
                  "tags": [
                    "plugin",
                    "run-python"
                  ]
                },
                {
                  "format": "omplugin",
                  "id": "org.openmanager.text-translator",
                  "name": "Text Translator",
                  "version": "1.0.0",
                  "author": "uamo11",
                  "description": "Translate selected text right inside OpenManager's text editor",
                  "downloadUrl": "https://raw.githubusercontent.com/uamo11/OpenManager-Plugins/main/dist/text-translator-1.0.0.omplugin",
                  "sha256": "f0dc454749181602120864ae75b8d19e9bf94832721e857b7b614bea5198146d",
                  "sizeBytes": 3140,
                  "permissions": [
                    "network.https",
                    "editor.selection"
                  ],
                  "tags": [
                    "plugin",
                    "text-translator"
                  ]
                },
                {
                  "format": "omtheme",
                  "id": "org.openmanager.theme.cyber-emerald",
                  "name": "Cyber Emerald",
                  "version": "1.0.0",
                  "author": "uamo11",
                  "description": "Deep obsidian surfaces with emerald accents and custom terminal, drawer, toolbar, and bottom-bar icons",
                  "downloadUrl": "https://raw.githubusercontent.com/uamo11/OpenManager-Plugins/main/dist/cyber-emerald-1.0.0.omtheme",
                  "sha256": "83b76403074342687c461b74ab01305444cf55eada3b9b693a9c1e00fe0d3357",
                  "sizeBytes": 15982,
                  "permissions": [],
                  "tags": [
                    "theme",
                    "dark"
                  ]
                }
              ]
            }
        """.trimIndent()
    }
}
