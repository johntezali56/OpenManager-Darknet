/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.file

import org.junit.Assert.assertEquals
import org.junit.Test

/** Every size in the app is shown as the file list shows it, in units of 1024 (issue #20). */
class FileSizeFormatTest {

    @Test
    fun sizesAreInUnitsOf1024() {
        assertEquals("0 B", formatBinaryFileSize(0L))
        assertEquals("1023 B", formatBinaryFileSize(1023L))
        assertEquals("1.0 KB", formatBinaryFileSize(1024L))
        assertEquals("1.5 KB", formatBinaryFileSize(1536L))
        assertEquals("5.00 MB", formatBinaryFileSize(5L * 1024 * 1024))
        // Android's Formatter, which Properties used, says 1.07 GB for this one.
        assertEquals("1.00 GB", formatBinaryFileSize(1_073_741_824L))
        assertEquals("117.74 MB", formatBinaryFileSize(123_456_789L))
    }

    @Test
    fun roundingUpTo1024OfAUnitShowsTheNextUnit() {
        assertEquals("1.00 MB", formatBinaryFileSize(1_048_575L))
        assertEquals("1.00 GB", formatBinaryFileSize(1_073_741_823L))
        assertEquals("1.00 TB", formatBinaryFileSize(1L shl 40))
        assertEquals("1.50 TB", formatBinaryFileSize(3L shl 39))
    }

    @Test
    fun theBiggestAndNegativeSizesDoNotOverflow() {
        assertEquals("8.00 EB", formatBinaryFileSize(Long.MAX_VALUE))
        assertEquals("0 B", formatBinaryFileSize(-1L))
        assertEquals("0 B", formatBinaryFileSize(Long.MIN_VALUE))
    }

    @Test
    fun shortKeepsOneDecimalUnderTenOfAUnit() {
        assertEquals("512 KB", formatBinaryFileSize(512 * 1024L, short = true))
        assertEquals("9.5 KB", formatBinaryFileSize(9728L, short = true))
        assertEquals("1.0 MB", formatBinaryFileSize(1024 * 1024L, short = true))
        assertEquals("2.0 MB", formatBinaryFileSize(2 * 1024 * 1024L, short = true))
        assertEquals("50 GB", formatBinaryFileSize(50L shl 30, short = true))
        // 1023.5 MB rounds to 1024 MB in whole MB: 1.0 GB.
        assertEquals("1.0 GB", formatBinaryFileSize((1L shl 30) - (1L shl 19), short = true))
    }

    @Test
    fun underOneKbTheSizeIsAlreadyInBytes() {
        assertEquals(true, 1023L.asFileSize().isHumanReadableInBytes)
        assertEquals(false, 1024L.asFileSize().isHumanReadableInBytes)
    }
}
