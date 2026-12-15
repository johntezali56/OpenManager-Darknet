/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.settings

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsBackupHelperTest {

    private class FakeEditor : SharedPreferences.Editor {
        val values = LinkedHashMap<String, Any?>()
        var applied = false

        override fun putString(key: String, value: String?): SharedPreferences.Editor = apply {
            values[key] = value
        }

        override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor = apply {
            this.values[key] = values?.toSet()
        }

        override fun putInt(key: String, value: Int): SharedPreferences.Editor = apply {
            values[key] = value
        }

        override fun putLong(key: String, value: Long): SharedPreferences.Editor = apply {
            values[key] = value
        }

        override fun putFloat(key: String, value: Float): SharedPreferences.Editor = apply {
            values[key] = value
        }

        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = apply {
            values[key] = value
        }

        override fun remove(key: String): SharedPreferences.Editor = apply {
            values.remove(key)
        }

        override fun clear(): SharedPreferences.Editor = apply {
            values.clear()
        }

        override fun commit(): Boolean {
            applied = true
            return true
        }

        override fun apply() {
            applied = true
        }
    }

    @Test
    fun roundTripAllSupportedTypes() {
        val input: Map<String, Any?> = mapOf(
            "pref_bool" to true,
            "pref_int" to 42,
            "pref_long" to 9_000_000_123L,
            "pref_float" to 1.75f,
            "pref_string" to "roboto_mt",
            "pref_set" to setOf("alpha", "beta", "gamma")
        )

        val export = SettingsBackupHelper.exportToJson(input, "3.6.2", exportedAtMs = 1797300000000L)
        assertEquals(6, export.count)
        assertEquals(0, export.skipped)

        val parsed = SettingsBackupHelper.parseBackupJson(export.json)
        assertEquals("3.6.2", parsed.appVersion)
        assertEquals(1797300000000L, parsed.exportedAtMs)
        assertEquals(6, parsed.entries.size)

        val editor = FakeEditor()
        val applied = SettingsBackupHelper.applyToEditor(parsed.entries, editor)
        assertEquals(6, applied)
        assertEquals(true, editor.values["pref_bool"])
        assertEquals(42, editor.values["pref_int"])
        assertEquals(9_000_000_123L, editor.values["pref_long"])
        assertEquals(1.75f, editor.values["pref_float"] as Float, 0.0001f)
        assertEquals("roboto_mt", editor.values["pref_string"])
        assertEquals(setOf("alpha", "beta", "gamma"), editor.values["pref_set"])
    }

    @Test
    fun excludesSensitiveAndDeviceLocalKeysOnExportAndImport() {
        val input: Map<String, Any?> = mapOf(
            "key_theme_color" to "BLUE",
            "vault_pin_hash" to "secret_hash",
            "sftp_password_1" to "pw123",
            "ssh_passphrase" to "phrase",
            "api_token" to "tok",
            "ssh_private_key" to "-----BEGIN",
            "biometric_enabled" to true,
            "dead_man_root_rules" to "{}",
            "key_update_last_check_time" to 123456L
        )

        val export = SettingsBackupHelper.exportToJson(input, "3.6.2")
        assertEquals(1, export.count)
        assertEquals(8, export.skipped)
        assertFalse(export.json.contains("vault_pin_hash"))
        assertFalse(export.json.contains("pw123"))
        assertFalse(export.json.contains("dead_man_root_rules"))
        assertFalse(export.json.contains("key_update_last_check_time"))

        // Even if a crafted file injects an excluded key, import filters it out.
        val crafted = """
            {
              "format": "openmanager-backup",
              "version": 1,
              "preferences": {
                "key_theme_color": {"type": "string", "value": "GREEN"},
                "vault_pin_hash": {"type": "string", "value": "pwn"},
                "dead_man_enabled": {"type": "boolean", "value": false}
              }
            }
        """.trimIndent()
        val parsed = SettingsBackupHelper.parseBackupJson(crafted)
        assertEquals(1, parsed.entries.size)
        assertTrue(parsed.entries.containsKey("key_theme_color"))
        assertFalse(parsed.entries.containsKey("vault_pin_hash"))
        assertFalse(parsed.entries.containsKey("dead_man_enabled"))
    }

    @Test
    fun rejectsMalformedOrUnsupportedBackupJson() {
        val cases = listOf(
            "not json",
            """{"format":"other","version":1,"preferences":{}}""",
            """{"format":"openmanager-backup","version":99,"preferences":{}}""",
            """{"format":"openmanager-backup","version":1}"""
        )
        for (bad in cases) {
            val failed = runCatching { SettingsBackupHelper.parseBackupJson(bad) }.isFailure
            assertTrue("Expected failure for: $bad", failed)
        }
    }

    @Test
    fun defaultBackupFileNameMatchesExpectedPattern() {
        val name = SettingsBackupHelper.defaultBackupFileName(1797292800000L)
        assertTrue("Unexpected name: $name", Regex("""^OpenManager-backup-\d{8}\.json$""").matches(name))
    }
}
