/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

/**
 * Determines whether a directory path is a top-level storage boundary where Back navigation must
 * stop instead of climbing into unreadable `/storage` or `/` system folders.
 */
object StorageBoundary {
    private val KNOWN_PRIMARY_ROOTS = setOf(
        "/sdcard",
        "/storage/self/primary",
        "/storage/emulated/0"
    )

    @JvmStatic
    fun normalize(path: String): String =
        path.trimEnd('/').ifEmpty { "/" }

    @JvmStatic
    fun isStorageRoot(
        pathStr: String,
        canonicalPath: String?,
        storageRoots: Iterable<String>
    ): Boolean {
        val norm = normalize(pathStr)
        val canon = canonicalPath?.let(::normalize)
        if (norm in KNOWN_PRIMARY_ROOTS || (canon != null && canon in KNOWN_PRIMARY_ROOTS)) {
            return true
        }
        for (root in storageRoots) {
            val r = normalize(root)
            if (r == "/") continue
            if (r == norm || (canon != null && r == canon)) {
                return true
            }
        }
        return false
    }
}
