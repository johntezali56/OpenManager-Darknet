/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.terminal.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import kotlin.random.Random

class ReconnectBackoffTest {

    /** The fixed waits the reconnect had before. */
    private val legacyWaits = longArrayOf(2_000, 3_000, 5_000, 8_000, 12_000)

    /** Attempt times of one reconnect: the first at 0, then after each wait. */
    private fun attempts(waits: List<Long>): LongArray {
        val times = LongArray(waits.size + 1)
        for (i in waits.indices) times[i + 1] = times[i] + waits[i]
        return times
    }

    private fun jittered(random: Random): List<Long> {
        val backoff = ReconnectBackoff(random)
        return generateSequence { backoff.nextWaitMs() }.toList()
    }

    @Test
    fun waitsStayWithinBoundsAndSpendExactlyTheBudget() {
        val random = Random(7)
        repeat(10_000) {
            val waits = jittered(random)
            assertEquals(ReconnectBackoff.BUDGET_MS, waits.sum())
            for (wait in waits) {
                assertTrue("wait $wait", wait >= ReconnectBackoff.BASE_MS)
                // The last wait may absorb a remainder shorter than one base wait.
                assertTrue("wait $wait", wait < ReconnectBackoff.CAP_MS + ReconnectBackoff.BASE_MS)
            }
        }
    }

    @Test
    fun sameSeedSameWaits() {
        assertEquals(jittered(Random(99)), jittered(Random(99)))
    }

    @Test
    fun spentBudgetStopsRetrying() {
        val backoff = ReconnectBackoff(Random(1), baseMs = 1_000, capMs = 1_000, budgetMs = 3_000)
        assertEquals(1_000L, backoff.nextWaitMs())
        assertEquals(1_000L, backoff.nextWaitMs())
        assertEquals(1_000L, backoff.nextWaitMs())
        assertNull(backoff.nextWaitMs())
        assertEquals(3_000L, backoff.waitedMs)
    }

    @Test
    fun legacyMeanDelayIsTheClosedForm() {
        // Σg² / (2·Σg) = (4 + 9 + 25 + 64 + 144) / 60 s.
        val g = legacyWaits
        val closedForm = g.sumOf { it * it }.toDouble() / (2 * g.sum())
        assertEquals(4_100.0, closedForm, 0.5)
    }

    /**
     * The network returns at a uniform moment of the budget; the tab notices it at its next
     * attempt. Prints mean and p95 of that delay, and the attempts made in all.
     */
    @Test
    fun jitterNoticesTheNetworkSoonerThanTheFixedWaits() {
        val random = Random(2026)
        val trials = 20_000
        val legacy = attempts(legacyWaits.toList())
        val legacyDelays = DoubleArray(trials)
        val delays = DoubleArray(trials)
        var attemptsTotal = 0L
        for (i in 0 until trials) {
            val back = random.nextDouble() * ReconnectBackoff.BUDGET_MS
            legacyDelays[i] = legacy.first { it >= back } - back
            val times = attempts(jittered(random))
            attemptsTotal += times.size
            delays[i] = times.first { it >= back } - back
        }
        legacyDelays.sort()
        delays.sort()
        val legacyMean = legacyDelays.average()
        val mean = delays.average()
        val legacyP95 = legacyDelays[trials * 95 / 100]
        val p95 = delays[trials * 95 / 100]
        val meanAttempts = attemptsTotal.toDouble() / trials
        println(
            String.format(
                Locale.ROOT,
                "[Reconnect] network back at uniform T in 30 s, %d trials%n" +
                    "[Reconnect]   before  delay mean=%6.0f ms  p95=%6.0f ms  attempts=%.2f%n" +
                    "[Reconnect]   after   delay mean=%6.0f ms  p95=%6.0f ms  attempts=%.2f",
                trials, legacyMean, legacyP95, legacy.size.toDouble(), mean, p95, meanAttempts
            )
        )
        assertTrue("mean $mean vs $legacyMean", mean < 0.75 * legacyMean)
        assertTrue("p95 $p95 vs $legacyP95", p95 < 0.75 * legacyP95)
    }

    /**
     * Sixteen tabs (or forwards) lose the same network at once. Counts, after the first attempt,
     * the most attempts that reach the server within any 100 ms.
     */
    @Test
    fun tabsThatFailTogetherDoNotRetryTogether() {
        val tabs = 16
        val random = Random(5)
        val legacyTimes = (0 until tabs).flatMap { attempts(legacyWaits.toList()).drop(1) }
        val times = (0 until tabs).flatMap { attempts(jittered(random)).drop(1) }
        fun burst(all: List<Long>): Int {
            val sorted = all.sorted()
            var best = 0
            var start = 0
            for (end in sorted.indices) {
                while (sorted[end] - sorted[start] >= 100) start++
                best = maxOf(best, end - start + 1)
            }
            return best
        }
        // The last attempt of every tab lands on the budget's end, as before: count the retries.
        val legacyBurst = burst(legacyTimes.filter { it < ReconnectBackoff.BUDGET_MS })
        val burst = burst(times.filter { it < ReconnectBackoff.BUDGET_MS })
        println(
            String.format(
                Locale.ROOT,
                "[Reconnect] %d tabs, most retries within 100 ms: before=%d after=%d", tabs, legacyBurst, burst
            )
        )
        assertEquals(tabs, legacyBurst)
        // About 100 retries spread over 30 s: a few may still meet by chance.
        assertTrue("burst $burst", burst <= tabs / 3)
    }
}
