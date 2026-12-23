/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.extensions

import me.zhanghai.android.files.theme.custom.OpenManagerPalette
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.Locale

/** The package, manifest or registry does not follow the schema. */
class OmFormatException(message: String) : Exception(message)

const val OM_SCHEMA_VERSION = 1
const val OM_FORMAT_PLUGIN = "omplugin"
const val OM_FORMAT_THEME = "omtheme"

object OmPermission {
    const val TERMINAL_EXEC = "terminal.exec"
    const val FILE_READ = "file.read"
    const val EDITOR_SELECTION = "editor.selection"
    const val NETWORK_HTTPS = "network.https"
    const val CLIPBOARD_WRITE = "clipboard.write"

    val ALL = setOf(TERMINAL_EXEC, FILE_READ, EDITOR_SELECTION, NETWORK_HTTPS, CLIPBOARD_WRITE)
}

object OmActionType {
    const val FILE_ACTION = "file_action"
    const val EDITOR_SELECTION = "editor_selection"

    val ALL = setOf(FILE_ACTION, EDITOR_SELECTION)
}

object OmRunnerKind {
    const val TERMINAL_COMMAND = "terminal_command"
    const val HTTP_TRANSLATE = "http_translate"
    const val COPY_TRANSFORMED = "copy_transformed"
    const val OPEN_URL = "open_url"

    val ALL = setOf(TERMINAL_COMMAND, HTTP_TRANSLATE, COPY_TRANSFORMED, OPEN_URL)
}

object OmThemeMode {
    const val DARK = "dark"
    const val LIGHT = "light"
    const val AMOLED = "amoled"
    const val ANY = "any"

    val ALL = setOf(DARK, LIGHT, AMOLED, ANY)
}

data class OmRunner(
    val kind: String,
    val commandTemplate: String? = null,
    val cwd: String? = null,
    val endpoint: String? = null,
    val defaultTargetLang: String? = null,
    val timeoutMs: Int = DEFAULT_TIMEOUT_MS,
    val transform: String? = null,
    val urlTemplate: String? = null
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("kind", kind)
        // JSONObject.put(name, null) removes the key, so absent options stay absent.
        put("commandTemplate", commandTemplate)
        put("cwd", cwd)
        put("endpoint", endpoint)
        put("defaultTargetLang", defaultTargetLang)
        put("timeoutMs", timeoutMs)
        put("transform", transform)
        put("urlTemplate", urlTemplate)
    }

    companion object {
        const val MIN_TIMEOUT_MS = 1_000
        const val MAX_TIMEOUT_MS = 10_000
        const val DEFAULT_TIMEOUT_MS = 5_000

        fun fromJson(json: JSONObject) = OmRunner(
            kind = json.requireString("kind"),
            commandTemplate = json.stringOrNull("commandTemplate"),
            cwd = json.stringOrNull("cwd"),
            endpoint = json.stringOrNull("endpoint"),
            defaultTargetLang = json.stringOrNull("defaultTargetLang"),
            timeoutMs = (json.longOrNull("timeoutMs") ?: DEFAULT_TIMEOUT_MS.toLong())
                .coerceIn(MIN_TIMEOUT_MS.toLong(), MAX_TIMEOUT_MS.toLong()).toInt(),
            transform = json.stringOrNull("transform"),
            urlTemplate = json.stringOrNull("urlTemplate")
        )
    }
}

data class OmPluginAction(
    val id: String,
    val type: String,
    val title: String,
    /** Lowercase, without the dot. Empty (or `"*"`) means any file. */
    val extensions: List<String> = emptyList(),
    val icon: String = "",
    val runner: OmRunner
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("type", type)
        put("title", title)
        put("extensions", JSONArray(extensions))
        put("icon", icon)
        put("runner", runner.toJson())
    }

    companion object {
        fun fromJson(json: JSONObject) = OmPluginAction(
            id = json.requireString("id"),
            type = json.requireString("type"),
            title = json.requireString("title"),
            extensions = json.stringList("extensions"),
            icon = json.stringOrNull("icon").orEmpty(),
            runner = OmRunner.fromJson(
                json.opt("runner") as? JSONObject ?: throw OmFormatException("Missing \"runner\"")
            )
        )
    }
}

object OmSettingType {
    const val STRING = "string"
    const val BOOL = "bool"
    const val SELECT = "select"
    const val INT = "int"

    val ALL = setOf(STRING, BOOL, SELECT, INT)
}

