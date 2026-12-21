package me.zhanghai.android.files.terminal

import me.zhanghai.android.files.terminal.TerminalUiHelper.ModifierState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalHudAndExtraKeysLogicTest {

    @Test
    fun testModifierStateSingleTapAndStickyLock() {
        assertEquals(ModifierState.ONE_SHOT, TerminalUiHelper.onTap(ModifierState.OFF))
        assertEquals(ModifierState.OFF, TerminalUiHelper.onTap(ModifierState.ONE_SHOT))
        assertEquals(ModifierState.OFF, TerminalUiHelper.onTap(ModifierState.LOCKED))

        assertEquals(ModifierState.LOCKED, TerminalUiHelper.onLongPress(ModifierState.OFF))
        assertEquals(ModifierState.LOCKED, TerminalUiHelper.onLongPress(ModifierState.ONE_SHOT))

        assertEquals(Pair(false, ModifierState.OFF), TerminalUiHelper.consume(ModifierState.OFF))
        assertEquals(Pair(true, ModifierState.OFF), TerminalUiHelper.consume(ModifierState.ONE_SHOT))
        assertEquals(Pair(true, ModifierState.LOCKED), TerminalUiHelper.consume(ModifierState.LOCKED))
    }

    @Test
    fun testApplyModifiersToLettersSymbolsAndAlt() {
        assertEquals("a", TerminalUiHelper.applyModifiersToKey("a", ctrl = false, alt = false))
        assertEquals("\u0003", TerminalUiHelper.applyModifiersToKey("c", ctrl = true, alt = false))
        assertEquals("\u0003", TerminalUiHelper.applyModifiersToKey("C", ctrl = true, alt = false))
        assertEquals("\u001a", TerminalUiHelper.applyModifiersToKey("z", ctrl = true, alt = false))
        assertEquals("\u001b", TerminalUiHelper.applyModifiersToKey("[", ctrl = true, alt = false))

        assertEquals("\u001bx", TerminalUiHelper.applyModifiersToKey("x", ctrl = false, alt = true))
        assertEquals("\u001b/", TerminalUiHelper.applyModifiersToKey("/", ctrl = false, alt = true))
        assertEquals("\u001b\u0003", TerminalUiHelper.applyModifiersToKey("c", ctrl = true, alt = true))
    }

    @Test
    fun testComputeSessionBadgeStatesAndThemes() {
        val systemDark = TerminalUiHelper.computeSessionBadge(
            isRunning = true,
            isRoot = false,
            isTermex = false,
            exitStatus = null,
            isLightChrome = false
        )
        val systemLight = TerminalUiHelper.computeSessionBadge(
            isRunning = true,
            isRoot = false,
            isTermex = false,
            exitStatus = null,
            isLightChrome = true
        )
        val rootDark = TerminalUiHelper.computeSessionBadge(
            isRunning = true,
            isRoot = true,
            isTermex = false,
            exitStatus = null,
            isLightChrome = false
        )
        val termexDark = TerminalUiHelper.computeSessionBadge(
            isRunning = true,
            isRoot = false,
            isTermex = true,
            exitStatus = null,
            isLightChrome = false
        )
        val doneOk = TerminalUiHelper.computeSessionBadge(
            isRunning = false,
            isRoot = false,
            isTermex = false,
            exitStatus = 0,
            isLightChrome = false
        )
        val doneErr = TerminalUiHelper.computeSessionBadge(
            isRunning = false,
            isRoot = false,
            isTermex = false,
            exitStatus = 1,
            isLightChrome = false
        )

        assertTrue(systemDark.label.contains("SH", ignoreCase = true))
        assertTrue(rootDark.label.contains("ROOT", ignoreCase = true))
        assertTrue(termexDark.label.contains("BASH", ignoreCase = true))

        assertNotEquals(systemDark.dotColor, rootDark.dotColor)
        assertNotEquals(systemDark.dotColor, termexDark.dotColor)
        assertNotEquals(doneOk.dotColor, doneErr.dotColor)
        assertFalse(doneOk.label == systemDark.label && doneOk.dotColor == systemDark.dotColor)

        assertNotEquals(systemDark.bgColor, systemLight.bgColor)
        assertNotEquals(systemDark.textColor, systemLight.textColor)
        assertNotEquals(0, systemLight.textColor)
        assertNotEquals(0, systemDark.textColor)
    }

    @Test
    fun testFormatBreadcrumbPathAndElapsedTime() {
        assertEquals("~/sdcard", TerminalUiHelper.formatBreadcrumbPath("/storage/emulated/0"))
        assertEquals("~/Music", TerminalUiHelper.formatBreadcrumbPath("/storage/emulated/0/Music"))
        assertEquals("~/sdcard", TerminalUiHelper.formatBreadcrumbPath("/storage/emulated/0/a.sh"))
        assertEquals("[app]/files", TerminalUiHelper.formatBreadcrumbPath("/data/user/0/com.y.om/files"))
        assertTrue(TerminalUiHelper.formatBreadcrumbPath(null).isNotBlank())

        assertEquals("00:00", TerminalUiHelper.formatElapsedSeconds(0))
        assertEquals("00:00", TerminalUiHelper.formatElapsedSeconds(-5))
        assertEquals("01:05", TerminalUiHelper.formatElapsedSeconds(65))
        assertEquals("1:01:01", TerminalUiHelper.formatElapsedSeconds(3661))
    }

    @Test
    fun runtimeTickLandsOnTheNextWholeSecond() {
        assertEquals(1000L, TerminalUiHelper.millisToNextSecond(10_000L, 10_000L))
        assertEquals(1L, TerminalUiHelper.millisToNextSecond(10_000L, 10_999L))
        assertEquals(750L, TerminalUiHelper.millisToNextSecond(10_000L, 12_250L))
        // No start time, or the wall clock went backwards.
        assertEquals(1000L, TerminalUiHelper.millisToNextSecond(0L, 5_000L))
        assertEquals(1000L, TerminalUiHelper.millisToNextSecond(10_000L, 9_000L))
    }

    /**
     * Ticks that each run 3–20 ms late. Counts the seconds the label skipped and how far, on
     * average, it lagged behind the real elapsed seconds.
     */
    @Test
    fun alignedTicksNeverSkipASecond() {
        val random = java.util.Random(3)
        val start = 1_000_000L
        fun simulate(delay: (Long) -> Long): Pair<Int, Double> {
            var now = start + 137 // the ticker starts at some point within a second
            var shown = (now - start) / 1000
            var skipped = 0
            var lagSum = 0.0
            var lagTime = 0L
            repeat(3_600) {
                val next = now + delay(now) + 3 + random.nextInt(18)
                // Until the tick, the label shows `shown` while the truth moves on.
                for (t in now until next step 1) lagSum += ((t - start) / 1000 - shown).toDouble()
                lagTime += next - now
                now = next
                val value = (now - start) / 1000
                if (value - shown > 1) skipped++
                shown = value
            }
            return skipped to lagSum / lagTime
        }
        val (fixedSkipped, fixedLag) = simulate { 1000L }
        val (alignedSkipped, alignedLag) = simulate { TerminalUiHelper.millisToNextSecond(start, it) }
        println(
            String.format(
                java.util.Locale.ROOT,
                "[RuntimeTicker] 3600 ticks: fixed skipped=%d lag=%.3f s; aligned skipped=%d lag=%.3f s",
                fixedSkipped, fixedLag, alignedSkipped, alignedLag
            )
        )
        assertEquals(0, alignedSkipped)
        assertTrue(fixedSkipped > 0)
        assertTrue(alignedLag < 0.05)
    }
}
