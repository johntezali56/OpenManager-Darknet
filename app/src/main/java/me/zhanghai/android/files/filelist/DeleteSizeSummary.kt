/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

data class DeleteSizeSnapshot(
    val totalBytes: Long,
    val itemCount: Long,
    val hasLocalDirectories: Boolean,
    val hasUnmeasuredRemoteDirs: Boolean,
    val isCalculating: Boolean
)

/**
 * Pure summary helpers for computing initial item counts and byte totals shown in
 * [ConfirmDeleteFilesDialogFragment].
 */
object DeleteSizeSummary {
    data class EntryInfo(
        val isDirectory: Boolean,
        val isRemote: Boolean,
        val sizeBytes: Long
    )

    fun computeInitialSnapshot(entries: List<EntryInfo>): DeleteSizeSnapshot {
        var bytes = 0L
        var items = 0L
        var hasLocalDirs = false
        var hasRemoteDirs = false
        for (entry in entries) {
            if (entry.isDirectory) {
                if (entry.isRemote) {
                    hasRemoteDirs = true
                } else {
                    hasLocalDirs = true
                }
            } else {
                items++
                bytes += entry.sizeBytes.coerceAtLeast(0L)
            }
        }
        return DeleteSizeSnapshot(
            totalBytes = bytes,
            itemCount = items,
            hasLocalDirectories = hasLocalDirs,
            hasUnmeasuredRemoteDirs = hasRemoteDirs,
            isCalculating = hasLocalDirs
        )
    }

    /**
     * Hides the size line when only remote folders are selected so we never show a misleading
     * `0 B` without doing recursive network crawls.
     */
    fun shouldShowSizeLine(snapshot: DeleteSizeSnapshot): Boolean =
        snapshot.hasLocalDirectories || !snapshot.hasUnmeasuredRemoteDirs || snapshot.itemCount > 0L

    fun shouldShowItemCount(snapshot: DeleteSizeSnapshot, selectedCount: Int): Boolean =
        snapshot.hasLocalDirectories || selectedCount > 1 || snapshot.itemCount > 1L
}
