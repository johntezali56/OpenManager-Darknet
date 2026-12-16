/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.text

import java.util.Locale

/**
 * Suggestions while typing, as MT Manager shows them (users ag14379030653050290, a875): in XML
 * (AndroidManifest.xml, layouts) tag names after `<`, `android:` attributes, and the values of an
 * attribute inside its quotes (`android:debuggable="` → `true`, `false`); in Smali directives and
 * Dalvik opcodes. Pure Kotlin, so the rules are unit tested; [OmCodeLanguage] turns the result into
 * the editor's completion items on the editor's completion thread.
 */
object OmCompletionProvider {

    /**
     * One suggestion: [commit] replaces the last [prefixLength] characters before the cursor;
     * [label] is what the list shows and [detail] the hint on its right.
     */
    data class Suggestion(
        val label: String,
        val commit: String,
        val prefixLength: Int,
        val detail: String
    )

    /** At most this many suggestions: the list stays short and quick to draw. */
    const val MAX_SUGGESTIONS = 60

    /** At most this many characters before the cursor are looked at for the enclosing XML tag. */
    const val MAX_CONTEXT_CHARS = 4_000

    fun supports(language: SyntaxLanguage): Boolean =
        language == SyntaxLanguage.XML || language == SyntaxLanguage.SMALI

    /**
     * The suggestions at the end of [textBefore] (the text before the cursor: the current line,
     * with some lines before it for XML).
     */
    fun suggest(textBefore: CharSequence, language: SyntaxLanguage): List<Suggestion> = when (language) {
        SyntaxLanguage.XML -> suggestXml(textBefore)
        SyntaxLanguage.SMALI -> suggestSmali(currentLine(textBefore))
        else -> emptyList()
    }

    private fun currentLine(text: CharSequence): CharSequence {
        var i = text.length
        while (i > 0 && text[i - 1] != '\n' && text[i - 1] != '\r') i--
        return text.subSequence(i, text.length)
    }

    // ---------------------------------------------------------------- XML

    private const val NS = "android:"

    val MANIFEST_TAGS = listOf(
        "manifest", "application", "activity", "activity-alias", "service", "receiver", "provider",
        "uses-permission", "uses-permission-sdk-23", "permission", "uses-feature", "uses-sdk",
        "uses-library", "intent-filter", "action", "category", "data", "meta-data", "queries",
        "package", "intent", "grant-uri-permission", "path-permission", "instrumentation",
        "supports-screens", "property", "profileable"
    )

    private val BOOLEAN_VALUES = listOf("true", "false")

    /** `android:` attributes, most used first. */
    val ANDROID_ATTRIBUTES = listOf(
        "name", "label", "icon", "roundIcon", "theme", "exported", "enabled", "debuggable",
        "allowBackup", "permission", "protectionLevel", "usesCleartextTraffic",
        "requestLegacyExternalStorage", "enableOnBackInvokedCallback", "launchMode",
        "screenOrientation", "configChanges", "authorities", "grantUriPermissions", "process",
        "value", "resource", "versionCode", "versionName", "minSdkVersion", "targetSdkVersion",
        "maxSdkVersion", "compileSdkVersion", "required", "hardwareAccelerated", "largeHeap",
        "supportsRtl", "extractNativeLibs", "allowClearUserData", "persistent", "directBootAware",
        "foregroundServiceType", "taskAffinity", "excludeFromRecents", "noHistory",
        "windowSoftInputMode", "resizeableActivity", "supportsPictureInPicture", "multiprocess",
        "stateNotNeeded", "alwaysRetainTaskState", "clearTaskOnLaunch", "finishOnTaskLaunch",
        "allowTaskReparenting", "documentLaunchMode", "showWhenLocked", "turnScreenOn",
        "isolatedProcess", "stopWithTask", "syncable", "readPermission", "writePermission",
        "networkSecurityConfig", "fullBackupContent", "dataExtractionRules", "testOnly",
        "installLocation", "sharedUserId", "scheme", "host", "port", "path", "pathPrefix",
        "pathPattern", "mimeType", "priority", "description", "absListViewStyle", "layout_width",
        "layout_height", "id", "text", "textColor", "textSize", "background", "orientation",
        "gravity", "layout_gravity", "padding", "visibility", "src"
    )

