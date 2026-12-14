/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.ceil

class FastLineMeasurerTest {
    private val fixedWidthMeasurer = object : FastLineMeasurer.CharMeasurer {
        override fun asciiWidth(ch: Char): Float = when (ch) {
            '\t' -> 40f
            else -> 10f
        }

        override fun measureCluster(chars: CharArray, offset: Int, count: Int): Float =
            if (count == 2) 20f else 12f
    }

    @Test
    fun shouldUseFastPath_respectsThresholds() {
        assertFalse(FastLineMeasurer.shouldUseFastPath(512, false))
        assertFalse(FastLineMeasurer.shouldUseFastPath(4096, true))
        assertTrue(FastLineMeasurer.shouldUseFastPath(4097, true))
        assertTrue(FastLineMeasurer.shouldUseFastPath(FastLineMeasurer.HUGE_LINE_THRESHOLD + 1, false))
    }

    @Test
    fun measureRange_handlesAsciiTabsAndSurrogatePairs() {
        val sample = "ab\t\uD83D\uDE00c".toCharArray()
        assertEquals(20f, FastLineMeasurer.measureRange(sample, sample.size, 0, 2, fixedWidthMeasurer), 0.01f)
        assertEquals(60f, FastLineMeasurer.measureRange(sample, sample.size, 0, 3, fixedWidthMeasurer), 0.01f)
        // Surrogate pair (\uD83D\uDE00) occupies 2 chars and measures 20f
        assertEquals(90f, FastLineMeasurer.measureRange(sample, sample.size, 0, sample.size, fixedWidthMeasurer), 0.01f)
    }

    @Test
    fun findWrapBreak_doesNotSplitSurrogatePairsAndAlwaysAdvances() {
        val emoji = "\uD83D\uDE00abc".toCharArray()
        val first = FastLineMeasurer.findWrapBreak(emoji, emoji.size, 0, emoji.size, 5f, fixedWidthMeasurer)
        assertEquals(2, first.offset)
        assertEquals(20f, first.width, 0.01f)

        val second = FastLineMeasurer.findWrapBreak(emoji, emoji.size, 2, emoji.size, 25f, fixedWidthMeasurer)
        assertEquals(4, second.offset) // 'a' + 'b' = 20f <= 25f
        assertEquals(20f, second.width, 0.01f)
    }

    @Test
    fun wrapTwoMegabyteBase64Line_completesQuicklyWithoutSkippingChars() {
        val len = 2_000_000
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        val chars = CharArray(len) { idx -> alphabet[idx and 63] }
        val maxRowWidth = 400f // 40 monospace chars per wrapped row

        val startNs = System.nanoTime()
        var pos = 0
        var rows = 0
        while (pos < len) {
            val brk = FastLineMeasurer.findWrapBreak(
                chars, len, pos, len, maxRowWidth, fixedWidthMeasurer
            )
            assertTrue("Wrap must always advance at $pos", brk.offset > pos)
            assertTrue(brk.width <= maxRowWidth)
            pos = brk.offset
            rows++
        }
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L

        assertEquals(len, pos)
        assertEquals(ceil(len / 40.0).toInt(), rows)
        assertTrue("2M Base64 wrap took ${elapsedMs}ms (> 1500ms)", elapsedMs < 1500L)
    }

    @Test
    fun findDesiredVisibleChar_matchesStartAndEndModes() {
        val line = "0123456789".toCharArray()
        val zero = FastLineMeasurer.findDesiredVisibleChar(line, line.size, 3, 10, 0f, false, fixedWidthMeasurer)
        assertEquals(3, zero.offset)
        assertEquals(0f, zero.width, 0.01f)

        val firstVis = FastLineMeasurer.findDesiredVisibleChar(line, line.size, 0, 10, 25f, false, fixedWidthMeasurer)
        assertEquals(2, firstVis.offset)
        assertEquals(20f, firstVis.width, 0.01f)

        val lastVis = FastLineMeasurer.findDesiredVisibleChar(line, line.size, 0, 10, 25f, true, fixedWidthMeasurer)
        assertEquals(3, lastVis.offset)
        assertEquals(30f, lastVis.width, 0.01f)
    }
}