data class OmPluginSetting(
    val key: String,
    val title: String,
    val type: String = OmSettingType.STRING,
    val defaultValue: String = "",
    val options: List<String> = emptyList(),
    val description: String = ""
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("key", key)
        put("title", title)
        put("type", type)
        put("defaultValue", defaultValue)
        if (options.isNotEmpty()) put("options", JSONArray(options))
        if (description.isNotEmpty()) put("description", description)
    }

    companion object {
        fun fromJson(json: JSONObject) = OmPluginSetting(
            key = json.requireString("key"),
            title = json.requireString("title"),
            type = json.stringOrNull("type") ?: OmSettingType.STRING,
            defaultValue = json.stringOrNull("defaultValue").orEmpty(),
            options = json.stringList("options"),
            description = json.stringOrNull("description").orEmpty()
        )
    }
}

data class OmPluginManifest(
    val id: String,
    val name: String,
    val version: String,
    val author: String,
    val description: String,
    val permissions: List<String>,
    val actions: List<OmPluginAction>,
    val format: String = OM_FORMAT_PLUGIN,
    val schemaVersion: Int = OM_SCHEMA_VERSION,
    val category: String = "",
    val icon: String = "",
    val screenshots: List<String> = emptyList(),
    val settings: List<OmPluginSetting> = emptyList()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("format", format)
        put("schemaVersion", schemaVersion)
        put("id", id)
        put("name", name)
        put("version", version)
        put("author", author)
        put("description", description)
        put("permissions", JSONArray(permissions))
        put("actions", JSONArray().apply { actions.forEach { put(it.toJson()) } })
        if (category.isNotEmpty()) put("category", category)
        if (icon.isNotEmpty()) put("icon", icon)
        if (screenshots.isNotEmpty()) put("screenshots", JSONArray(screenshots))
        if (settings.isNotEmpty()) put("settings", JSONArray().apply { settings.forEach { put(it.toJson()) } })
    }

    companion object {
        /** Reads the fields only: [OmPackageSecurity.validatePluginManifest] decides if they are allowed. */
        fun fromJson(json: JSONObject) = OmPluginManifest(
            id = json.requireString("id"),
            name = json.requireString("name"),
            version = json.requireString("version"),
            author = json.stringOrNull("author").orEmpty(),
            description = json.stringOrNull("description").orEmpty(),
            permissions = json.stringList("permissions"),
            actions = json.objectList("actions").map { OmPluginAction.fromJson(it) },
            format = json.requireString("format"),
            schemaVersion = json.requireInt("schemaVersion"),
            category = json.stringOrNull("category").orEmpty(),
            icon = json.stringOrNull("icon").orEmpty(),
            screenshots = json.stringList("screenshots"),
            settings = json.objectList("settings").map { OmPluginSetting.fromJson(it) }
        )

        fun parse(text: String): OmPluginManifest = fromJson(OmJson.parseObject(text))
    }
}

