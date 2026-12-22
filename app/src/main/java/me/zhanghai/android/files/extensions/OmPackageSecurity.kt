/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.extensions

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.URISyntaxException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/** A package, manifest, command or address was refused because it is not safe. */
open class OmSecurityException(message: String) : Exception(message)

/** The file is not the one whose SHA-256 was published. */
class OmChecksumException : OmSecurityException("SHA-256 does not match")

/** A checked package: exactly one of [plugin] and [theme] is set. */
class OmPackage(
    val plugin: OmPluginManifest?,
    val theme: OmThemeManifest?,
    /** Path to content of every file, already within the limits. */
    val entries: Map<String, ByteArray>
) {
    val id: String get() = plugin?.id ?: theme!!.id
}

/** Every check of the extension engine. No Android classes, so it is tested on the JVM as is. */
object OmPackageSecurity {
    const val MANIFEST_NAME = "manifest.json"

    const val PLUGIN_MAX_ENTRIES = 64
    const val PLUGIN_MAX_BYTES = 4L * 1024 * 1024
    const val THEME_MAX_ENTRIES = 128
    const val THEME_MAX_BYTES = 8L * 1024 * 1024

    private const val MAX_COMPRESSION_RATIO = 50L
    private const val MAX_ENTRY_NAME = 200
    /** Room for the headers of a package whose files are stored without compression. */
    private const val ZIP_OVERHEAD = 256L * 1024

    private val ID = Regex("^[a-z0-9._-]{3,80}$")
    private val ACTION_ID = Regex("^[A-Za-z0-9._-]{1,80}$")
    private val VERSION = Regex("^[0-9A-Za-z.+_-]{1,40}$")
    private val EXTENSION = Regex("^(?:[a-z0-9_+-]{1,16}|\\*)$")
    private val ICON_NAME = Regex("^[a-z0-9_-]{0,40}$")
    private val ICON_SLOT = Regex("^[a-z0-9_]{1,40}$")
    private val LANGUAGE = Regex("^[A-Za-z]{2,3}(?:-[A-Za-z0-9]{2,8})?$")

    val TRANSFORMS = setOf(
        "uppercase", "lowercase", "trim", "base64_encode", "base64_decode", "url_encode",
        "url_decode", "sha256"
    )

    // region Packages

    /** Largest file worth reading: anything bigger cannot be a valid package. */
    const val MAX_PACKAGE_FILE_BYTES = THEME_MAX_BYTES + ZIP_OVERHEAD

    /**
     * Checks a whole `.omplugin`/`.omtheme` in memory (checksum, ZIP, manifest and images) before
     * anything of it is written to storage.
     */
    fun readPackage(zipBytes: ByteArray, expectedSha256: String? = null): OmPackage {
        if (expectedSha256 != null) verifySha256(zipBytes, expectedSha256)
        val entries = readZip(zipBytes, THEME_MAX_ENTRIES, THEME_MAX_BYTES)
        val manifestBytes = entries[MANIFEST_NAME] ?: throw OmFormatException("$MANIFEST_NAME is missing")
        val json = OmJson.parseObject(decodeUtf8(manifestBytes) ?: throw OmFormatException("$MANIFEST_NAME is not UTF-8"))
        return when (val format = json.requireString("format")) {
            OM_FORMAT_PLUGIN -> {
                if (entries.size > PLUGIN_MAX_ENTRIES || entries.values.sumOf { it.size.toLong() } > PLUGIN_MAX_BYTES) {
                    throw OmSecurityException("The plugin is too big")
                }
                val manifest = OmPluginManifest.fromJson(json)
                validatePluginManifest(manifest)
                OmPackage(manifest, null, entries)
            }
            OM_FORMAT_THEME -> {
                val manifest = OmThemeManifest.fromJson(json)
                validateThemeManifest(manifest)
                for ((slot, path) in manifest.icons) {
                    val image = entries[path] ?: throw OmFormatException("Icon \"$slot\" is missing: $path")
                    if (!isPngOrWebp(image)) throw OmFormatException("Icon \"$slot\" is not a PNG or WebP image")
                }
                OmPackage(null, manifest, entries)
            }
            else -> throw OmFormatException("Unknown format \"$format\"")
        }
    }

