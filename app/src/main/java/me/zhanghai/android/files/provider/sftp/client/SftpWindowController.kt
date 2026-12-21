/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.provider.sftp.client

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max

/**
 * How many requests a pipelined SFTP stream keeps outstanding, and how long it waits for one.
 *
 * The pipe is full when the bytes in flight reach the bandwidth-delay product `B × minRtt`. Below
 * it the link idles between replies; above it the extra requests only wait in some queue on the
 * path, which raises the round trip of everything sharing the connection (the SSH terminal too)
 * without moving a byte faster. So the window:
 * - starts small ([initialWindow]) and grows by one request per reply (doubling per round trip)
 *   while the smoothed round trip stays within [GROW_RTT_RATIO] of the smallest one seen, that is
 *   while no queue builds up;
 * - after that grows by `1 / window` per reply (one request per round trip);
 * - when the round trip passes [BACKOFF_RTT_RATIO] of the smallest one (a queue: ours or someone
 *   else's), shrinks at most once per round trip. At a steady rate the bytes in flight are
 *   `rate × RTT` (Little's law), so `window × GROW_RTT_RATIO × minRtt / SRTT` is the window that
 *   brings the round trip back to the target; the factor is kept within
 *   [[MAX_BACKOFF_FACTOR], [BACKOFF_FACTOR]] (a deep queue drains in a few round trips, a noisy
 *   one costs little) and the window never goes below [GROW_RTT_RATIO] × the measured
 *   bandwidth-delay product;
 * - every [MIN_RTT_WINDOW_NS] without a new smallest round trip, drops to [minWindow] for one
 *   round trip to measure it again, so a route change is followed and our own queue cannot pass
 *   for the path's delay.
 *
 * Round trips are smoothed as in RFC 6298 (`α = 1/8`, `β = 1/4`) and the wait for a reply is
 * `SRTT + 4·RTTVAR`, kept between [MIN_TIMEOUT_MILLIS] and the caller's timeout.
 *
 * Only replies the stream had to wait for give a round trip: one that was already there when it
 * was needed arrived at some unknown earlier time (the reader of the stream was the slow side, and
 * a bigger window would not help then either).
 */
