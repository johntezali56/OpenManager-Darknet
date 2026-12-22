/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.extensions

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.DisplayMetrics
import androidx.collection.LruCache
import me.zhanghai.android.files.theme.custom.OpenManagerPalette
import java.io.File
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicInteger

/**
 * Fast `.omtheme` manager: color overrides apply in O(1) via a volatile snapshot, and custom
 * PNG/WebP icon overrides (including `terminal_send`, terminal toolbar, drawer, toolbar and
 * bottom bar icons) are served from an in-memory [LruCache].
 */
object OmThemeManager {
    private const val ICON_CACHE_BYTES = 2 * 1024 * 1024

    /** Icons are shown at about 24 dp: nothing bigger than this is worth decoding or caching. */
    private const val MAX_ICON_PX = 192

    @Volatile
    private var installed: List<OmExtensionStorage.InstalledThemeRecord> = emptyList()

    @Volatile
    private var activeManifest: OmThemeManifest? = null

    @Volatile
    private var activeDir: File? = null

    @Volatile
    var lastApplyDurationMs: Long = 0L
        private set

    private val revisionCounter = AtomicInteger()

    /**
     * Grows every time the active theme changes, also to another version of itself. Two themes can
     * share their colors and differ only in the icons, so screens compare this besides the palette.
     */
    val revision: Int
        get() = revisionCounter.get()

    private val changeListeners = CopyOnWriteArraySet<() -> Unit>()

    /** [listener] may be called off the main thread: the Store installs themes in the background. */
    fun addThemeChangeListener(listener: () -> Unit) {
        changeListeners.add(listener)
    }

    fun removeThemeChangeListener(listener: () -> Unit) {
        changeListeners.remove(listener)
    }

    private fun notifyThemeChanged() {
        revisionCounter.incrementAndGet()
        changeListeners.forEach { it() }
    }

    private val iconCache = object : LruCache<String, Bitmap>(ICON_CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount.coerceAtLeast(1)
    }

    val activeThemeId: String?
        get() = activeManifest?.id

    val activeThemeName: String?
        get() = activeManifest?.name

    fun installedThemes(): List<OmExtensionStorage.InstalledThemeRecord> = installed

    fun initialize(context: Context): Long {
        val startNs = System.nanoTime()
        syncFromIndex(context.filesDir, OmExtensionStorage.getIndex(context.filesDir))
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
        lastApplyDurationMs = elapsedMs
        return elapsedMs
    }

    private fun syncFromIndex(filesDir: File, index: OmExtensionStorage.ExtensionIndex) {
        installed = index.themes
        val chosen = index.activeThemeId?.let { id -> index.themes.firstOrNull { it.manifest.id == id }?.manifest }
        if (chosen?.id != activeManifest?.id) {
            iconCache.evictAll()
        }
        activeManifest = chosen
        activeDir = chosen?.let { OmExtensionStorage.themeDir(filesDir, it.id) }
    }

    fun applyColorOverrides(palette: OpenManagerPalette): OpenManagerPalette {
        val manifest = activeManifest ?: return palette
        return manifest.themeColors.applyTo(palette, manifest.mode)
    }

    /**
     * Resolves a custom PNG/WebP icon for [slot] from the active `.omtheme`, or `null` if no
     * override is defined. Cached in memory so repeated binds take microseconds.
     */
    fun resolveIcon(context: Context, slot: String): Drawable? {
        val file = iconFile(slot) ?: return null
        // With the revision, a decode still running during a theme change is never reused.
        val cacheKey = "$revision:${file.path}"
        iconCache.get(cacheKey)?.let { return toIconDrawable(context, it) }
        if (!file.isFile) return null
        val bitmap = runCatching { decodeIcon(file) }.getOrNull() ?: return null
        iconCache.put(cacheKey, bitmap)
        return toIconDrawable(context, bitmap)
    }

    /** The image of [slot] in the active theme, or `null` if the theme does not override it. */
    internal fun iconFile(slot: String): File? {
        val relPath = activeManifest?.icons?.get(slot) ?: return null
        return File(activeDir ?: return null, relPath)
    }