    private fun isPngOrWebp(bytes: ByteArray): Boolean {
        fun ascii(offset: Int, text: String) =
            bytes.size >= offset + text.length && text.indices.all { bytes[offset + it] == text[it].code.toByte() }
        val isPng = bytes.size > 8 && bytes[0] == 0x89.toByte() && ascii(1, "PNG\r\n")
        return isPng || (ascii(0, "RIFF") && ascii(8, "WEBP"))
    }

    fun safeExtractZip(zipFile: File, destDir: File, maxEntries: Int, maxTotalBytes: Long): List<String> {
        if (zipFile.length() > maxTotalBytes + ZIP_OVERHEAD) throw OmSecurityException("The package is too big")
        return safeExtractZip(zipFile.readBytes(), destDir, maxEntries, maxTotalBytes)
    }

    /**
     * Extracts into [destDir] and returns the paths written. The whole ZIP is checked first: if
     * any entry is refused, nothing is written.
     */
    fun safeExtractZip(zipBytes: ByteArray, destDir: File, maxEntries: Int, maxTotalBytes: Long): List<String> {
        val entries = readZip(zipBytes, maxEntries, maxTotalBytes)
        writeEntries(entries, destDir)
        return entries.keys.toList()
    }

    internal fun writeEntries(entries: Map<String, ByteArray>, destDir: File) {
        val root = destDir.canonicalFile
        for ((path, content) in entries) {
            val target = File(root, path)
            // readZip() already refused "..": this also covers a link planted inside destDir.
            if (!target.canonicalPath.startsWith(root.path + File.separator)) {
                throw OmSecurityException("Path outside the package: $path")
            }
            val parent = target.parentFile!!
            if (!parent.isDirectory && !parent.mkdirs()) throw IOException("Cannot create $parent")
            target.writeBytes(content)
        }
    }

    private class ZipItem(
        val name: String,
        val nameBytes: ByteArray,
        val method: Int,
        val crc: Long,
        val compressedSize: Long,
        val size: Long,
        val headerOffset: Long
    )

    /**
     * Files of a ZIP held in memory. It reads the central directory itself because
     * `java.util.zip` does not tell which entries are symbolic links, and lets the local headers
     * say something different from the directory.
     */
    fun readZip(zipBytes: ByteArray, maxEntries: Int, maxTotalBytes: Long): Map<String, ByteArray> {
        if (zipBytes.size > maxTotalBytes + ZIP_OVERHEAD) throw OmSecurityException("The package is too big")
        val items = try {
            readCentralDirectory(zipBytes, maxEntries)
        } catch (_: IndexOutOfBoundsException) {
            throw OmFormatException("Damaged ZIP")
        }
        // The sizes the ZIP declares are checked before inflating anything...
        var declaredTotal = 0L
        for (item in items) {
            declaredTotal += item.size
            if (declaredTotal > maxTotalBytes) throw OmSecurityException("The package is too big unpacked")
            if (item.size > item.compressedSize * MAX_COMPRESSION_RATIO) {
                throw OmSecurityException("Suspicious compression: ${item.name}")
            }
        }
        val result = LinkedHashMap<String, ByteArray>()
        for (item in items) {
            // ...and inflate() stops at the declared size, so lying about it does not help.
            result[item.name] = try {
                readItem(zipBytes, item)
            } catch (_: IndexOutOfBoundsException) {
                throw OmFormatException("Damaged ZIP")
            }
        }
        return result
    }

