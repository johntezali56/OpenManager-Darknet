/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.terminal.remote

import kotlin.random.Random

/**
 * Waits between the connect attempts of an automatic reconnect: "decorrelated jitter",
 * `wait = uniform(base, min(cap, 3 × previous wait))`, for [budgetMs] in all (the last wait ends
 * exactly there, so the last attempt comes as late as before).
 *
 * The network comes back at some moment `T` the tab cannot know; the tab notices it at its next
 * attempt. For gaps `gᵢ` and `T` uniform over the budget the mean delay is `Σgᵢ² / (2·Σgᵢ)`: the
 * old fixed 2, 3, 5, 8, 12 s gave 246 / 60 = 4.1 s. Smaller gaps are better for that, and random
 * ones keep the tabs that lost one network together (and their port forwards) from hitting the
 * server in the same instant on every retry, which OpenSSH's `MaxStartups` (10 unauthenticated
 * connections by default) answers by dropping some of them.
 */
class ReconnectBackoff(
    private val random: Random = Random.Default,
    private val baseMs: Long = BASE_MS,
    private val capMs: Long = CAP_MS,
    private val budgetMs: Long = BUDGET_MS
) {
    private var previousMs = baseMs

    /** Time waited so far. */
    var waitedMs = 0L
        private set

    /** The wait before the next attempt, or null when the budget is spent. */
    fun nextWaitMs(): Long? {
        val remaining = budgetMs - waitedMs
        if (remaining <= 0) return null
        val upper = minOf(capMs, previousMs * 3)
        var wait = if (upper <= baseMs) baseMs else baseMs + random.nextLong(upper - baseMs + 1)
        previousMs = wait
        // A remainder shorter than one base wait is not worth another attempt: wait it out now.
        if (remaining - wait < baseMs) wait = remaining
        waitedMs += wait
        return wait
    }

    companion object {
        const val BASE_MS = 2_000L
        const val CAP_MS = 8_000L
        /** About half a minute, as the fixed waits gave. */
        const val BUDGET_MS = 30_000L
    }
}
