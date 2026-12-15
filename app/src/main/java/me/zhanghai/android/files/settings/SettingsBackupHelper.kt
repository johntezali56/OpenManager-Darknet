/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.settings

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Pure Kotlin JSON backup and restore helper for OpenManager SharedPreferences.
 * Excludes device-local secrets and sensitive Vault/DeadMan/Update state.
 */
object SettingsBackupHelper {

    const val FORMAT_ID = "openmanager-backup"
    const val FORMAT_VERSION = 1

    private val EXCLUDED_SUBSTRINGS = listOf(
        "password",
        "passphrase",
        "secret",
        "token",
        "private_key",
        "vault",
        "biometric",
        "dead_man"
    )

    private val EXCLUDED_PREFIXES = listOf(
        "key_update_last_"
    )

    sealed class BackupEntry {
        data class BooleanValue(val value: Boolean) : BackupEntry()
        data class IntValue(val value: Int) : BackupEntry()
        data class LongValue(val value: Long) : BackupEntry()
        data class FloatValue(val value: Float) : BackupEntry()
        data class StringValue(val value: String) : BackupEntry()
        data class StringSetValue(val value: Set<String>) : BackupEntry()
    }

    data class ExportResult(
        val json: String,
        val count: Int,
        val skipped: Int
    )

    data class ParsedBackup(
        val appVersion: String,
        val exportedAtMs: Long,
        val entries: Map<String, BackupEntry>
    )

    fun isExcludedKey(key: String): Boolean {
        val lower = key.lowercase(Locale.ROOT)
        if (EXCLUDED_PREFIXES.any { lower.startsWith(it) }) return true
        return EXCLUDED_SUBSTRINGS.any { lower.contains(it) }
    }

    fun defaultBackupFileName(nowMs: Long = System.currentTimeMillis()): String {
        val dateStr = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(nowMs))
        return "OpenManager-backup-$dateStr.json"
    }

    fun exportToJson(
        prefs: Map<String, Any?>,
        appVersion: String,
        exportedAtMs: Long = System.currentTimeMillis()
    ): ExportResult {
        val prefsObj = JSONObject()
        var count = 0
        var skipped = 0

        for (key in prefs.keys.sorted()) {
            if (isExcludedKey(key)) {
                skipped++
                continue
            }
            val value = prefs[key]
            val entryObj = when (value) {
                is Boolean -> JSONObject().put("type", "boolean").put("value", value)
                is Int -> JSONObject().put("type", "int").put("value", value)
                is Long -> JSONObject().put("type", "long").put("value", value)
                is Float -> {
                    if (!value.isFinite()) {
                        skipped++
                        continue
                    }
                    JSONObject().put("type", "float").put("value", value.toDouble())
                }
                is String -> JSONObject().put("type", "string").put("value", value)
                is Set<*> -> {
                    val arr = JSONArray()
                    var valid = true
                    for (item in value.mapNotNull { it as? String }.sorted()) {
                        arr.put(item)
                    }
                    if (value.any { it !is String }) {
                        valid = false
                    }
                    if (!valid) {
                        skipped++
                        continue
                    }
                    JSONObject().put("type", "string_set").put("value", arr)
                }
                else -> {
                    skipped++
                    continue
                }
            }
            prefsObj.put(key, entryObj)
            count++
        }

        val root = JSONObject()
            .put("format", FORMAT_ID)
            .put("version", FORMAT_VERSION)
            .put("appVersion", appVersion)
            .put("exportedAt", exportedAtMs)
            .put("preferences", prefsObj)

        return ExportResult(
            json = root.toString(2),
            count = count,
            skipped = skipped
        )
    }

    fun parseBackupJson(json: String): ParsedBackup {
        val root = try {
            JSONObject(json)
        } catch (e: Exception) {
            throw IllegalArgumentException("Malformed backup JSON", e)
        }

        val format = root.optString("format", "")
        if (format != FORMAT_ID) {
            throw IllegalArgumentException("Unsupported backup format: $format")
        }
        val version = root.optInt("version", -1)
        if (version != FORMAT_VERSION) {
            throw IllegalArgumentException("Unsupported backup version: $version")
        }

        val prefsObj = root.optJSONObject("preferences")
            ?: throw IllegalArgumentException("Missing preferences object")

        val entries = LinkedHashMap<String, BackupEntry>()
        val keys = prefsObj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (isExcludedKey(key)) continue
            val item = prefsObj.optJSONObject(key)
                ?: throw IllegalArgumentException("Invalid preference entry for key: $key")
            val type = item.optString("type", "")
            if (!item.has("value") || item.isNull("value")) {
                throw IllegalArgumentException("Missing value for key: $key")
            }
            val parsed: BackupEntry = when (type) {
                "boolean" -> {
                    val v = item.opt("value")
                    if (v !is Boolean) throw IllegalArgumentException("Expected boolean for $key")
                    BackupEntry.BooleanValue(v)
                }
                "int" -> {
                    val v = item.opt("value")
                    if (v !is Number) throw IllegalArgumentException("Expected int for $key")
                    BackupEntry.IntValue(v.toInt())
                }
                "long" -> {
                    val v = item.opt("value")
                    if (v !is Number) throw IllegalArgumentException("Expected long for $key")
                    BackupEntry.LongValue(v.toLong())
                }
                "float" -> {
                    val v = item.opt("value")
                    if (v !is Number) throw IllegalArgumentException("Expected float for $key")
                    val f = v.toFloat()
                    if (!f.isFinite()) throw IllegalArgumentException("Non-finite float for $key")
                    BackupEntry.FloatValue(f)
                }
                "string" -> {
                    val v = item.opt("value")
                    if (v !is String) throw IllegalArgumentException("Expected string for $key")
                    BackupEntry.StringValue(v)
                }
                "string_set" -> {
                    val arr = item.optJSONArray("value")
                        ?: throw IllegalArgumentException("Expected string_set array for $key")
                    val set = LinkedHashSet<String>(arr.length())
                    for (i in 0 until arr.length()) {
                        val el = arr.opt(i)
                        if (el !is String) {
                            throw IllegalArgumentException("Non-string element in string_set for $key")
                        }
                        set.add(el)
                    }
                    BackupEntry.StringSetValue(set)
                }
                else -> throw IllegalArgumentException("Unsupported type '$type' for key: $key")
            }
            entries[key] = parsed
        }

        return ParsedBackup(
            appVersion = root.optString("appVersion", ""),
            exportedAtMs = root.optLong("exportedAt", 0L),
            entries = entries
        )
    }

    fun applyToEditor(
        entries: Map<String, BackupEntry>,
        editor: SharedPreferences.Editor
    ): Int {
        var applied = 0
        for ((key, entry) in entries) {
            if (isExcludedKey(key)) continue
            when (entry) {
                is BackupEntry.BooleanValue -> editor.putBoolean(key, entry.value)
                is BackupEntry.IntValue -> editor.putInt(key, entry.value)
                is BackupEntry.LongValue -> editor.putLong(key, entry.value)
                is BackupEntry.FloatValue -> editor.putFloat(key, entry.value)
                is BackupEntry.StringValue -> editor.putString(key, entry.value)
                is BackupEntry.StringSetValue -> editor.putStringSet(key, entry.value)
            }
            applied++
        }
        return applied
    }
}