    private fun readCentralDirectory(zip: ByteArray, maxEntries: Int): List<ZipItem> {
        val end = findEndOfCentralDirectory(zip)
        val diskNumber = zip.u16(end + 4)
        val entryCount = zip.u16(end + 10)
        val directorySize = zip.u32(end + 12)
        val directoryOffset = zip.u32(end + 16)
        if (diskNumber != 0 || zip.u16(end + 8) != entryCount) throw OmFormatException("Split ZIP not supported")
        if (entryCount == 0xFFFF || directoryOffset == 0xFFFFFFFFL) throw OmFormatException("ZIP64 not supported")
        if (entryCount > maxEntries) throw OmSecurityException("Too many files: $entryCount")
        if (directoryOffset + directorySize > end) throw OmFormatException("Damaged ZIP")

        val items = ArrayList<ZipItem>(entryCount)
        val seen = HashSet<String>()
        var pos = directoryOffset.toInt()
        repeat(entryCount) {
            if (zip.u32(pos) != 0x02014b50L) throw OmFormatException("Damaged ZIP")
            val madeBy = zip.u16(pos + 4) shr 8
            val flags = zip.u16(pos + 8)
            val nameLength = zip.u16(pos + 28)
            val mode = (zip.u32(pos + 38) shr 16).toInt() and 0xF000
            val nameBytes = zip.copyOfRange(pos + 46, pos + 46 + nameLength)
            val rawName = decodeUtf8(nameBytes) ?: throw OmSecurityException("File name is not UTF-8")
            val isDirectory = rawName.endsWith("/")
            val name = rawName.removeSuffix("/")
            if (!isSafeRelativePath(name)) throw OmSecurityException("Path outside the package: $rawName")
            // Unix (3) and macOS (19) ZIPs keep the file type here. Only files and folders pass.
            if ((madeBy == 3 || madeBy == 19) && mode != 0 && mode != 0x8000 && mode != 0x4000) {
                throw OmSecurityException("Link or special file: $name")
            }
            if (flags and 1 != 0) throw OmFormatException("Encrypted ZIP not supported")
            // Phones' shared storage ignores case, and a repeated name hides one of the two files.
            if (!seen.add(name.lowercase(Locale.ROOT))) throw OmSecurityException("Repeated file: $name")
            if (!isDirectory) {
                items.add(
                    ZipItem(
                        name = name,
                        nameBytes = nameBytes,
                        method = zip.u16(pos + 10),
                        crc = zip.u32(pos + 16),
                        compressedSize = zip.u32(pos + 20),
                        size = zip.u32(pos + 24),
                        headerOffset = zip.u32(pos + 42)
                    )
                )
            }
            pos += 46 + nameLength + zip.u16(pos + 30) + zip.u16(pos + 32)
        }
        return items
    }

    private fun findEndOfCentralDirectory(zip: ByteArray): Int {
        var pos = zip.size - 22
        val last = maxOf(0, pos - 0xFFFF)
        while (pos >= last) {
            if (zip.u32(pos) == 0x06054b50L && pos + 22 + zip.u16(pos + 20) == zip.size) return pos
            pos--
        }
        throw OmFormatException("Not a ZIP file")
    }

    private fun readItem(zip: ByteArray, item: ZipItem): ByteArray {
        if (item.headerOffset + item.compressedSize > zip.size) throw OmFormatException("Damaged ZIP")
        val header = item.headerOffset.toInt()
        if (zip.u32(header) != 0x04034b50L) throw OmFormatException("Damaged ZIP")
        val nameLength = zip.u16(header + 26)
        val localName = zip.copyOfRange(header + 30, header + 30 + nameLength)
        if (!localName.contentEquals(item.nameBytes)) throw OmSecurityException("Contradictory ZIP: ${item.name}")
        val start = header + 30 + nameLength + zip.u16(header + 28)
        val length = item.compressedSize.toInt()
        if (start.toLong() + length > zip.size) throw OmFormatException("Damaged ZIP")
        val content = when (item.method) {
            0 -> zip.copyOfRange(start, start + length)
            8 -> inflate(zip, start, length, item)
            else -> throw OmFormatException("Unsupported compression: ${item.name}")
        }
        val crc = CRC32().apply { update(content) }.value
        if (content.size.toLong() != item.size || crc != item.crc) throw OmFormatException("Damaged file: ${item.name}")
        return content
    }

