/*
 * Copyright (c) 2022 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.util

import android.annotation.SuppressLint
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Looper
import java8.nio.file.Path
import kotlinx.coroutines.runBlocking
import me.zhanghai.android.files.app.application
import me.zhanghai.android.files.coil.ReadableApkCopy
import me.zhanghai.android.files.compat.getPackageArchiveInfoCompat
import me.zhanghai.android.files.provider.common.newInputStream
import me.zhanghai.android.files.provider.common.size
import me.zhanghai.android.files.provider.document.isDocumentPath
import me.zhanghai.android.files.provider.document.resolver.DocumentResolver
import me.zhanghai.android.files.provider.linux.isLinuxPath
import java.io.Closeable
import java.io.IOException

val Path.isGetPackageArchiveInfoCompatible: Boolean
    get() = isLinuxPath || isDocumentPath

/**
 * The caller must close the returned [Closeable] once it has loaded the label and icon. An APK that
 * only root can read is copied first (see [ReadableApkCopy]), except on the main thread, where that
 * could freeze the app: there its package info is null.
 */
fun PackageManager.getPackageArchiveInfoCompat(
    path: Path,
    flags: Int,
    fallbackCopyOnNull: Boolean = true
): Pair<PackageInfo?, Closeable?> {
    val archiveFilePath: String
    val closeable: Closeable?
    var isCopy = false
    when {
        path.isLinuxPath && ReadableApkCopy.isNeeded(path) -> {
            val copy = copyForReading(path) ?: return null to null
            archiveFilePath = copy.file.path
            closeable = copy
            isCopy = true
        }
        path.isLinuxPath -> {
            archiveFilePath = path.toFile().path
            closeable = null
        }
        path.isDocumentPath -> {
            val pfd = DocumentResolver.openParcelFileDescriptor(path as DocumentResolver.Path, "r")
            archiveFilePath = "/proc/self/fd/${pfd.fd}"
            closeable = pfd
        }
        else -> throw IllegalArgumentException(path.toString())
    }
    var successful = false
    var packageInfo: PackageInfo?
    var returnedCloseable: Closeable? = closeable
    try {
        packageInfo = getPackageArchiveInfoCompat(archiveFilePath, flags)?.apply {
            applicationInfo?.apply {
                sourceDir = archiveFilePath
                publicSourceDir = archiveFilePath
            }
            if (isCopy) {
                applicationInfo = applicationInfo?.let { CopiedApplicationInfo(it, archiveFilePath) }
            }
        }
        // Some Second Space / FUSE mounts report canRead() == true yet block direct parsing.
        if (packageInfo == null && fallbackCopyOnNull && path.isLinuxPath && !isCopy) {
            val copy = copyForReading(path)
            if (copy != null) {
                val copyPath = copy.file.path
                val copiedInfo = try {
                    getPackageArchiveInfoCompat(copyPath, flags)?.apply {
                        applicationInfo = applicationInfo?.let {
                            it.sourceDir = copyPath
                            it.publicSourceDir = copyPath
                            CopiedApplicationInfo(it, copyPath)
                        }
                    }
                } catch (e: Throwable) {
                    copy.close()
                    throw e
                }
                if (copiedInfo != null) {
                    closeable?.close()
                    packageInfo = copiedInfo
                    returnedCloseable = copy
                } else {
                    copy.close()
                }
            }
        }
        successful = true
    } finally {
        if (!successful) {
            returnedCloseable?.close()
        }
    }
    return packageInfo to returnedCloseable
}

private fun copyForReading(path: Path): ReadableApkCopy.Copy? {
    if (Looper.myLooper() == Looper.getMainLooper()) {
        return null
    }
    return try {
        runBlocking {
            ReadableApkCopy.copy(path.size(), application.cacheDir) { path.newInputStream() }
        }
    } catch (e: IOException) {
        android.util.Log.w("OMApkIcon", "APK root copy failed for $path: ${e.message}")
        null
    }
}

/**
 * The dialogs set sourceDir to the path the user knows, which this process cannot read here: the
 * label and the icon are still loaded from the copy.
 */
@SuppressLint("ParcelCreator")
private class CopiedApplicationInfo(
    info: ApplicationInfo,
    private val copyPath: String
) : ApplicationInfo(info) {
    override fun loadLabel(packageManager: PackageManager): CharSequence {
        useCopy()
        return super.loadLabel(packageManager)
    }

    override fun loadIcon(packageManager: PackageManager): Drawable? {
        useCopy()
        return super.loadIcon(packageManager)
    }

    private fun useCopy() {
        sourceDir = copyPath
        publicSourceDir = copyPath
    }
}