    private val BOOLEAN_ATTRIBUTES = setOf(
        "debuggable", "allowBackup", "exported", "enabled", "usesCleartextTraffic",
        "requestLegacyExternalStorage", "enableOnBackInvokedCallback", "grantUriPermissions",
        "required", "hardwareAccelerated", "largeHeap", "supportsRtl", "extractNativeLibs",
        "allowClearUserData", "persistent", "directBootAware", "excludeFromRecents", "noHistory",
        "resizeableActivity", "supportsPictureInPicture", "multiprocess", "stateNotNeeded",
        "alwaysRetainTaskState", "clearTaskOnLaunch", "finishOnTaskLaunch",
        "allowTaskReparenting", "showWhenLocked", "turnScreenOn", "isolatedProcess",
        "stopWithTask", "syncable", "testOnly", "multiArch", "hasCode", "vmSafeMode",
        "allowAudioPlaybackCapture", "preserveLegacyExternalStorage", "shell"
    )

    private val ENUM_VALUES = mapOf(
        "launchMode" to listOf("standard", "singleTop", "singleTask", "singleInstance", "singleInstancePerTask"),
        "screenOrientation" to listOf(
            "unspecified", "portrait", "landscape", "sensor", "fullSensor", "user", "behind",
            "sensorPortrait", "sensorLandscape", "reversePortrait", "reverseLandscape", "nosensor",
            "userPortrait", "userLandscape", "fullUser", "locked"
        ),
        "protectionLevel" to listOf("normal", "dangerous", "signature", "signatureOrSystem"),
        "installLocation" to listOf("auto", "internalOnly", "preferExternal"),
        "documentLaunchMode" to listOf("intoExisting", "always", "none", "never"),
        "windowSoftInputMode" to listOf(
            "adjustResize", "adjustPan", "adjustNothing", "adjustUnspecified", "stateHidden",
            "stateVisible", "stateAlwaysHidden", "stateAlwaysVisible", "stateUnchanged"
        ),
        "configChanges" to listOf(
            "orientation", "screenSize", "keyboardHidden", "keyboard", "screenLayout",
            "smallestScreenSize", "uiMode", "locale", "layoutDirection", "density", "fontScale"
        ),
        "foregroundServiceType" to listOf(
            "dataSync", "mediaPlayback", "phoneCall", "location", "connectedDevice",
            "mediaProjection", "camera", "microphone", "health", "remoteMessaging",
            "shortService", "specialUse", "systemExempted"
        ),
        "layout_width" to listOf("match_parent", "wrap_content"),
        "layout_height" to listOf("match_parent", "wrap_content"),
        "orientation" to listOf("vertical", "horizontal"),
        "visibility" to listOf("visible", "invisible", "gone")
    )

    val PERMISSIONS = listOf(
        "INTERNET", "ACCESS_NETWORK_STATE", "ACCESS_WIFI_STATE", "READ_EXTERNAL_STORAGE",
        "WRITE_EXTERNAL_STORAGE", "MANAGE_EXTERNAL_STORAGE", "POST_NOTIFICATIONS",
        "FOREGROUND_SERVICE", "WAKE_LOCK", "RECEIVE_BOOT_COMPLETED", "VIBRATE", "CAMERA",
        "RECORD_AUDIO", "ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION",
        "ACCESS_BACKGROUND_LOCATION", "READ_CONTACTS", "WRITE_CONTACTS", "READ_PHONE_STATE",
        "CALL_PHONE", "READ_SMS", "SEND_SMS", "RECEIVE_SMS", "BLUETOOTH", "BLUETOOTH_ADMIN",
        "BLUETOOTH_CONNECT", "BLUETOOTH_SCAN", "READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO",
        "READ_MEDIA_AUDIO", "REQUEST_INSTALL_PACKAGES", "REQUEST_DELETE_PACKAGES",
        "QUERY_ALL_PACKAGES", "SYSTEM_ALERT_WINDOW", "USE_BIOMETRIC", "USE_FINGERPRINT",
        "NFC", "CHANGE_WIFI_STATE", "SCHEDULE_EXACT_ALARM", "USE_EXACT_ALARM",
        "FOREGROUND_SERVICE_DATA_SYNC", "FOREGROUND_SERVICE_MEDIA_PLAYBACK",
        "REQUEST_IGNORE_BATTERY_OPTIMIZATIONS", "READ_CALENDAR", "WRITE_CALENDAR",
        "WRITE_SETTINGS", "ACCESS_NOTIFICATION_POLICY", "BODY_SENSORS", "GET_ACCOUNTS"
    ).map { "android.permission.$it" }