    private fun inflate(zip: ByteArray, start: Int, length: Int, item: ZipItem): ByteArray {
        val inflater = Inflater(true)
        try {
            inflater.setInput(zip, start, length)
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (!inflater.finished()) {
                val read = inflater.inflate(buffer)
                if (read == 0 && !inflater.finished()) throw OmFormatException("Damaged file: ${item.name}")
                if (out.size() + read > item.size) throw OmSecurityException("Bigger than declared: ${item.name}")
                out.write(buffer, 0, read)
            }
            return out.toByteArray()
        } catch (_: DataFormatException) {
            throw OmFormatException("Damaged file: ${item.name}")
        } finally {
            inflater.end()
        }
    }

    private fun ByteArray.u16(offset: Int): Int =
        (this[offset].toInt() and 0xFF) or ((this[offset + 1].toInt() and 0xFF) shl 8)

    private fun ByteArray.u32(offset: Int): Long =
        u16(offset).toLong() or (u16(offset + 2).toLong() shl 16)

    private fun decodeUtf8(bytes: ByteArray): String? = try {
        // newDecoder() reports malformed input instead of replacing it.
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: CharacterCodingException) {
        null
    }

    /** A plain relative path: no `..`, no root, no drive, no backslashes and no control characters. */
    fun isSafeRelativePath(path: String): Boolean =
        path.length in 1..MAX_ENTRY_NAME &&
            path.none { it == '\\' || it == ':' || it.isISOControl() } &&
            path.split('/').none { it.isEmpty() || it == "." || it == ".." }

    // endregion

