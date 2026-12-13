/*
 * Copyright (c) 2020 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.provider.archive

import java8.nio.file.Path
import java8.nio.file.ProviderMismatchException

fun Path.archiveAddPassword(password: String) {
    this as? ArchivePath ?: throw ProviderMismatchException(toString())
    fileSystem.addPassword(password)
}

/** Passwords typed for this archive while browsing it (the native extractor reuses them). */
val Path.archivePasswords: List<String>
    get() {
        this as? ArchivePath ?: throw ProviderMismatchException(toString())
        return fileSystem.passwordsSnapshot()
    }

val Path.archiveFile: Path
    get() {
        this as? ArchivePath ?: throw ProviderMismatchException(toString())
        return fileSystem.archiveFile
    }

fun Path.archiveRefresh() {
    this as? ArchivePath ?: throw ProviderMismatchException(toString())
    fileSystem.refresh()
}

fun Path.createArchiveRootPath(): Path =
    ArchiveFileSystemProvider.getOrNewFileSystem(this).rootDirectory

/** The real file behind an archive path: the outer archive for one nested in another. */
val Path.outermostArchiveFile: Path
    get() {
        var file = archiveFile
        while (file.isArchivePath) file = file.archiveFile
        return file
    }

/**
 * An archive path whose archive (or the outer one) was deleted or moved meanwhile, e.g. from the
 * other panel. Only local files are checked (a stat): a server or a SAF folder is never asked.
 */
fun Path.isArchiveGone(): Boolean {
    if (!isArchivePath) return false
    return try {
        val outer = outermostArchiveFile
        outer is me.zhanghai.android.files.provider.linux.LinuxPath && !outer.toFile().exists()
    } catch (_: Throwable) {
        false
    }
}

/** The nearest folder that still exists above the archive of [this] (null if none). */
fun Path.existingFolderAboveArchive(): Path? {
    var dir: Path? = try { outermostArchiveFile.parent } catch (_: Throwable) { null }
    while (dir != null && !(dir is me.zhanghai.android.files.provider.linux.LinuxPath && dir.toFile().isDirectory)) {
        dir = dir.parent
    }
    return dir
}
