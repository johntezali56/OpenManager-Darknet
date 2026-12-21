/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.provider.sftp.client

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.util.Random
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * The window controller alone, and the pipelined streams over a simulated link: one bottleneck of
 * [SimLink.bytesPerSecond] serving replies in order (a FIFO queue, as a router or the server's
 * socket), a fixed base round trip, and optionally a delay of its own per request. Time is virtual:
 * a future's `get` moves the clock to the reply's arrival, so every run is deterministic.
 */
class SftpWindowControllerTest {

    private class SimClock : SftpWindowController.Clock {
        var now = 0L
        override fun nanoTime(): Long = now
    }

    private class SimFuture<T>(
        private val clock: SimClock,
        val arrivalNs: Long,
        private val value: T
    ) : Future<T> {
        private var cancelled = false
        override fun cancel(mayInterruptIfRunning: Boolean): Boolean {
            cancelled = true
            return true
        }
        override fun isCancelled(): Boolean = cancelled
        override fun isDone(): Boolean = cancelled || clock.now >= arrivalNs
        override fun get(): T = get(Long.MAX_VALUE, TimeUnit.NANOSECONDS)
        override fun get(timeout: Long, unit: TimeUnit): T {
            val waitNs = arrivalNs - clock.now
            val timeoutNs = unit.toNanos(timeout)
            if (waitNs > timeoutNs) {
                clock.now += timeoutNs
                throw TimeoutException()
            }
            if (waitNs > 0) clock.now = arrivalNs
            return value
        }
    }

    private class SimLink(
        val clock: SimClock,
        val bytesPerSecond: Double,
        val baseRttNs: Long,
        val extraDelayNs: (sentAtNs: Long) -> Long = { 0L }
    ) {
        private var linkFreeNs = 0L
        var requests = 0
        var bytesOnWire = 0L
        val rttsNs = ArrayList<Long>()

        /** Arrival time of the reply to a request of [bytes] sent now. */
        fun send(bytes: Int): Long {
            val now = clock.now
            requests++
            bytesOnWire += bytes
            val start = maxOf(now + baseRttNs / 2, linkFreeNs)
            linkFreeNs = start + (bytes * 1e9 / bytesPerSecond).toLong()
            val arrival = linkFreeNs + baseRttNs / 2 + extraDelayNs(now)
            rttsNs += arrival - now
            return arrival
        }

        fun meanRttMs(): Double = rttsNs.average() / 1e6
        fun p95RttMs(): Double = rttsNs.sorted()[(rttsNs.size * 95 / 100).coerceAtMost(rttsNs.size - 1)] / 1e6
    }

    private fun payloadByte(offset: Long): Byte = ((offset * 31 + (offset ushr 8)) and 0xFF).toByte()

    private class Run(
        val label: String,
        val millis: Double,
        val bytes: Long,
        val requests: Int,
        val bytesOnWire: Long,
        val meanRttMs: Double,
        val p95RttMs: Double,
        val finalWindow: Int,
        val timeoutMillis: Long
    ) {
        val mbPerSecond: Double get() = if (millis <= 0) 0.0 else bytes / 1e6 / (millis / 1e3)
    }

    /** Reads [readBytes] of a [fileSize]-byte file (all of it when null) over [link]. */
    private fun simulateRead(
        label: String,
        link: SimLink,
        window: SftpWindowController,
        fileSize: Long,
        readBytes: Long? = null,
        serverCap: Int = Int.MAX_VALUE,
        chunkSize: Int = SftpPipelinedReader.DEFAULT_READ_CHUNK_SIZE
    ): Run {
        val clock = link.clock
        val reader = SftpPipelinedReader(
            chunkSize = chunkSize,
            readAsync = { offset, length ->
                val n = if (offset >= fileSize) 0 else minOf(length.toLong(), serverCap.toLong(), fileSize - offset).toInt()
                val data = ByteArray(n) { payloadByte(offset + it) }
                // An empty reply is a small status packet.
                SimFuture(clock, link.send(maxOf(n, 32)), ByteBuffer.wrap(data))
            },
            window = window
        )
        val limit = readBytes ?: fileSize
        val buf = ByteArray(64 * 1024)
        var position = 0L
        reader.use { input ->
            while (position < limit) {
                val n = input.read(buf, 0, minOf(buf.size.toLong(), limit - position).toInt())
                if (n < 0) break
                for (i in 0 until n) {
                    if (buf[i] != payloadByte(position + i)) throw AssertionError("$label: byte ${position + i}")
                }
                position += n
            }
        }
        assertEquals("$label: bytes read", limit, position)
        return Run(
            label, clock.now / 1e6, position, link.requests, link.bytesOnWire, link.meanRttMs(),
            link.p95RttMs(), window.window, window.timeoutMillis()
        )
    }