/** Overrides of [OpenManagerPalette]; `null` keeps the built-in color. Names are the manifest's tokens. */
data class OmThemeColors(
    val accent: Int? = null,
    val toolbarBg: Int? = null,
    val appBarBg: Int? = null,
    val activePanelBg: Int? = null,
    val inactivePanelBg: Int? = null,
    val paneDivider: Int? = null,
    val bottomBarBg: Int? = null,
    val drawerBg: Int? = null,
    val drawerHeaderBg: Int? = null,
    val drawerCircleBg: Int? = null,
    val dialogBg: Int? = null,
    val cardBg: Int? = null,
    val screenBg: Int? = null,
    val textPrimary: Int? = null,
    val filePrimaryText: Int? = null,
    val textSecondary: Int? = null,
    val iconTint: Int? = null,
    val drawerIconTint: Int? = null,
    val dividerLineColor: Int? = null
) {
    fun applyTo(palette: OpenManagerPalette): OpenManagerPalette = palette.copy(
        // Dark status bar icons follow the toolbar behind them.
        isLightStatusBar = toolbarBg?.let { isLight(it) } ?: palette.isLightStatusBar,
        accentColor = accent ?: palette.accentColor,
        toolbarBg = toolbarBg ?: palette.toolbarBg,
        appBarBg = appBarBg ?: palette.appBarBg,
        activePanelBg = activePanelBg ?: palette.activePanelBg,
        inactivePanelBg = inactivePanelBg ?: palette.inactivePanelBg,
        paneDivider = paneDivider ?: palette.paneDivider,
        bottomBarBg = bottomBarBg ?: palette.bottomBarBg,
        drawerBg = drawerBg ?: palette.drawerBg,
        drawerHeaderBg = drawerHeaderBg ?: palette.drawerHeaderBg,
        drawerCircleBg = drawerCircleBg ?: palette.drawerCircleBg,
        dialogBg = dialogBg ?: palette.dialogBg,
        cardBg = cardBg ?: palette.cardBg,
        screenBg = screenBg ?: palette.screenBg,
        textPrimary = textPrimary ?: palette.textPrimary,
        filePrimaryText = filePrimaryText ?: palette.filePrimaryText,
        textSecondary = textSecondary ?: palette.textSecondary,
        iconTint = iconTint ?: palette.iconTint,
        drawerIconTint = drawerIconTint ?: palette.drawerIconTint,
        dividerLineColor = dividerLineColor ?: palette.dividerLineColor
    )

    /**
     * [applyTo] for a theme made for [mode]. A dark theme on a light app starts from the built-in
     * dark palette, so the tokens it leaves out do not end up as dark text on its dark background.
     */
    fun applyTo(palette: OpenManagerPalette, mode: String): OpenManagerPalette {
        val base = when (mode) {
            OmThemeMode.DARK ->
                if (palette.isDark && !palette.isAmoled) palette else OpenManagerPalette.compute(true, false, palette.accentColor)
            OmThemeMode.AMOLED ->
                if (palette.isAmoled) palette else OpenManagerPalette.compute(true, true, palette.accentColor)
            OmThemeMode.LIGHT ->
                if (!palette.isDark) palette else OpenManagerPalette.compute(false, false, palette.accentColor)
            else -> palette
        }
        return applyTo(base)
    }

    companion object {
        val TOKENS = setOf(
            "accent", "toolbarBg", "appBarBg", "activePanelBg", "inactivePanelBg", "paneDivider",
            "bottomBarBg", "drawerBg", "drawerHeaderBg", "drawerCircleBg", "dialogBg", "cardBg",
            "screenBg", "textPrimary", "filePrimaryText", "textSecondary", "iconTint",
            "drawerIconTint", "dividerLineColor"
        )

        private val COLOR = Regex("#(?:[0-9a-fA-F]{6}|[0-9a-fA-F]{8})")

        /** `#RRGGBB` or `#AARRGGBB` as a color int, or `null` if it is neither. */
        fun parseColor(text: String): Int? {
            if (!COLOR.matches(text)) return null
            val value = text.substring(1).toLong(16)
            return (if (text.length == 7) value or 0xFF000000L else value).toInt()
        }

        fun fromMap(colors: Map<String, String>): OmThemeColors {
            fun color(token: String) = colors[token]?.let { parseColor(it) }
            return OmThemeColors(
                accent = color("accent"),
                toolbarBg = color("toolbarBg"),
                appBarBg = color("appBarBg"),
                activePanelBg = color("activePanelBg"),
                inactivePanelBg = color("inactivePanelBg"),
                paneDivider = color("paneDivider"),
                bottomBarBg = color("bottomBarBg"),
                drawerBg = color("drawerBg"),
                drawerHeaderBg = color("drawerHeaderBg"),
                drawerCircleBg = color("drawerCircleBg"),
                dialogBg = color("dialogBg"),
                cardBg = color("cardBg"),
                screenBg = color("screenBg"),
                textPrimary = color("textPrimary"),
                filePrimaryText = color("filePrimaryText"),
                textSecondary = color("textSecondary"),
                iconTint = color("iconTint"),
                drawerIconTint = color("drawerIconTint"),
                dividerLineColor = color("dividerLineColor")
            )
        }

        private fun isLight(color: Int): Boolean {
            val r = (color shr 16) and 0xFF
            val g = (color shr 8) and 0xFF
            val b = color and 0xFF
            return (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255.0 > 0.55
        }
    }
}

data class OmThemeManifest(
    val id: String,
    val name: String,
    val version: String,
    val author: String,
    val description: String,
    val mode: String,
    /** Token to `#RRGGBB`/`#AARRGGBB`, as written in the manifest. */
    val colors: Map<String, String>,
    /** Slot to the image's path inside the package. */
    val icons: Map<String, String>,
    val format: String = OM_FORMAT_THEME,
    val schemaVersion: Int = OM_SCHEMA_VERSION
) {
    val themeColors: OmThemeColors by lazy(LazyThreadSafetyMode.PUBLICATION) { OmThemeColors.fromMap(colors) }

    fun toJson(): JSONObject = JSONObject().apply {
        put("format", format)
        put("schemaVersion", schemaVersion)
        put("id", id)
        put("name", name)
        put("version", version)
        put("author", author)
        put("description", description)
        put("mode", mode)
        put("colors", JSONObject().apply { colors.forEach { (key, value) -> put(key, value) } })
        put("icons", JSONObject().apply { icons.forEach { (key, value) -> put(key, value) } })
    }

    companion object {
        /** Reads the fields only: [OmPackageSecurity.validateThemeManifest] decides if they are allowed. */
        fun fromJson(json: JSONObject) = OmThemeManifest(
            id = json.requireString("id"),
            name = json.requireString("name"),
            version = json.requireString("version"),
            author = json.stringOrNull("author").orEmpty(),
            description = json.stringOrNull("description").orEmpty(),
            mode = json.stringOrNull("mode") ?: OmThemeMode.ANY,
            colors = json.stringMap("colors"),
            icons = json.stringMap("icons"),
            format = json.requireString("format"),
            schemaVersion = json.requireInt("schemaVersion")
        )

        fun parse(text: String): OmThemeManifest = fromJson(OmJson.parseObject(text))
    }
}

data class OmRegistryItem(
    val format: String,
    val id: String,
    val name: String,
    val version: String,
    val author: String,
    val description: String,
    val downloadUrl: String,
    /** 64 lowercase hex characters, or `null` if the repository does not publish it. */
    val sha256: String?,
    val sizeBytes: Long,
    val permissions: List<String>,
    val tags: List<String>,
    val category: String = "",
    val iconUrl: String? = null,
    val screenshots: List<String> = emptyList(),
    val settings: List<OmPluginSetting> = emptyList()
) {
    val isPlugin: Boolean get() = format == OM_FORMAT_PLUGIN

    val displayCategory: String
        get() = category.ifBlank { if (isPlugin) "Plugins" else "Themes" }

    fun matches(query: String): Boolean {
        val needle = query.trim()
        return needle.isEmpty() || name.contains(needle, true) || id.contains(needle, true) ||
            author.contains(needle, true) || description.contains(needle, true) ||
            displayCategory.contains(needle, true) ||
            tags.any { it.contains(needle, true) }
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("format", format)
        put("id", id)
        put("name", name)
        put("version", version)
        put("author", author)
        put("description", description)
        put("downloadUrl", downloadUrl)
        put("sha256", sha256)
        put("sizeBytes", sizeBytes)
        put("permissions", JSONArray(permissions))
        put("tags", JSONArray(tags))
        if (category.isNotEmpty()) put("category", category)
        if (iconUrl != null) put("iconUrl", iconUrl)
        if (screenshots.isNotEmpty()) put("screenshots", JSONArray(screenshots))
        if (settings.isNotEmpty()) put("settings", JSONArray().apply { settings.forEach { put(it.toJson()) } })
    }

    companion object {
        private val SHA256 = Regex("[0-9a-f]{64}")

        fun fromJson(json: JSONObject): OmRegistryItem {
            val format = json.requireString("format")
            if (format != OM_FORMAT_PLUGIN && format != OM_FORMAT_THEME) {
                throw OmFormatException("Unknown format \"$format\"")
            }
            val id = json.requireString("id")
            if (!OmPackageSecurity.isValidId(id)) throw OmFormatException("Invalid id \"$id\"")
            val downloadUrl = json.requireString("downloadUrl")
            if (!OmPackageSecurity.isSafeHttpsUrl(downloadUrl)) {
                throw OmFormatException("Download address not allowed: $downloadUrl")
            }
            val sha256 = json.stringOrNull("sha256")?.trim()?.lowercase(Locale.ROOT)?.ifEmpty { null }
            // A broken checksum is not the same as none: never install that item as "unverified".
            if (sha256 != null && !SHA256.matches(sha256)) throw OmFormatException("Invalid sha256 of $id")
            val iconUrl = json.stringOrNull("iconUrl")?.trim()?.takeIf { OmPackageSecurity.isSafeHttpsUrl(it) }
            val screenshots = json.stringList("screenshots")
                .filter { OmPackageSecurity.isSafeHttpsUrl(it) }
                .take(8)
            val settings = json.objectList("settings").mapNotNull { obj ->
                runCatching { OmPluginSetting.fromJson(obj) }.getOrNull()
            }.take(24)
            return OmRegistryItem(
                format = format,
                id = id,
                name = json.requireString("name"),
                version = json.requireString("version"),
                author = json.stringOrNull("author").orEmpty(),
                description = json.stringOrNull("description").orEmpty(),
                downloadUrl = downloadUrl,
                sha256 = sha256,
                sizeBytes = (json.longOrNull("sizeBytes") ?: 0L).coerceAtLeast(0L),
                permissions = json.stringList("permissions").filter { it in OmPermission.ALL },
                tags = json.stringList("tags").take(16),
                category = json.stringOrNull("category").orEmpty().trim().take(32),
                iconUrl = iconUrl,
                screenshots = screenshots,
                settings = settings
            )
        }
    }
}

data class OmRegistry(
    val name: String,
    val description: String,
    val homepage: String,
    val items: List<OmRegistryItem>,
    /** Entries left out because they were not valid; the rest of the repository still works. */
    val skippedItems: Int = 0,
    val schemaVersion: Int = OM_SCHEMA_VERSION
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("schemaVersion", schemaVersion)
        put("name", name)
        put("description", description)
        put("homepage", homepage)
        put("items", JSONArray().apply { items.forEach { put(it.toJson()) } })
    }

    companion object {
        const val MAX_ITEMS = 1_000

        fun fromJson(json: JSONObject): OmRegistry {
            val schemaVersion = json.requireInt("schemaVersion")
            if (schemaVersion != OM_SCHEMA_VERSION) {
                throw OmFormatException("Unsupported schemaVersion $schemaVersion")
            }
            val array = json.opt("items") as? JSONArray ?: throw OmFormatException("Missing \"items\"")
            val items = ArrayList<OmRegistryItem>()
            val seen = HashSet<String>()
            val count = minOf(array.length(), MAX_ITEMS)
            for (i in 0 until count) {
                val item = try {
                    (array.opt(i) as? JSONObject)?.let { OmRegistryItem.fromJson(it) }
                } catch (_: OmFormatException) {
                    null
                }
                if (item != null && seen.add(item.format + "/" + item.id)) items.add(item)
            }
            return OmRegistry(
                name = json.stringOrNull("name").orEmpty(),
                description = json.stringOrNull("description").orEmpty(),
                homepage = json.stringOrNull("homepage")?.takeIf { OmPackageSecurity.isSafeHttpsUrl(it) }.orEmpty(),
                items = items,
                skippedItems = array.length() - items.size,
                schemaVersion = schemaVersion
            )
        }

        fun parse(text: String): OmRegistry = fromJson(OmJson.parseObject(text))
    }
}