    private fun decodeIcon(file: File): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, options)
        options.inJustDecodeBounds = false
        options.inSampleSize = iconSampleSize(options.outWidth, options.outHeight)
        return BitmapFactory.decodeFile(file.path, options)
    }

    /** The power of two that brings the longest side down to [MAX_ICON_PX] or less. */
    internal fun iconSampleSize(width: Int, height: Int): Int {
        var sample = 1
        while (maxOf(width, height) / sample > MAX_ICON_PX) sample *= 2
        return sample
    }

    /** The density at which an image of this size measures 24 dp on its longest side. */
    internal fun iconDensity(width: Int, height: Int): Int =
        (maxOf(width, height) / 24f * DisplayMetrics.DENSITY_DEFAULT).toInt().coerceAtLeast(1)

    /** Treats any custom icon pack PNG/WebP as a 24dp vector-sized drawable, crisp at every DPI. */
    private fun toIconDrawable(context: Context, bitmap: Bitmap): BitmapDrawable {
        bitmap.density = iconDensity(bitmap.width, bitmap.height)
        return BitmapDrawable(context.resources, bitmap).apply {
            setTargetDensity(context.resources.displayMetrics.densityDpi)
        }
    }

    fun applyTheme(context: Context, themeId: String?): Long = applyTheme(context.filesDir, themeId)

    internal fun applyTheme(filesDir: File, themeId: String?): Long {
        val startNs = System.nanoTime()
        val updated = OmExtensionStorage.updateIndex(filesDir) { idx ->
            val valid = themeId?.takeIf { id -> idx.themes.any { it.manifest.id == id } }
            idx.copy(activeThemeId = valid)
        }
        iconCache.evictAll()
        syncFromIndex(filesDir, updated)
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
        lastApplyDurationMs = elapsedMs
        notifyThemeChanged()
        return elapsedMs
    }

    fun installFromBytes(
        filesDir: File,
        zipBytes: ByteArray,
        expectedSha256: String? = null,
        autoApply: Boolean = false
    ): Result<OmThemeManifest> = runCatching {
        val pkg = OmPackageSecurity.readPackage(zipBytes, expectedSha256)
        val manifest = pkg.theme ?: throw OmFormatException("This package is a plugin (.omplugin), not a theme")
        val targetDir = OmExtensionStorage.themeDir(filesDir, manifest.id)
        OmExtensionStorage.installPackageFiles(targetDir, pkg)
        val sha = OmPackageSecurity.sha256Hex(zipBytes)
        val updated = OmExtensionStorage.updateIndex(filesDir) { idx ->
            val rest = idx.themes.filterNot { it.manifest.id == manifest.id }
            val nextActive = if (autoApply || idx.activeThemeId == manifest.id) manifest.id else idx.activeThemeId
            idx.copy(
                themes = rest + OmExtensionStorage.InstalledThemeRecord(
                    manifest = manifest,
                    installedAtMs = System.currentTimeMillis(),
                    sha256 = sha
                ),
                activeThemeId = nextActive
            )
        }
        iconCache.evictAll()
        syncFromIndex(filesDir, updated)
        // Also when the active theme was updated in place, without autoApply.
        if (updated.activeThemeId == manifest.id) notifyThemeChanged()
        manifest
    }

    fun installFromFile(
        context: Context,
        file: File,
        expectedSha256: String? = null,
        autoApply: Boolean = false
    ): Result<OmThemeManifest> = runCatching {
        if (file.length() > OmPackageSecurity.MAX_PACKAGE_FILE_BYTES) {
            throw OmSecurityException("The theme file is too big")
        }
        val bytes = file.readBytes()
        installFromBytes(context.filesDir, bytes, expectedSha256, autoApply).getOrThrow()
    }

    fun uninstall(context: Context, themeId: String) = uninstall(context.filesDir, themeId)

    internal fun uninstall(filesDir: File, themeId: String) {
        val wasActive = activeManifest?.id == themeId
        runCatching { OmExtensionStorage.themeDir(filesDir, themeId).deleteRecursively() }
        val updated = OmExtensionStorage.updateIndex(filesDir) { idx ->
            idx.copy(
                themes = idx.themes.filterNot { it.manifest.id == themeId },
                activeThemeId = if (idx.activeThemeId == themeId) null else idx.activeThemeId
            )
        }
        iconCache.evictAll()
        syncFromIndex(filesDir, updated)
        if (wasActive) notifyThemeChanged()
    }

    /** Clears decoded icon cache under memory pressure. */
    fun trimMemory() {
        iconCache.evictAll()
    }
}