    private val PERMISSION_TAGS = setOf("uses-permission", "uses-permission-sdk-23", "permission")

    private fun suggestXml(text: CharSequence): List<Suggestion> {
        val from = (text.length - MAX_CONTEXT_CHARS).coerceAtLeast(0)
        val open = lastIndexOf(text, '<', from)
        if (open < 0 || lastIndexOf(text, '>', from) > open) return emptyList()
        // Inside a tag: its name, then attributes and their values.
        var i = open + 1
        val n = text.length
        val nameStart = i
        while (i < n && isXmlNameChar(text[i])) i++
        if (i == n) {
            // Still typing the tag name ("<", "<us").
            val prefix = text.subSequence(nameStart, n).toString()
            return match(MANIFEST_TAGS, prefix) { tag -> Suggestion(tag, tag, prefix.length, "<$tag>") }
        }
        val tag = text.subSequence(nameStart, i).toString()
        // "<?xml", "<!-- …", "</tag": no attributes to suggest.
        if (tag.isEmpty()) return emptyList()
        // Walk the attributes up to the cursor to know if it is inside quotes, and whose.
        var attribute = ""
        var quote = 0.toChar()
        var valueStart = -1
        var wordStart = -1
        while (i < n) {
            val c = text[i]
            if (quote != 0.toChar()) {
                if (c == quote) {
                    quote = 0.toChar()
                    valueStart = -1
                }
            } else if (c == '"' || c == '\'') {
                if (wordStart >= 0) attribute = text.subSequence(wordStart, i).toString()
                wordStart = -1
                quote = c
                valueStart = i + 1
            } else if (isXmlNameChar(c)) {
                if (wordStart < 0) wordStart = i
            } else {
                if (wordStart >= 0) attribute = text.subSequence(wordStart, i).toString()
                wordStart = -1
            }
            i++
        }
        if (quote != 0.toChar()) {
            val value = text.subSequence(valueStart, n).toString()
            return suggestValues(tag, attribute, value)
        }
        if (wordStart < 0) return emptyList()
        val word = text.subSequence(wordStart, n).toString()
        return suggestAttributes(word)
    }

    private fun suggestAttributes(word: String): List<Suggestion> {
        if (word.isEmpty()) return emptyList()
        val out = ArrayList<Suggestion>()
        // "a" → "android:" itself first, as in MT Manager.
        if (NS.startsWith(word, ignoreCase = true) && word.length < NS.length) {
            out += Suggestion(NS, NS, word.length, "xmlns:android")
        }
        val full = word.startsWith(NS, ignoreCase = true)
        val local = if (full) word.substring(NS.length) else word
        // The local name first ("a" → android:allowBackup, android:absListViewStyle…), then the
        // rest that only match through the "android:" prefix.
        for (pass in 0..1) {
            if (pass == 1 && full) break
            for (name in ANDROID_ATTRIBUTES) {
                val attr = NS + name
                val hit = if (pass == 0) {
                    name.startsWith(local, ignoreCase = true)
                } else {
                    attr.startsWith(word, ignoreCase = true) && !name.startsWith(local, ignoreCase = true)
                }
                if (!hit || attr.equals(word, ignoreCase = true)) continue
                out += Suggestion(attr, attr, word.length, attributeHint(name))
                if (out.size >= MAX_SUGGESTIONS) return out
            }
        }
        return out
    }

    private fun attributeHint(name: String): String = when {
        name in BOOLEAN_ATTRIBUTES -> "boolean"
        name in ENUM_VALUES -> "enum"
        else -> "attr"
    }

    private fun suggestValues(tag: String, attribute: String, value: String): List<Suggestion> {
        val name = if (attribute.startsWith(NS)) attribute.substring(NS.length) else return emptyList()
        if (name == "name" && tag in PERMISSION_TAGS) {
            val out = ArrayList<Suggestion>()
            for (permission in PERMISSIONS) {
                val short = permission.substring("android.permission.".length)
                val hit = permission.startsWith(value, ignoreCase = true) || short.startsWith(value, ignoreCase = true)
                if (!hit || permission == value) continue
                out += Suggestion(permission, permission, value.length, "permission")
                if (out.size >= MAX_SUGGESTIONS) break
            }
            return out
        }
        // configChanges and windowSoftInputMode take flags joined by '|': complete the last one.
        val part = value.substringAfterLast('|')
        val values = when (name) {
            in BOOLEAN_ATTRIBUTES -> BOOLEAN_VALUES
            in ENUM_VALUES -> ENUM_VALUES.getValue(name)
            else -> return emptyList()
        }
        return match(values, part) { v -> Suggestion(v, v, part.length, NS + name) }
    }