    private fun simulateWrite(label: String, link: SimLink, window: SftpWindowController, size: Int): Run {
        val clock = link.clock
        val target = ByteArray(size)
        val writer = SftpPipelinedWriter(
            writeAsync = { offset, data, off, len ->
                System.arraycopy(data, off, target, offset.toInt(), len)
                SimFuture(clock, link.send(len), Unit)
            },
            window = window
        )
        val source = ByteArray(size) { payloadByte(it.toLong()) }
        writer.use { out ->
            var pos = 0
            while (pos < size) {
                val n = minOf(48 * 1024, size - pos)
                out.write(source, pos, n)
                pos += n
            }
        }
        assertArrayEquals("$label: bytes written", source, target)
        return Run(
            label, clock.now / 1e6, size.toLong(), link.requests, link.bytesOnWire, link.meanRttMs(),
            link.p95RttMs(), window.window, window.timeoutMillis()
        )
    }

    private fun legacyRead(clock: SimClock) =
        SftpWindowController.fixed(SftpPipelinedReader.DEFAULT_MAX_IN_FLIGHT, 30_000L, clock)

    private fun adaptiveRead(clock: SimClock) = SftpWindowController.create(
        SftpWindowController.INITIAL_READ_WINDOW, SftpPipelinedReader.DEFAULT_READ_CHUNK_SIZE, null,
        30_000L, clock
    )

    private fun legacyWrite(clock: SimClock) =
        SftpWindowController.fixed(SftpPipelinedWriter.DEFAULT_MAX_IN_FLIGHT, 30_000L, clock)

    private fun adaptiveWrite(clock: SimClock) = SftpWindowController.create(
        SftpPipelinedWriter.DEFAULT_MAX_IN_FLIGHT, SftpPipelinedWriter.DEFAULT_WRITE_CHUNK_SIZE, null,
        30_000L, clock
    )

    private fun print(scenario: String, before: Run, after: Run) {
        println("[SftpWindow] $scenario")
        for (run in listOf(before, after)) {
            println(
                String.format(
                    java.util.Locale.ROOT,
                    "[SftpWindow]   %-8s time=%9.1f ms  rate=%7.2f MB/s  requests=%5d  wire=%9d B  " +
                        "rtt mean=%7.1f p95=%7.1f ms  window=%3d  timeout=%5d ms",
                    run.label, run.millis, run.mbPerSecond, run.requests, run.bytesOnWire, run.meanRttMs,
                    run.p95RttMs, run.finalWindow, run.timeoutMillis
                )
            )
        }
    }

    private fun readBoth(
        scenario: String,
        bytesPerSecond: Double,
        baseRttMs: Long,
        fileSize: Long,
        readBytes: Long? = null,
        serverCap: Int = Int.MAX_VALUE,
        extraDelayNs: (Long) -> Long = { 0L }
    ): Pair<Run, Run> {
        val beforeClock = SimClock()
        val before = simulateRead(
            "before", SimLink(beforeClock, bytesPerSecond, baseRttMs * 1_000_000, extraDelayNs),
            legacyRead(beforeClock), fileSize, readBytes, serverCap
        )
        val afterClock = SimClock()
        val after = simulateRead(
            "after", SimLink(afterClock, bytesPerSecond, baseRttMs * 1_000_000, extraDelayNs),
            adaptiveRead(afterClock), fileSize, readBytes, serverCap
        )
        print(scenario, before, after)
        return before to after
    }

    // --- Pipelined streams over the simulated link -------------------------------------------------

    @Test
    fun smallFileReadSendsFewSpeculativeRequests() {
        val (before, after) = readBoth("16 KiB file, 180 ms, 12.5 MB/s", 12.5e6, 180, 16 * 1024L)
        // One reply carries the file and the next says EOF; the rest is speculation. The short
        // reply refills the pipe from where it ended (it may be a server cap): twice a window.
        assertTrue(
            "after requests ${after.requests}", after.requests <= 2 * SftpWindowController.INITIAL_READ_WINDOW + 1
        )
        assertTrue(before.requests >= 2 * SftpPipelinedReader.DEFAULT_MAX_IN_FLIGHT)
        assertTrue(after.millis <= before.millis)
    }