/** Strict reads on top of `org.json`, whose Android version turns numbers and `null` into strings. */
object OmJson {
    fun parseObject(text: String): JSONObject = try {
        JSONObject(text.removePrefix("﻿"))
    } catch (e: JSONException) {
        throw OmFormatException("Invalid JSON: ${e.message}")
    } catch (_: StackOverflowError) {
        // org.json is recursive and Android's has no depth limit: a file made of a million "[".
        throw OmFormatException("JSON nested too deep")
    }
}

internal fun JSONObject.stringOrNull(key: String): String? = when (val value = opt(key)) {
    null, JSONObject.NULL -> null
    is String -> value
    else -> throw OmFormatException("\"$key\" must be a string")
}

internal fun JSONObject.requireString(key: String): String =
    stringOrNull(key) ?: throw OmFormatException("Missing \"$key\"")

internal fun JSONObject.longOrNull(key: String): Long? = when (val value = opt(key)) {
    null, JSONObject.NULL -> null
    is Number -> value.toLong()
    else -> throw OmFormatException("\"$key\" must be a number")
}

internal fun JSONObject.requireInt(key: String): Int =
    longOrNull(key)?.coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong())?.toInt()
        ?: throw OmFormatException("Missing \"$key\"")

internal fun JSONObject.stringList(key: String): List<String> = arrayOrNull(key)?.let { array ->
    List(array.length()) { i ->
        array.opt(i) as? String ?: throw OmFormatException("\"$key\" must be a list of strings")
    }
}.orEmpty()

internal fun JSONObject.objectList(key: String): List<JSONObject> = arrayOrNull(key)?.let { array ->
    List(array.length()) { i ->
        array.opt(i) as? JSONObject ?: throw OmFormatException("\"$key\" must be a list of objects")
    }
}.orEmpty()

internal fun JSONObject.stringMap(key: String): Map<String, String> {
    val json = when (val value = opt(key)) {
        null, JSONObject.NULL -> return emptyMap()
        is JSONObject -> value
        else -> throw OmFormatException("\"$key\" must be an object")
    }
    val result = LinkedHashMap<String, String>()
    for (name in json.keys()) {
        result[name] = json.requireString(name)
    }
    return result
}

private fun JSONObject.arrayOrNull(key: String): JSONArray? = when (val value = opt(key)) {
    null, JSONObject.NULL -> null
    is JSONArray -> value
    else -> throw OmFormatException("\"$key\" must be a list")
}