class SftpWindowController internal constructor(
    initialWindow: Int,
    minWindow: Int,
    maxWindow: Int,
    private val timeoutCapMillis: Long,
    private val adaptive: Boolean,
    private val clock: Clock
) {
    fun interface Clock {
        fun nanoTime(): Long

        companion object {
            val SYSTEM = Clock { System.nanoTime() }
        }
    }

    /** Whether the window may grow past the caller's depth (no explicit cap was given). */
    private var automaticCeiling = false

    var maxWindow: Int = maxWindow.coerceAtLeast(1)
        private set
    val minWindow: Int = minWindow.coerceIn(1, this.maxWindow)
    private var cwnd: Double = initialWindow.coerceIn(this.minWindow, this.maxWindow).toDouble()

    /** Requests that may be outstanding now. */
    val window: Int
        get() = cwnd.toInt().coerceIn(minWindow, maxWindow)

    /** Smoothed round trip, -1 until measured. */
    var srttNs = -1L
        private set
    var rttVarNs = 0L
        private set
    /** Smallest round trip of the last [MIN_RTT_WINDOW_NS], -1 until measured. */
    var minRttNs = -1L
        private set
    private var minRttStampNs = 0L
    /** Round trips measured, for [timeoutMillis]. */
    var samples = 0
        private set

    var slowStart = true
        private set
    private var lastBackoffNs = Long.MIN_VALUE
    private var probing = false
    private var probeEndNs = 0L
    private var probeMinNs = 0L
    private var cwndBeforeProbe = 0.0

    private var deliveredBytes = 0L
    private var intervalStartNs = UNSET
    private var intervalStartBytes = 0L
    /** Largest delivery rate of the last [MIN_RTT_WINDOW_NS], in bytes per second. */
    var maxRateBytesPerSecond = 0.0
        private set
    private var maxRateStampNs = 0L

    fun nowNs(): Long = clock.nanoTime()

    /**
     * Requests needed to fill the pipe at the measured rate and smallest round trip:
     * `ceil(B × minRtt / chunkSize)`, 0 until both are known.
     */
    fun bdpChunks(chunkSize: Int): Int {
        if (minRttNs <= 0 || maxRateBytesPerSecond <= 0.0 || chunkSize <= 0) return 0
        val bytes = maxRateBytesPerSecond * minRttNs / NANOS_PER_SECOND
        return ceil(bytes / chunkSize).coerceAtMost(Int.MAX_VALUE.toDouble()).toInt()
    }

    /**
     * A reply of [bytes] arrived for a request sent at [sentAtNs]. [waited] tells whether the stream
     * had to wait for it, so that now is when it arrived.
     */
    fun onReply(sentAtNs: Long, bytes: Int, waited: Boolean, chunkSize: Int) {
        val now = clock.nanoTime()
        if (bytes > 0) deliveredBytes += bytes
        if (!waited) return
        val elapsed = now - sentAtNs
        // A clock that went backwards, or a request sent "after" now, measures nothing.
        if (elapsed < 0) return
        val rtt = max(elapsed, MIN_RTT_SAMPLE_NS)
        updateRtt(rtt)
        if (!adaptive) return
        updateRate(now)
        if (probing) {
            probeMinNs = minOf(probeMinNs, rtt)
            if (now - probeEndNs >= 0) {
                probing = false
                minRttNs = probeMinNs
                minRttStampNs = now
                cwnd = cwndBeforeProbe
            }
            return
        }
        if (minRttNs < 0 || rtt <= minRttNs) {
            minRttNs = rtt
            minRttStampNs = now
        } else if (now - minRttStampNs > MIN_RTT_WINDOW_NS) {
            if (cwnd > minWindow) {
                probing = true
                probeMinNs = rtt
                probeEndNs = now + max(PROBE_RTT_NS, srttNs)
                cwndBeforeProbe = cwnd
                cwnd = minWindow.toDouble()
                return
            }
            // Already at the smallest window: this round trip has no queue of ours in it.
            minRttNs = rtt
            minRttStampNs = now
        }
        adjustWindow(now, chunkSize)
    }

    /** RFC 6298 §2: RTTVAR first, from the SRTT before this sample. */
    private fun updateRtt(rtt: Long) {
        if (srttNs < 0) {
            srttNs = rtt
            rttVarNs = rtt / 2
        } else {
            rttVarNs += (abs(srttNs - rtt) - rttVarNs) / 4
            srttNs += (rtt - srttNs) / 8
        }
        samples++
    }

    /** Bytes delivered per round trip, sampled once per SRTT; the window keeps the largest. */
    private fun updateRate(now: Long) {
        if (intervalStartNs == UNSET) {
            intervalStartNs = now
            intervalStartBytes = deliveredBytes
            return
        }
        val elapsed = now - intervalStartNs
        if (elapsed < max(srttNs, MIN_RATE_INTERVAL_NS)) return
        val rate = (deliveredBytes - intervalStartBytes).toDouble() * NANOS_PER_SECOND / elapsed
        if (rate >= maxRateBytesPerSecond || now - maxRateStampNs > MIN_RTT_WINDOW_NS) {
            maxRateBytesPerSecond = rate
            maxRateStampNs = now
        }
        intervalStartNs = now
        intervalStartBytes = deliveredBytes
    }

    private fun adjustWindow(now: Long, chunkSize: Int) {
        val srtt = srttNs
        val minRtt = minRttNs
        // Ratios as products: no division, and a zero round trip cannot divide by zero.
        when {
            srtt * GROW_RTT_DEN <= minRtt * GROW_RTT_NUM -> {
                cwnd += if (slowStart) 1.0 else 1.0 / cwnd
            }
            srtt * BACKOFF_RTT_DEN > minRtt * BACKOFF_RTT_NUM -> {
                slowStart = false
                if (now - lastBackoffNs >= srtt || lastBackoffNs == Long.MIN_VALUE) {
                    val floor = max(
                        minWindow.toDouble(), ceil(bdpChunks(chunkSize) * GROW_RTT_NUM.toDouble() / GROW_RTT_DEN)
                    )
                    val factor = (GROW_RTT_RATIO * minRtt / srtt).coerceIn(MAX_BACKOFF_FACTOR, BACKOFF_FACTOR)
                    cwnd = max(floor, cwnd * factor).coerceAtMost(cwnd)
                    lastBackoffNs = now
                }
            }
            else -> slowStart = false
        }
        cwnd = cwnd.coerceIn(minWindow.toDouble(), maxWindow.toDouble())
    }

    /**
     * The server answers with less than asked: requests are now [newChunkSize] bytes. Without an
     * explicit cap the ceiling stays a byte budget ([adaptiveCeiling]), so the window may grow to
     * the same bytes in flight. It does not jump there: a short reply is just as often the end of
     * a small file, and then every extra request is speculation.
     */
    fun onChunkSizeChanged(oldChunkSize: Int, newChunkSize: Int) {
        if (!adaptive || oldChunkSize <= 0 || newChunkSize <= 0 || oldChunkSize == newChunkSize) return
        if (automaticCeiling) maxWindow = adaptiveCeiling(newChunkSize)
        cwnd = cwnd.coerceIn(minWindow.toDouble(), maxWindow.toDouble())
        cwndBeforeProbe = cwndBeforeProbe.coerceIn(minWindow.toDouble(), maxWindow.toDouble())
    }

    /** How long to wait for one reply: `clamp(SRTT + 4·RTTVAR, MIN_TIMEOUT_MILLIS, cap)`. */
    fun timeoutMillis(): Long {
        if (!adaptive || samples < MIN_SAMPLES_FOR_TIMEOUT) return timeoutCapMillis
        val floor = minOf(MIN_TIMEOUT_MILLIS, timeoutCapMillis)
        val rtoMillis = (srttNs + 4 * rttVarNs + NANOS_PER_MILLI - 1) / NANOS_PER_MILLI
        return rtoMillis.coerceIn(floor, timeoutCapMillis)
    }

    companion object {
        /** First requests of a read: a small file or a peek at a file's head costs little. */
        const val INITIAL_READ_WINDOW = 4
        const val MIN_WINDOW = 4
        /**
         * Bytes in flight past which more requests cannot help: sshj's channel window is 2 MiB
         * (`ConnectionImpl.windowSize`), and OpenSSH grants 2 MiB as well (`CHAN_SES_WINDOW_DEFAULT`).
         */
        const val ADAPTIVE_WINDOW_BYTES = 2 * 1024 * 1024
        /** Upper bound on requests whatever their size (a server capping replies to 4 KiB). */
        const val MAX_ADAPTIVE_REQUESTS = 128

        private const val GROW_RTT_NUM = 5L
        private const val GROW_RTT_DEN = 4L
        private const val BACKOFF_RTT_NUM = 7L
        private const val BACKOFF_RTT_DEN = 4L
        /** Ratio of the smallest round trip under which no queue is building: 1.25. */
        const val GROW_RTT_RATIO = GROW_RTT_NUM.toDouble() / GROW_RTT_DEN
        /** Ratio of the smallest round trip over which a queue is building: 1.75. */
        const val BACKOFF_RTT_RATIO = BACKOFF_RTT_NUM.toDouble() / BACKOFF_RTT_DEN
        /** Smallest shrink per round trip, for a queue just past [BACKOFF_RTT_RATIO]. */
        const val BACKOFF_FACTOR = 0.85
        /** Largest shrink per round trip, as TCP's multiplicative decrease. */
        const val MAX_BACKOFF_FACTOR = 0.5

        /** As BBR's min_rtt filter: 10 s, then a 200 ms probe at the smallest window. */
        const val MIN_RTT_WINDOW_NS = 10_000_000_000L
        const val PROBE_RTT_NS = 200_000_000L
        /** Never shorter than this once measured: a slow disk on the server is not a dead link. */
        const val MIN_TIMEOUT_MILLIS = 10_000L
        const val MIN_SAMPLES_FOR_TIMEOUT = 4

        private const val MIN_RTT_SAMPLE_NS = 1_000L
        private const val MIN_RATE_INTERVAL_NS = 1_000_000L
        private const val NANOS_PER_MILLI = 1_000_000L
        private const val NANOS_PER_SECOND = 1_000_000_000.0
        private const val UNSET = Long.MIN_VALUE

        /** Requests that fit [ADAPTIVE_WINDOW_BYTES], at most [MAX_ADAPTIVE_REQUESTS]. */
        fun adaptiveCeiling(chunkSize: Int): Int =
            (ADAPTIVE_WINDOW_BYTES / chunkSize.coerceAtLeast(1)).coerceIn(1, MAX_ADAPTIVE_REQUESTS)

        /**
         * A stream's controller: with [cap] the window never passes it; without one it may grow
         * to [adaptiveCeiling].
         */
        fun create(
            initialWindow: Int,
            chunkSize: Int,
            cap: Int?,
            timeoutMillis: Long,
            clock: Clock = Clock.SYSTEM
        ): SftpWindowController {
            val maxWindow = cap?.coerceAtLeast(1) ?: adaptiveCeiling(chunkSize)
            return SftpWindowController(
                initialWindow, MIN_WINDOW, maxWindow, timeoutMillis, adaptive = true, clock = clock
            ).also { it.automaticCeiling = cap == null }
        }

        /** A constant window and timeout, as the streams had before. */
        fun fixed(window: Int, timeoutMillis: Long, clock: Clock = Clock.SYSTEM): SftpWindowController =
            SftpWindowController(window, window, window, timeoutMillis, adaptive = false, clock = clock)
    }
}
