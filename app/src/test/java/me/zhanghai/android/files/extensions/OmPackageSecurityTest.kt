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
}
