/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filejob

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TransferSpeedTrackerTest {

    @Test
    fun computesInitialAverageAndSmoothsRateChanges() {
        val tracker = TransferSpeedTracker(startedAtMs = 1_000L)
        // Too early (< 150 ms)
        assertEquals(0L, tracker.update(512_000L, nowMs = 1_050L))

        // First window (>= 250 ms): 10 MB in 1.0 s -> 10 MB/s
        val mb = 1024L * 1024L
        val rate1 = tracker.update(10L * mb, nowMs = 2_000L)
        assertEquals(10L * mb, rate1)

        // Next window (1.0 s later): +20 MB -> EWMA(0.35 * 20 + 0.65 * 10 = 13.5 MB/s)
        val rate2 = tracker.update(30L * mb, nowMs = 3_000L)
        assertEquals((13.5 * mb).toLong(), rate2)
        assertTrue(TransferSpeedTracker.formatSpeed(rate2).contains("MB/s"))
    }

    @Test
    fun formatsBytesKilobytesMegabytesAndGigabytes() {
        assertEquals("0 B/s", TransferSpeedTracker.formatSpeed(0L))
        assertEquals("512 B/s", TransferSpeedTracker.formatSpeed(512L))
        assertEquals("1.5 KB/s", TransferSpeedTracker.formatSpeed(1536L))
        assertEquals("12.5 MB/s", TransferSpeedTracker.formatSpeed((12.5 * 1024 * 1024).toLong()))
        assertEquals("1.50 GB/s", TransferSpeedTracker.formatSpeed((1.5 * 1024 * 1024 * 1024).toLong()))
    }
}