    // region Checksum

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(Locale.ROOT, it) }

    /** Compares in constant time. A malformed [expectedSha256] never matches. */
    fun matchesSha256(bytes: ByteArray, expectedSha256: String): Boolean =
        MessageDigest.isEqual(
            sha256Hex(bytes).toByteArray(Charsets.US_ASCII),
            expectedSha256.trim().lowercase(Locale.ROOT).toByteArray(Charsets.UTF_8)
        )

    fun verifySha256(bytes: ByteArray, expectedSha256: String) {
        if (!matchesSha256(bytes, expectedSha256)) throw OmChecksumException()
    }

    // endregion

    // region Commands

    private val PLACEHOLDER = Regex("\\{(path|dir|name|stem|ext|setting\\.[a-z0-9_]{1,40})\\}")
    private val SETTING_KEY = Regex("^[a-z0-9_]{1,40}$")

    /**
     * [value] as one POSIX shell word. Control characters are refused, not quoted: the command is
     * typed into a terminal, whose line editor would act on a file name's Ctrl-C and newline
     * before the shell ever sees the quotes.
     */
    fun shellQuote(value: String): String {
        if (value.any { it.isISOControl() }) {
            throw OmSecurityException("The file name has control characters")
        }
        return "'" + value.replace("'", "'\\''") + "'"
    }

    fun buildSafeCommand(
        template: String,
        path: String,
        dir: String,
        name: String,
        settings: Map<String, String> = emptyMap()
    ): String {
        validateCommandTemplate(template)
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot + 1) else ""
        // One pass: a file called "{dir}" is not expanded again.
        return PLACEHOLDER.replace(template) { match ->
            val token = match.groupValues[1]
            shellQuote(
                when {
                    token == "path" -> path
                    token == "dir" -> dir
                    token == "name" -> notAnOption(name)
                    token == "stem" -> notAnOption(stem)
                    token == "ext" -> ext
                    token.startsWith("setting.") -> settings[token.removePrefix("setting.")].orEmpty()
                    else -> ""
                }
            )
        }
    }

    /** Quotes do not stop `-rf` from being read as an option. */
    private fun notAnOption(name: String): String = if (name.startsWith("-")) "./$name" else name

    /**
     * The quotes [buildSafeCommand] adds only protect where the shell is not already inside others:
     * `"{path}"` would become `"'...'"` and run the `$(...)` of a file name.
     */
    fun validateCommandTemplate(template: String) {
        if (template.isBlank() || template.length > 2_000) throw OmSecurityException("Invalid commandTemplate length")
        if (template.any { it.isISOControl() }) throw OmSecurityException("commandTemplate has control characters")
        // Forms where the simple quote tracking below, or the quotes themselves, are not reliable.
        for (form in listOf("$'", "((", "<<")) {
            if (form in template) throw OmSecurityException("commandTemplate cannot use $form")
        }
        val placeholders = PLACEHOLDER.findAll(template).map { it.range.first }.toSet()
        var quote: Char? = null
        var i = 0
        while (i < template.length) {
            val c = template[i]
            if (i in placeholders && quote != null) {
                throw OmSecurityException("commandTemplate has a placeholder inside quotes; it is quoted automatically")
            }
            when {
                c == '\\' && quote != '\'' -> {
                    if (i + 1 in placeholders) throw OmSecurityException("commandTemplate escapes a placeholder")
                    i++
                }
                quote != null -> if (c == quote) quote = null
                c == '\'' || c == '"' || c == '`' -> quote = c
            }
            i++
        }
        if (quote != null) throw OmSecurityException("commandTemplate has an unclosed quote")
    }

    /** Working folder of a command: `{dir}`, a folder below it, or an absolute path. Not shell-quoted. */
    fun resolveWorkingDirectory(cwd: String?, dir: String): String {
        val resolved = when {
            cwd == null -> dir
            isValidWorkingDirectory(cwd) -> if (cwd.startsWith("{dir}")) dir + cwd.substring(5) else cwd
            else -> throw OmSecurityException("Invalid cwd")
        }
        if (resolved.any { it.isISOControl() }) throw OmSecurityException("The folder name has control characters")
        return resolved
    }

    private fun isValidWorkingDirectory(cwd: String): Boolean {
        val rest = if (cwd.startsWith("{dir}")) cwd.substring(5) else cwd
        return (rest.startsWith("/") || (rest.isEmpty() && cwd.isNotEmpty())) && cwd.length <= 500 &&
            '{' !in rest && cwd.none { it.isISOControl() } && rest.split('/').none { it == ".." }
    }

    // endregion

    // region Addresses

    /** `https://` to a public host. Names are checked again once resolved, see [isPublicAddress]. */
    fun isSafeHttpsUrl(url: String): Boolean {
        if (url.length > 8_000 || url.any { it <= ' ' || it > '~' || it == '\\' }) return false
        val uri = try {
            URI(url)
        } catch (_: URISyntaxException) {
            return false
        }
        if (!uri.scheme.equals("https", true) || uri.rawUserInfo != null) return false
        if ('@' in uri.rawAuthority.orEmpty()) return false
        // null for anything java.net.URI cannot read as host[:port].
        val host = uri.host?.lowercase(Locale.ROOT)?.removeSuffix(".") ?: return false
        if (host.startsWith("[")) {
            val literal = host.removeSurrounding("[", "]")
            if ('%' in literal) return false
            // With brackets it is always a literal, so this never asks a DNS server.
            return runCatching { isPublicAddress(InetAddress.getByName(literal)) }.getOrDefault(false)
        }
        val labels = host.split('.')
        // "localhost", "router", "intranet"...
        if (labels.size < 2 || labels.any { it.isEmpty() }) return false
        if (labels.last() in LOCAL_SUFFIXES || host.endsWith(".home.arpa")) return false
        if (labels.last()[0].isDigit()) {
            // Only a.b.c.d: 0x7f.1, 0177.0.0.1 and 127.1 also mean 127.0.0.1 to some resolvers.
            val octets = labels.map { label ->
                label.toIntOrNull()?.takeIf { it in 0..255 && it.toString() == label } ?: return false
            }
            return octets.size == 4 && isPublicIpv4(octets[0], octets[1], octets[2])
        }
        return true
    }

    private val LOCAL_SUFFIXES = setOf(
        "localhost", "local", "localdomain", "internal", "intranet", "lan", "home", "corp", "private"
    )

    /**
     * Whether a connection to [address] leaves the phone and its local network. [resolved] is for
     * the result of a DNS query: VPN apps answer every name with a 198.18.0.0/15 address of their
     * own, which would otherwise block the store for everyone who uses one.
     */
    fun isPublicAddress(address: InetAddress, resolved: Boolean = false): Boolean {
        val bytes = address.address.map { it.toInt() and 0xFF }
        return when (address) {
            is Inet4Address -> isPublicIpv4(bytes[0], bytes[1], bytes[2], resolved)
            is Inet6Address -> when {
                // ::, ::1 and IPv4-compatible/mapped
                bytes.take(10).all { it == 0 } -> false
                bytes[0] and 0xFE == 0xFC -> false // fc00::/7
                bytes[0] == 0xFE && bytes[1] and 0x80 != 0 -> false // fe80::/10, fec0::/10
                bytes[0] == 0xFF -> false
                bytes[0] == 0x20 && bytes[1] == 0x01 && bytes[2] == 0x0D && bytes[3] == 0xB8 -> false
                // NAT64 (how IPv6-only carriers reach GitHub) and 6to4 carry an IPv4 address.
                bytes[0] == 0x00 && bytes[1] == 0x64 && bytes[2] == 0xFF && bytes[3] == 0x9B ->
                    isPublicIpv4(bytes[12], bytes[13], bytes[14], resolved)
                bytes[0] == 0x20 && bytes[1] == 0x02 -> isPublicIpv4(bytes[2], bytes[3], bytes[4], resolved)
                else -> true
            }
            else -> false
        }
    }

    private fun isPublicIpv4(a: Int, b: Int, c: Int, resolved: Boolean = false): Boolean = when {
        a == 0 || a == 10 || a == 127 || a >= 224 -> false
        a == 100 && b in 64..127 -> false
        a == 169 && b == 254 -> false
        a == 172 && b in 16..31 -> false
        a == 192 && b == 168 -> false
        a == 192 && b == 0 && (c == 0 || c == 2) -> false
        a == 198 && b in 18..19 -> resolved
        a == 198 && b == 51 && c == 100 -> false
        a == 203 && b == 0 && c == 113 -> false
        else -> true
    }

    // endregion

    // region Manifests

    /** The schema's pattern, minus names such as `...` that are awkward as folder names. */
    fun isValidId(id: String): Boolean =
        ID.matches(id) && !id.startsWith(".") && !id.endsWith(".") && ".." !in id

    /** Throws [OmFormatException] or [OmSecurityException] if the plugin is not allowed. */
    fun validatePluginManifest(manifest: OmPluginManifest) {
        if (manifest.format != OM_FORMAT_PLUGIN) throw OmFormatException("Unknown format \"${manifest.format}\"")
        validateCommon(manifest.schemaVersion, manifest.id, manifest.name, manifest.version, manifest.author, manifest.description)
        for (permission in manifest.permissions) {
            if (permission !in OmPermission.ALL) throw OmSecurityException("Unknown permission \"$permission\"")
        }
        if (manifest.actions.size !in 1..32) throw OmFormatException("A plugin needs 1 to 32 actions")
        if (manifest.actions.distinctBy { it.id }.size != manifest.actions.size) {
            throw OmFormatException("Repeated action id")
        }
        for (action in manifest.actions) {
            validateAction(action)
            // The dialog before installing lists the declared permissions: they must be the real ones.
            val missing = requiredPermissions(action) - manifest.permissions.toSet()
            if (missing.isNotEmpty()) {
                throw OmSecurityException("Action \"${action.id}\" needs the permission ${missing.joinToString()}")
            }
        }
        if (manifest.settings.size > 24) throw OmFormatException("Too many plugin settings")
        val seenKeys = HashSet<String>()
        for (setting in manifest.settings) {
            if (!SETTING_KEY.matches(setting.key)) throw OmFormatException("Invalid setting key \"${setting.key}\"")
            if (!seenKeys.add(setting.key)) throw OmFormatException("Repeated setting key \"${setting.key}\"")
            if (setting.type !in OmSettingType.ALL) throw OmFormatException("Unknown setting type \"${setting.type}\"")
            checkText("title", setting.title, 80, required = true)
            checkText("description", setting.description, 300)
            if (setting.type == OmSettingType.SELECT && setting.options.isEmpty()) {
                throw OmFormatException("Select setting \"${setting.key}\" needs options")
            }
        }
        if (manifest.icon.isNotEmpty()) {
            if (!isSafeRelativePath(manifest.icon)) throw OmSecurityException("Path outside the package: ${manifest.icon}")
        }
        for (shot in manifest.screenshots) {
            if (!isSafeHttpsUrl(shot)) throw OmSecurityException("Screenshot URL not allowed: $shot")
        }
    }

    fun requiredPermissions(action: OmPluginAction): Set<String> {
        val result = LinkedHashSet<String>()
        if (action.type == OmActionType.EDITOR_SELECTION) result.add(OmPermission.EDITOR_SELECTION)
        when (action.runner.kind) {
            OmRunnerKind.TERMINAL_COMMAND -> result.add(OmPermission.TERMINAL_EXEC)
            OmRunnerKind.HTTP_TRANSLATE, OmRunnerKind.OPEN_URL -> result.add(OmPermission.NETWORK_HTTPS)
            OmRunnerKind.COPY_TRANSFORMED -> {
                result.add(OmPermission.CLIPBOARD_WRITE)
                if (action.type == OmActionType.FILE_ACTION) result.add(OmPermission.FILE_READ)
            }
        }
        return result
    }

    private fun validateAction(action: OmPluginAction) {
        if (!ACTION_ID.matches(action.id)) throw OmFormatException("Invalid action id \"${action.id}\"")
        if (action.type !in OmActionType.ALL) throw OmSecurityException("Unknown action type \"${action.type}\"")
        checkText("title", action.title, 80, required = true)
        if (!ICON_NAME.matches(action.icon)) throw OmFormatException("Invalid icon name \"${action.icon}\"")
        if (action.extensions.size > 128) throw OmFormatException("Too many extensions")
        for (extension in action.extensions) {
            if (!EXTENSION.matches(extension)) throw OmFormatException("Invalid extension \"$extension\"")
        }
        val runner = action.runner
        when (runner.kind) {
            OmRunnerKind.TERMINAL_COMMAND -> {
                if (action.type != OmActionType.FILE_ACTION) {
                    throw OmSecurityException("terminal_command only works in a file_action")
                }
                validateCommandTemplate(runner.commandTemplate ?: throw OmFormatException("Missing \"commandTemplate\""))
                if (runner.cwd != null && !isValidWorkingDirectory(runner.cwd)) {
                    throw OmSecurityException("Invalid cwd")
                }
            }
            OmRunnerKind.HTTP_TRANSLATE -> {
                if (action.type != OmActionType.EDITOR_SELECTION) {
                    throw OmSecurityException("http_translate only works in an editor_selection")
                }
                val endpoint = runner.endpoint ?: throw OmFormatException("Missing \"endpoint\"")
                if (!isSafeHttpsUrl(endpoint)) throw OmSecurityException("Address not allowed: $endpoint")
                if (runner.defaultTargetLang != null && !LANGUAGE.matches(runner.defaultTargetLang)) {
                    throw OmFormatException("Invalid defaultTargetLang")
                }
            }
            OmRunnerKind.COPY_TRANSFORMED ->
                if (runner.transform !in TRANSFORMS) throw OmSecurityException("Unknown transform \"${runner.transform}\"")
            OmRunnerKind.OPEN_URL ->
                validateUrlTemplate(runner.urlTemplate ?: throw OmFormatException("Missing \"urlTemplate\""))
            else -> throw OmSecurityException("Unknown runner \"${runner.kind}\"")
        }
    }

    private val URL_PLACEHOLDER = Regex("\\{[a-z]{1,20}\\}")

    private fun validateUrlTemplate(template: String) {
        val authority = template.substringAfter("://", "").takeWhile { it != '/' && it != '?' && it != '#' }
        // The host must be the one shown before installing, not something taken from a file name.
        if ('{' in authority || !isSafeHttpsUrl(URL_PLACEHOLDER.replace(template, "x"))) {
            throw OmSecurityException("Address not allowed: $template")
        }
    }

    /** Fills `{key}` with the percent-encoded value and checks the result again. */
    fun buildSafeUrl(template: String, values: Map<String, String>): String {
        validateUrlTemplate(template)
        val url = URL_PLACEHOLDER.replace(template) { match ->
            percentEncode(values[match.value.substring(1, match.value.length - 1)].orEmpty())
        }
        if (!isSafeHttpsUrl(url)) throw OmSecurityException("Address not allowed")
        return url
    }

    fun percentEncode(value: String): String = java.net.URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    /** Throws [OmFormatException] or [OmSecurityException] if the theme is not allowed. */
    fun validateThemeManifest(manifest: OmThemeManifest) {
        if (manifest.format != OM_FORMAT_THEME) throw OmFormatException("Unknown format \"${manifest.format}\"")
        validateCommon(manifest.schemaVersion, manifest.id, manifest.name, manifest.version, manifest.author, manifest.description)
        if (manifest.mode !in OmThemeMode.ALL) throw OmFormatException("Unknown mode \"${manifest.mode}\"")
        for ((token, color) in manifest.colors) {
            if (token !in OmThemeColors.TOKENS) throw OmFormatException("Unknown color \"$token\"")
            if (OmThemeColors.parseColor(color) == null) throw OmFormatException("Invalid color $token: \"$color\"")
        }
        for ((slot, path) in manifest.icons) {
            if (!ICON_SLOT.matches(slot)) throw OmFormatException("Invalid icon slot \"$slot\"")
            if (!isSafeRelativePath(path)) throw OmSecurityException("Path outside the package: $path")
            val lower = path.lowercase(Locale.ROOT)
            if (!lower.endsWith(".png") && !lower.endsWith(".webp")) {
                throw OmFormatException("Icon \"$slot\" must be .png or .webp")
            }
        }
    }

    private fun validateCommon(
        schemaVersion: Int, id: String, name: String, version: String, author: String, description: String
    ) {
        if (schemaVersion != OM_SCHEMA_VERSION) throw OmFormatException("Unsupported schemaVersion $schemaVersion")
        if (!isValidId(id)) throw OmFormatException("Invalid id \"$id\"")
        checkText("name", name, 80, required = true)
        if (!VERSION.matches(version)) throw OmFormatException("Invalid version \"$version\"")
        checkText("author", author, 80)
        checkText("description", description, 2_000)
    }

    /** These texts are shown in the dialog that asks to install: they must not be able to disguise it. */
    private fun checkText(field: String, value: String, maxLength: Int, required: Boolean = false) {
        if (required && value.isBlank()) throw OmFormatException("Empty \"$field\"")
        if (value.length > maxLength) throw OmFormatException("\"$field\" is too long")
        val hasBadChar = value.any { c ->
            (c.isISOControl() && !(field == "description" && c == '\n')) ||
                c in '‪'..'‮' || c in '⁦'..'⁩'
        }
        if (hasBadChar) throw OmSecurityException("\"$field\" has control characters")
    }

    // endregion
}
