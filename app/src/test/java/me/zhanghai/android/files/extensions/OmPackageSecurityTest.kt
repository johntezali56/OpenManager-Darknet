/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.extensions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class OmPackageSecurityTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun makeZip(entries: Map<String, ByteArray>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { zos ->
            for ((name, bytes) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return bos.toByteArray()
    }

    @Test
    fun shellQuoteEscapesInjectionAttempts() {
        assertEquals("'hello world'", OmPackageSecurity.shellQuote("hello world"))
        assertEquals("'it'\\''s; rm -rf /'", OmPackageSecurity.shellQuote("it's; rm -rf /"))
        assertEquals("'\$(whoami)'", OmPackageSecurity.shellQuote("\$(whoami)"))
        assertThrows(OmSecurityException::class.java) {
            OmPackageSecurity.shellQuote("bad\nfile.py")
        }
    }

    @Test
    fun buildSafeCommandProtectsPlaceholdersAndOptions() {
        val cmd = OmPackageSecurity.buildSafeCommand(
            "python3 {path}",
            "/storage/emulated/0/my'dir/\$(id).py",
            "/storage/emulated/0/my'dir",
            "\$(id).py"
        )
        assertEquals("python3 '/storage/emulated/0/my'\\''dir/\$(id).py'", cmd)

        assertThrows(OmSecurityException::class.java) {
            OmPackageSecurity.validateCommandTemplate("python3 \"{path}\"")
        }
        assertThrows(OmSecurityException::class.java) {
            OmPackageSecurity.validateCommandTemplate("python3 $'abc'")
        }
    }

    @Test
    fun ssrfGuardBlocksPrivateAndNonHttpsUrls() {
        assertTrue(OmPackageSecurity.isSafeHttpsUrl("https://raw.githubusercontent.com/uamo11/OpenManager-Plugins/main/registry.json"))
        assertTrue(OmPackageSecurity.isSafeHttpsUrl("https://translate.googleapis.com/translate_a/single"))

        val blocked = listOf(
            "http://example.com/plugin.omplugin",
            "https://localhost/a",
            "https://127.0.0.1/a",
            "https://10.0.0.1/a",
            "https://172.16.0.5/a",
            "https://192.168.1.10/a",
            "https://169.254.169.254/latest/meta-data",
            "https://[::1]/a",
            "https://user:pass@github.com/uamo11/OpenManager-Plugins",
            "https://0x7f.1/a",
            "https://printer.local/a"
        )
        for (url in blocked) {
            assertFalse("Should block $url", OmPackageSecurity.isSafeHttpsUrl(url))
        }
        assertTrue(OmPackageSecurity.isPublicAddress(InetAddress.getByName("198.18.0.1"), resolved = true))
        assertFalse(OmPackageSecurity.isPublicAddress(InetAddress.getByName("198.18.0.1"), resolved = false))
    }

    @Test
    fun zipSlipAndZipBombAreRejected() {
        val evil = makeZip(mapOf("../escape.txt" to "pwn".toByteArray()))
        assertThrows(OmSecurityException::class.java) {
            OmPackageSecurity.readZip(evil, 16, 1024 * 1024)
        }
        val bomb = makeZip(mapOf("bomb.txt" to ByteArray(200_000) { 'A'.code.toByte() }))
        assertThrows(OmSecurityException::class.java) {
            OmPackageSecurity.readZip(bomb, 16, 1024 * 1024)
        }
    }

    @Test
    fun sha256ConstantTimeVerificationWorks() {
        val data = "openmanager".toByteArray()
        val hex = OmPackageSecurity.sha256Hex(data)
        assertTrue(OmPackageSecurity.matchesSha256(data, hex))
        assertFalse(OmPackageSecurity.matchesSha256(data, "0".repeat(64)))
        assertThrows(OmChecksumException::class.java) {
            OmPackageSecurity.verifySha256(data, "bad")
        }
    }

    @Test
    fun validPluginManifestAndBadPermissionChecks() {
        val good = OmPluginManifest(
            id = "org.openmanager.run-python",
            name = "Python Runner",
            version = "1.0.0",
            author = "uamo11",
            description = "Run .py scripts",
            permissions = listOf(OmPermission.TERMINAL_EXEC, OmPermission.FILE_READ),
            actions = listOf(
                OmPluginAction(
                    id = "run_py",
                    type = OmActionType.FILE_ACTION,
                    title = "Run Python",
                    extensions = listOf("py"),
                    icon = "terminal",
                    runner = OmRunner(kind = OmRunnerKind.TERMINAL_COMMAND, commandTemplate = "python3 {path}", cwd = "{dir}")
                )
            )
        )
        OmPackageSecurity.validatePluginManifest(good)

        val missingPerm = good.copy(permissions = emptyList())
        assertThrows(OmSecurityException::class.java) {
            OmPackageSecurity.validatePluginManifest(missingPerm)
        }

        val badPerm = good.copy(permissions = listOf("root.godmode"))
        assertThrows(OmSecurityException::class.java) {
            OmPackageSecurity.validatePluginManifest(badPerm)
        }
    }

    @Test
    fun themeIconTraversalIsRejected() {
        val bad = OmThemeManifest(
            id = "org.openmanager.theme.bad",
            name = "Bad",
            version = "1.0.0",
            author = "x",
            description = "x",
            mode = OmThemeMode.DARK,
            colors = mapOf("accent" to "#10B981"),
            icons = mapOf("terminal_send" to "../evil.png")
        )
        assertThrows(OmSecurityException::class.java) {
            OmPackageSecurity.validateThemeManifest(bad)
        }
    }

    @Test
    fun settingPlaceholdersAreSafelyQuoted() {
        val template = "_om_py={setting.python_bin}; _om_u={setting.unbuffered}; " +
            "_om_tlib=''; " +
            "if [ -n \"\$_om_py\" ] && [ -x \"\$_om_py\" ]; then _om_bin=\"\$_om_py\"; " +
            "elif [ -n \"\$_om_py\" ] && command -v \"\$_om_py\" >/dev/null 2>&1; then _om_bin=\"\$_om_py\"; " +
            "elif command -v python3 >/dev/null 2>&1; then _om_bin=python3; " +
            "elif command -v python >/dev/null 2>&1; then _om_bin=python; " +
            "elif [ -n \"\$PREFIX\" ] && [ -x \"\$PREFIX/bin/python3\" ]; then _om_bin=\"\$PREFIX/bin/python3\"; " +
            "elif [ -x /data/data/com.termux/files/usr/bin/python3 ]; then " +
            "_om_bin=/data/data/com.termux/files/usr/bin/python3; _om_tlib=/data/data/com.termux/files/usr/lib; " +
            "else echo 'Python 3 was not found in this shell.'; " +
            "echo 'Install Termux (pkg install python) and enable Run as root in Plugins -> Python Runner -> Settings,'; " +
            "echo 'or enter your python3 binary path there.'; exit 127; fi; " +
            "if [ -n \"\$_om_tlib\" ] && [ \"\$_om_u\" = true ]; then " +
            "env -u PYTHONHOME LD_LIBRARY_PATH=\"\$_om_tlib\" \"\$_om_bin\" -u {path}; " +
            "elif [ -n \"\$_om_tlib\" ]; then " +
            "env -u PYTHONHOME LD_LIBRARY_PATH=\"\$_om_tlib\" \"\$_om_bin\" {path}; " +
            "elif [ \"\$_om_u\" = true ]; then \"\$_om_bin\" -u {path}; " +
            "else \"\$_om_bin\" {path}; fi"

        val built = OmPackageSecurity.buildSafeCommand(
            template,
            "/sdcard/my'script.py",
            "/sdcard",
            "my'script.py",
            mapOf("python_bin" to "/opt/py';id", "unbuffered" to "true")
        )
        assertTrue(built.startsWith("_om_py='/opt/py'\\'';id'; _om_u='true';"))
        assertTrue(built.endsWith("'/sdcard/my'\\''script.py'; fi"))

        val withDefaults = OmPackageSecurity.buildSafeCommand(template, "/sdcard/hi.py", "/sdcard", "hi.py")
        assertTrue(withDefaults.startsWith("_om_py=''; _om_u='';"))

        assertThrows(OmSecurityException::class.java) {
            OmPackageSecurity.validateCommandTemplate("echo \"{setting.python_bin}\"")
        }
    }

    @Test
    fun pluginSettingsIconAndScreenshotsAreValidated() {
        val base = OmPluginManifest(
            id = "org.openmanager.cfg",
            name = "Config Plugin",
            version = "1.1.0",
            author = "uamo11",
            description = "Tests settings and media fields",
            permissions = listOf(OmPermission.TERMINAL_EXEC, OmPermission.FILE_READ),
            actions = listOf(
                OmPluginAction(
                    id = "run_it",
                    type = OmActionType.FILE_ACTION,
                    title = "Run",
                    extensions = listOf("py"),
                    runner = OmRunner(kind = OmRunnerKind.TERMINAL_COMMAND, commandTemplate = "echo {path}")
                )
            ),
            category = "Scripting",
            icon = "icon.png",
            screenshots = listOf("https://raw.githubusercontent.com/uamo11/OpenManager-Plugins/main/plugins/run-python/preview.png"),
            settings = listOf(
                OmPluginSetting(key = "python_bin", title = "Python path", type = OmSettingType.STRING),
                OmPluginSetting(key = "use_root", title = "Use root", type = OmSettingType.BOOL, defaultValue = "false"),
                OmPluginSetting(key = "mode", title = "Mode", type = OmSettingType.SELECT, defaultValue = "fast", options = listOf("fast", "safe")),
                OmPluginSetting(key = "timeout", title = "Timeout", type = OmSettingType.INT, defaultValue = "30")
            )
        )
        OmPackageSecurity.validatePluginManifest(base)

        assertThrows(OmFormatException::class.java) {
            OmPackageSecurity.validatePluginManifest(base.copy(settings = listOf(OmPluginSetting(key = "Bad-Key", title = "x"))))
        }
        assertThrows(OmFormatException::class.java) {
            OmPackageSecurity.validatePluginManifest(
                base.copy(settings = listOf(OmPluginSetting(key = "a", title = "A"), OmPluginSetting(key = "a", title = "B")))
            )
        }
        assertThrows(OmFormatException::class.java) {
            OmPackageSecurity.validatePluginManifest(
                base.copy(settings = listOf(OmPluginSetting(key = "m", title = "M", type = OmSettingType.SELECT, options = emptyList())))
            )
        }
        assertThrows(OmSecurityException::class.java) {
            OmPackageSecurity.validatePluginManifest(base.copy(icon = "../escape.png"))
        }
        assertThrows(OmSecurityException::class.java) {
            OmPackageSecurity.validatePluginManifest(base.copy(screenshots = listOf("http://example.com/a.png")))
        }
        assertThrows(OmSecurityException::class.java) {
            OmPackageSecurity.validatePluginManifest(base.copy(screenshots = listOf("https://127.0.0.1/a.png")))
        }
    }
}
