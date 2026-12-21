/*
 * Copyright (c) 2020 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.file

import android.content.Context
import me.zhanghai.android.files.R
import me.zhanghai.android.files.util.getQuantityString

@JvmInline
value class FileSize(val value: Long) {

    /** Under 1 KB the human readable size is the size in bytes already. */
    val isHumanReadableInBytes: Boolean
        get() = value < 1024

    fun formatInBytes(context: Context): String =
        context.getQuantityString(R.plurals.size_in_bytes_format, value.toInt(), value)

    /**
     * In units of 1024, as the file list shows sizes. Android's Formatter counts in units of 1000,
     * so Properties said 1.07 GB for a file the list showed as 1.00 GB (issue #20).
     */
    fun formatHumanReadable(context: Context): String = formatBinaryFileSize(value)

    /** "1.50 MB (1572864 B)", or "512 B" alone when that is all there is to say. */
    fun formatHumanReadableWithBytes(context: Context): String =
        if (isHumanReadableInBytes) {
            formatBinaryFileSize(value)
        } else {
            "${formatBinaryFileSize(value)} ($value B)"
        }
}

fun Long.asFileSize(): FileSize = FileSize(this)

private val BINARY_UNITS = arrayOf("KB", "MB", "GB", "TB", "PB", "EB")

/**
 * [bytes] in units of 1024, the way the file list has always shown them: "512 B", "1.5 KB",
 * "5.00 MB", "1.50 GB". [short] keeps one decimal under 10 of a unit and none from there on
 * ("5.5 GB", "50 GB"), for tight places such as the disk space in the selection bar.
 */
fun formatBinaryFileSize(bytes: Long, short: Boolean = false): String {
    val b = bytes.coerceAtLeast(0L)
    if (b < 1024L) return "$b B"
    // The value in the unit is scaled / divisor. Moved up a unit while 1024 or more of it, scaled
    // stays under 2^30, so the "* steps" below never overflows a long.
    var unit = 0
    var scaled = b
    var divisor = 1024L
    fun up() {
        if (unit == 0) divisor = 1_048_576L else scaled /= 1024L
        unit++
    }
    while (scaled >= 1024L * divisor && unit < BINARY_UNITS.lastIndex) up()
    while (true) {
        val steps = when {
            short -> if (scaled < 10L * divisor) 10L else 1L
            unit == 0 -> 10L
            else -> 100L
        }
        val rounded = (scaled * steps + divisor / 2L) / divisor
        // 1023.96 KB rounds to 1024.0 KB: that is 1.00 MB.
        if (rounded >= 1024L * steps && unit < BINARY_UNITS.lastIndex) {
            up()
            continue
        }
        val name = BINARY_UNITS[unit]
        return when (steps) {
            1L -> "$rounded $name"
            10L -> "${rounded / 10L}.${rounded % 10L} $name"
            else -> {
                val fraction = rounded % 100L
                "${rounded / 100L}.${if (fraction < 10L) "0$fraction" else fraction} $name"
            }
        }
    }
}

/**
 * The size of [files] as the selection bar and the long-press menu show it. Folders are counted,
 * not walked (that takes minutes on a big tree), and their own entry size is not theirs: "12 MB +
 * 2 folders".
 */
fun formatSelectionSize(context: Context, files: Iterable<FileItem>): String {
    var bytes = 0L
    var folders = 0
    for (file in files) {
        val attributes = file.attributes
        if (attributes.isDirectory) folders++ else bytes += attributes.size().coerceAtLeast(0L)
    }
    val size = formatBinaryFileSize(bytes)
    return if (folders == 0) {
        size
    } else {
        context.getQuantityString(R.plurals.om_selected_size_folders, folders, size, folders)
    }
}