    @Test
    fun peekAtTheHeadOfALargeFileDownloadsLittleMore() {
        val (before, after) = readBoth(
            "16 KiB head of a 64 MiB file, 180 ms, 12.5 MB/s", 12.5e6, 180, 64L shl 20, readBytes = 16 * 1024L
        )
        val chunk = SftpPipelinedReader.DEFAULT_READ_CHUNK_SIZE.toLong()
        assertTrue(after.bytesOnWire <= 2 * SftpWindowController.INITIAL_READ_WINDOW * chunk)
        assertTrue(before.bytesOnWire >= 32 * chunk)
        assertTrue(before.bytesOnWire >= 4 * after.bytesOnWire)
    }

    @Test
    fun longFatLinkFillsTheChannelWindow() {
        val (before, after) = readBoth("64 MiB, 180 ms, 12.5 MB/s (BDP 2.25 MB)", 12.5e6, 180, 64L shl 20)
        // 32 × 32 KiB per 180 ms is 5.8 MB/s; 64 × 32 KiB (the 2 MiB channel window) is 11.7 MB/s.
        assertTrue("before ${before.mbPerSecond}", before.mbPerSecond < 6.0)
        // Slow start takes log2(64 / 4) = 4 round trips to get there.
        assertTrue("after ${after.mbPerSecond}", after.mbPerSecond > 1.7 * before.mbPerSecond)
        assertEquals(SftpWindowController.adaptiveCeiling(SftpPipelinedReader.DEFAULT_READ_CHUNK_SIZE), after.finalWindow)
    }

    @Test
    fun lanKeepsThroughputWithoutQueueing() {
        val (before, after) = readBoth("64 MiB, 2 ms, 100 MB/s (BDP 6 requests)", 100e6, 2, 64L shl 20)
        assertTrue("after ${after.mbPerSecond}", after.mbPerSecond >= 0.95 * before.mbPerSecond)
        assertTrue("rtt ${after.meanRttMs} vs ${before.meanRttMs}", after.meanRttMs < 0.6 * before.meanRttMs)
    }

    @Test
    fun deepBufferDoesNotFillWithOurReads() {
        val (before, after) = readBoth("8 MiB, 50 ms, 1 MB/s, deep buffer", 1e6, 50, 8L shl 20)
        // Fixed 32 × 32 KiB queues a second at a 1 MB/s link: every other packet on the connection
        // (a keystroke in the terminal) waits behind it.
        assertTrue("after ${after.mbPerSecond}", after.mbPerSecond >= 0.95 * before.mbPerSecond)
        assertTrue("rtt ${after.meanRttMs} vs ${before.meanRttMs}", after.meanRttMs < 0.25 * before.meanRttMs)
    }

    @Test
    fun queueOfAnotherFlowShrinksTheWindowAndItRecovers() {
        // Someone else's queue adds 0..300 ms from 3 s to 6 s.
        val extra = { t: Long ->
            if (t in 3_000_000_000L until 6_000_000_000L) (t - 3_000_000_000L) / 10 else 0L
        }
        val (before, after) = readBoth(
            "64 MiB, 40 ms, 12.5 MB/s, bloat 3-6 s", 12.5e6, 40, 64L shl 20, extraDelayNs = extra
        )
        assertTrue("after ${after.mbPerSecond}", after.mbPerSecond >= 0.9 * before.mbPerSecond)
    }

    @Test
    fun serverCappedRepliesKeepTheBytesInFlight() {
        val (before, after) = readBoth(
            "32 MiB, server caps replies at 16 KiB, 180 ms, 12.5 MB/s", 12.5e6, 180, 32L shl 20,
            serverCap = 16 * 1024
        )
        // 32 × 16 KiB per 180 ms is 2.9 MB/s; the ceiling follows the chunk to 128 × 16 KiB.
        assertTrue("after ${after.mbPerSecond} before ${before.mbPerSecond}", after.mbPerSecond > 3 * before.mbPerSecond)
        assertEquals(SftpWindowController.adaptiveCeiling(16 * 1024), after.finalWindow)
    }

    @Test
    fun reorderedRepliesStillReadEveryByteInOrder() {
        val random = Random(42)
        // ±30 ms of jitter on a 40 ms path: replies arrive out of order.
        val jitter = { _: Long -> (random.nextInt(60) * 1_000_000L) }
        val clock = SimClock()
        val window = adaptiveRead(clock)
        val run = simulateRead("after", SimLink(clock, 12.5e6, 40_000_000, jitter), window, 16L shl 20)
        assertEquals(16L shl 20, run.bytes)
        assertTrue(window.window in window.minWindow..window.maxWindow)
    }