    private fun isXmlNameChar(c: Char): Boolean =
        c.isLetterOrDigit() || c == '_' || c == '-' || c == ':' || c == '.'

    private fun lastIndexOf(text: CharSequence, c: Char, from: Int): Int {
        var i = text.length - 1
        while (i >= from) {
            if (text[i] == c) return i
            i--
        }
        return -1
    }

    // ---------------------------------------------------------------- Smali

    val SMALI_DIRECTIVES = listOf(
        ".class", ".super", ".implements", ".source", ".field", ".end field", ".method",
        ".end method", ".registers", ".locals", ".param", ".end param", ".annotation",
        ".end annotation", ".subannotation", ".end subannotation", ".enum", ".line", ".prologue",
        ".epilogue", ".local", ".end local", ".restart local", ".catch", ".catchall",
        ".array-data", ".end array-data", ".packed-switch", ".end packed-switch",
        ".sparse-switch", ".end sparse-switch"
    )

    val SMALI_OPCODES = listOf(
        "const-string", "const/4", "const/16", "const", "const/high16", "const-wide",
        "const-wide/16", "const-class", "invoke-virtual", "invoke-static", "invoke-direct",
        "invoke-interface", "invoke-super", "invoke-virtual/range", "invoke-static/range",
        "invoke-direct/range", "invoke-interface/range", "invoke-polymorphic", "invoke-custom",
        "return-void", "return-object", "return", "return-wide", "move-result-object",
        "move-result", "move-result-wide", "move", "move-object", "move-wide", "move-exception",
        "if-eqz", "if-nez", "if-ltz", "if-gez", "if-gtz", "if-lez", "if-eq", "if-ne", "if-lt",
        "if-ge", "if-gt", "if-le", "goto", "goto/16", "goto/32", "new-instance", "new-array",
        "check-cast", "instance-of", "array-length", "throw", "nop", "monitor-enter",
        "monitor-exit", "sget-object", "sget", "sget-boolean", "sget-wide", "sput-object", "sput",
        "sput-boolean", "iget-object", "iget", "iget-boolean", "iget-wide", "iput-object", "iput",
        "iput-boolean", "iput-wide", "aget", "aget-object", "aput", "aput-object",
        "fill-array-data", "packed-switch", "sparse-switch", "cmp-long", "cmpl-float",
        "add-int", "add-int/lit8", "add-int/2addr", "sub-int", "mul-int", "div-int", "rem-int",
        "and-int", "or-int", "xor-int", "int-to-long", "int-to-float", "long-to-int",
        "float-to-int", "int-to-char", "int-to-byte", "neg-int", "not-int"
    )

    private fun suggestSmali(line: CharSequence): List<Suggestion> {
        var start = line.length
        while (start > 0 && isSmaliWordChar(line[start - 1])) start--
        val word = line.subSequence(start, line.length).toString()
        if (word.isEmpty()) return emptyList()
        // Only the first word of a line: a directive or an instruction, not a register or class.
        for (k in 0 until start) if (!line[k].isWhitespace()) return emptyList()
        val list = if (word.startsWith('.')) SMALI_DIRECTIVES else SMALI_OPCODES
        val detail = if (word.startsWith('.')) "directive" else "opcode"
        return match(list, word) { s -> Suggestion(s, s, word.length, detail) }
    }

    private fun isSmaliWordChar(c: Char): Boolean =
        c.isLetterOrDigit() || c == '.' || c == '-' || c == '/' || c == '_'

    // ----------------------------------------------------------------

    /** The [candidates] starting with [prefix] (case-insensitive), the exact match left out. */
    private inline fun match(
        candidates: List<String>, prefix: String, make: (String) -> Suggestion
    ): List<Suggestion> {
        val out = ArrayList<Suggestion>()
        val lower = prefix.lowercase(Locale.ROOT)
        for (c in candidates) {
            if (!c.lowercase(Locale.ROOT).startsWith(lower) || c == prefix) continue
            out += make(c)
            if (out.size >= MAX_SUGGESTIONS) break
        }
        return out
    }
}
