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
import android.util.LruCache
import me.zhanghai.android.files.theme.custom.OpenManagerPalette
import java.io.File

/**
 * Fast `.omtheme` manager: color overrides apply in O(1) via a volatile snapshot, and custom
 * PNG/WebP icon overrides (including `terminal_send`, terminal toolbar, drawer, toolbar and
 * bottom bar icons) are served from an in-memory [LruCache].
 */
object OmThemeManager {
    private const val ICON_CACHE_BYTES = 2 * 1024 * 1024

    @Volatile
    private var installed: List<OmExtensionStorage.InstalledThemeRecord> = emptyList()

    @Volatile
    private var activeManifest: OmThemeManifest? = null

    @Volatile
    private var activeDir: File? = null

    @Volatile
    var lastApplyDurationMs: Long = 0L
        private set

    var onThemeChanged: (() -> Unit)? = null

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
        val manifest = activeManifest ?: return null
        val dir = activeDir ?: return null
        val relPath = manifest.icons[slot] ?: return null
        val cacheKey = "${manifest.id}:$slot"
        iconCache.get(cacheKey)?.let { return toIconDrawable(context, it) }
        val file = File(dir, relPath)
        if (!file.isFile) return null
        val bitmap = runCatching { BitmapFactory.decodeFile(file.path) }.getOrNull() ?: return null
        iconCache.put(cacheKey, bitmap)
        return toIconDrawable(context, bitmap)
    }

    /** Treats any custom icon pack PNG/WebP as a 24dp vector-sized drawable, crisp at every DPI. */
    private fun toIconDrawable(context: Context, bitmap: Bitmap): BitmapDrawable {
        val maxDim = maxOf(bitmap.width, bitmap.height).coerceAtLeast(1)
        val iconDensity = ((maxDim / 24f) * android.util.DisplayMetrics.DENSITY_DEFAULT).toInt().coerceAtLeast(1)
        bitmap.density = iconDensity
        return BitmapDrawable(context.resources, bitmap).apply {
            setTargetDensity(context.resources.displayMetrics.densityDpi)
        }
    }

    fun applyTheme(context: Context, themeId: String?): Long {
        val startNs = System.nanoTime()
        val updated = OmExtensionStorage.updateIndex(context.filesDir) { idx ->
            val valid = themeId?.takeIf { id -> idx.themes.any { it.manifest.id == id } }
            idx.copy(activeThemeId = valid)
        }
        iconCache.evictAll()
        syncFromIndex(context.filesDir, updated)
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
        lastApplyDurationMs = elapsedMs
        onThemeChanged?.invoke()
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
        if (autoApply) onThemeChanged?.invoke()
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

    fun uninstall(context: Context, themeId: String) {
        val wasActive = activeManifest?.id == themeId
        runCatching { OmExtensionStorage.themeDir(context.filesDir, themeId).deleteRecursively() }
        val updated = OmExtensionStorage.updateIndex(context.filesDir) { idx ->
            idx.copy(
                themes = idx.themes.filterNot { it.manifest.id == themeId },
                activeThemeId = if (idx.activeThemeId == themeId) null else idx.activeThemeId
            )
        }
        iconCache.evictAll()
        syncFromIndex(context.filesDir, updated)
        if (wasActive) onThemeChanged?.invoke()
    }

    /** Clears decoded icon cache under memory pressure. */
    fun trimMemory() {
        iconCache.evictAll()
    }
}