    @Test
    fun writesFillTheLongFatLinkAndDrainTheDeepBuffer() {
        val wanBeforeClock = SimClock()
        val wanBefore = simulateWrite(
            "before", SimLink(wanBeforeClock, 12.5e6, 180_000_000), legacyWrite(wanBeforeClock), 32 shl 20
        )
        val wanAfterClock = SimClock()
        val wanAfter = simulateWrite(
            "after", SimLink(wanAfterClock, 12.5e6, 180_000_000), adaptiveWrite(wanAfterClock), 32 shl 20
        )
        print("write 32 MiB, 180 ms, 12.5 MB/s", wanBefore, wanAfter)
        assertTrue(wanAfter.mbPerSecond > 1.7 * wanBefore.mbPerSecond)

        val bloatBeforeClock = SimClock()
        val bloatBefore = simulateWrite(
            "before", SimLink(bloatBeforeClock, 1e6, 50_000_000), legacyWrite(bloatBeforeClock), 8 shl 20
        )
        val bloatAfterClock = SimClock()
        val bloatAfter = simulateWrite(
            "after", SimLink(bloatAfterClock, 1e6, 50_000_000), adaptiveWrite(bloatAfterClock), 8 shl 20
        )
        print("write 8 MiB, 50 ms, 1 MB/s, deep buffer", bloatBefore, bloatAfter)
        assertTrue(bloatAfter.mbPerSecond >= 0.95 * bloatBefore.mbPerSecond)
        assertTrue(bloatAfter.meanRttMs < 0.5 * bloatBefore.meanRttMs)
    }

    // --- The controller alone ----------------------------------------------------------------------

    private fun controller(clock: SimClock, initial: Int = 4, cap: Int? = null, timeout: Long = 30_000L) =
        SftpWindowController.create(initial, 32 * 1024, cap, timeout, clock)

    /** A reply that took [rttMs] and that the stream waited for. */
    private fun SftpWindowController.reply(clock: SimClock, rttMs: Long, bytes: Int = 32 * 1024) {
        val sent = clock.now
        clock.now += rttMs * 1_000_000
        onReply(sent, bytes, waited = true, chunkSize = 32 * 1024)
    }

    @Test
    fun roundTripFollowsRfc6298() {
        val clock = SimClock()
        val c = controller(clock)
        c.reply(clock, 100)
        assertEquals(100_000_000L, c.srttNs)
        assertEquals(50_000_000L, c.rttVarNs)
        c.reply(clock, 200)
        // RTTVAR = 3/4·50 + 1/4·|100 − 200| = 62.5; SRTT = 7/8·100 + 1/8·200 = 112.5.
        assertEquals(62_500_000L, c.rttVarNs)
        assertEquals(112_500_000L, c.srttNs)
        assertEquals(2, c.samples)
    }

    @Test
    fun timeoutIsTheCallersUntilMeasuredThenRtoWithinBounds() {
        val clock = SimClock()
        val c = controller(clock)
        repeat(3) { c.reply(clock, 5) }
        assertEquals(30_000L, c.timeoutMillis())
        c.reply(clock, 5)
        // SRTT + 4·RTTVAR is a few ms: the floor keeps a slow server disk from failing the read.
        assertEquals(SftpWindowController.MIN_TIMEOUT_MILLIS, c.timeoutMillis())

        val slow = SimClock()
        val s = controller(slow)
        repeat(8) { s.reply(slow, 9_000) }
        val rto = (s.srttNs + 4 * s.rttVarNs + 999_999) / 1_000_000
        assertTrue(rto > SftpWindowController.MIN_TIMEOUT_MILLIS)
        assertEquals(rto, s.timeoutMillis())

        val capped = SimClock()
        val k = controller(capped, timeout = 2_000L)
        repeat(8) { k.reply(capped, 5) }
        assertEquals(2_000L, k.timeoutMillis())
    }

    @Test
    fun repliesNotWaitedForAndBackwardClocksMeasureNothing() {
        val clock = SimClock()
        val c = controller(clock)
        clock.now = 5_000_000_000L
        c.onReply(clock.now - 50_000_000L, 32 * 1024, waited = false, chunkSize = 32 * 1024)
        assertEquals(0, c.samples)
        // Sent "after" now: a clock that went backwards.
        c.onReply(clock.now + 1_000_000L, 32 * 1024, waited = true, chunkSize = 32 * 1024)
        assertEquals(0, c.samples)
        assertEquals(-1L, c.srttNs)
        // Zero elapsed counts as the smallest measurable round trip, never zero.
        c.onReply(clock.now, 32 * 1024, waited = true, chunkSize = 32 * 1024)
        assertEquals(1, c.samples)
        assertTrue(c.srttNs > 0)
        assertTrue(c.minRttNs > 0)
    }

    @Test
    fun slowStartDoublesPerRoundTripUpToAnExplicitCap() {
        val clock = SimClock()
        val c = controller(clock, cap = 20)
        repeat(100) { c.reply(clock, 50) }
        assertEquals(20, c.window)
        assertEquals(20, c.maxWindow)
    }

    @Test
    fun explicitCapBelowTheMinimumIsHonoured() {
        val clock = SimClock()
        val c = controller(clock, cap = 2)
        assertEquals(2, c.window)
        repeat(50) { c.reply(clock, 50) }
        assertEquals(2, c.window)
        assertEquals(1, SftpWindowController.create(4, 32 * 1024, 0, 30_000L, clock).window)
    }

    @Test
    fun risingRoundTripBacksOffOncePerRoundTripAndNotBelowTheMinimum() {
        val clock = SimClock()
        val c = controller(clock, initial = 40)
        c.reply(clock, 50)
        val start = c.window
        // A queue: every round trip is 4× the smallest.
        repeat(200) { c.reply(clock, 200) }
        assertTrue(c.window < start)
        assertTrue(c.window >= c.minWindow)
        assertTrue(!c.slowStart)

        // Back-offs come at most once per SRTT: replies at the same instant shrink it once.
        val d = SimClock()
        val w = controller(d, initial = 40)
        w.reply(d, 50)
        repeat(20) { w.reply(d, 400) }
        val afterFirst = w.window
        val sent = d.now - 400_000_000L
        repeat(10) { w.onReply(sent, 32 * 1024, waited = true, chunkSize = 32 * 1024) }
        assertEquals(afterFirst, w.window)
    }

    @Test
    fun minRttIsMeasuredAgainAtTheSmallestWindow() {
        val clock = SimClock()
        val c = controller(clock, initial = 30)
        c.reply(clock, 20)
        // The path's delay grows for good to 60 ms; after 10 s the old 20 ms is forgotten.
        var probed = false
        repeat(400) {
            c.reply(clock, 60)
            if (c.window == c.minWindow) probed = true
        }
        assertTrue(probed)
        assertEquals(60_000_000L, c.minRttNs)
        assertTrue("window ${c.window}", c.window > c.minWindow)
    }

    @Test
    fun chunkShrinkKeepsTheWindowAndTheCeilingFollows() {
        val clock = SimClock()
        val c = controller(clock, initial = 16)
        c.onChunkSizeChanged(32 * 1024, 16 * 1024)
        assertEquals(16, c.window)
        assertEquals(SftpWindowController.adaptiveCeiling(16 * 1024), c.maxWindow)

        val capped = controller(clock, initial = 16, cap = 20)
        capped.onChunkSizeChanged(32 * 1024, 16 * 1024)
        assertEquals(16, capped.window)
        assertEquals(20, capped.maxWindow)
    }

    @Test
    fun fixedWindowNeverMovesAndKeepsTheCallersTimeout() {
        val clock = SimClock()
        val f = SftpWindowController.fixed(32, 30_000L, clock)
        repeat(50) { f.reply(clock, 5) }
        repeat(50) { f.reply(clock, 500) }
        f.onChunkSizeChanged(32 * 1024, 4 * 1024)
        assertEquals(32, f.window)
        assertEquals(30_000L, f.timeoutMillis())
    }

    @Test
    fun ceilingIsTheChannelWindowInRequests() {
        assertEquals(64, SftpWindowController.adaptiveCeiling(32 * 1024))
        assertEquals(66, SftpWindowController.adaptiveCeiling(31 * 1024))
        assertEquals(128, SftpWindowController.adaptiveCeiling(4 * 1024))
        assertEquals(1, SftpWindowController.adaptiveCeiling(8 * 1024 * 1024))
    }

    @Test
    fun bandwidthDelayProductIsRateTimesMinRtt() {
        val clock = SimClock()
        val c = controller(clock, initial = 8, cap = 8)
        // 8 × 32 KiB per 100 ms: 2.62 MB/s, so B·minRtt = 262 KiB = 8 requests.
        repeat(200) {
            val sent = clock.now
            clock.now += 100_000_000L / 8
            c.onReply(sent - 100_000_000L + 100_000_000L / 8, 32 * 1024, waited = true, chunkSize = 32 * 1024)
        }
        assertEquals(8, c.bdpChunks(32 * 1024))
    }
}
