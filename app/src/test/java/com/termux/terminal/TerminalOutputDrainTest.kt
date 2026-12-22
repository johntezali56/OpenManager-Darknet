/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package com.termux.terminal

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Locale

class TerminalOutputDrainTest {

    /** The process output as the queue holds it: reads take up to the buffer's length. */
    private class Bytes(private val data: ByteArray) : TerminalOutputDrain.Source {
        var position = 0
        /** What the reader thread has queued so far. */
        var limit = data.size
        val remaining get() = data.size - position
        override fun read(buffer: ByteArray): Int {
            val n = minOf(buffer.size, limit - position)
            if (n <= 0) return 0
            System.arraycopy(data, position, buffer, 0, n)
            position += n
            return n
        }
    }

    private class FakeClock : TerminalOutputDrain.Clock {
        var now = 0L
        override fun nanoTime() = now
    }

    private fun bytes(n: Int) = ByteArray(n) { (it * 31 + 7).toByte() }

    @Test
    fun stopsOnceTheBudgetIsSpentAndKeepsTheRestQueued() {
        val clock = FakeClock()
        val drain = TerminalOutputDrain(1024, clock)
        val source = Bytes(bytes(64 * 1024))
        val out = ByteArrayOutputStream()
        // Each 1 KiB slice takes 1 ms to parse; the budget is 4 ms.
        val sink = TerminalOutputDrain.Sink { buffer, length ->
            out.write(buffer, 0, length)
            clock.now += 1_000_000
        }
        assertTrue(drain.drain(source, sink, 4_000_000))
        assertEquals(4 * 1024, drain.lastBytes)
        assertEquals(60 * 1024, source.remaining)
        var messages = 1
        while (drain.drain(source, sink, 4_000_000)) messages++
        assertEquals(16, messages)
        assertArrayEquals(bytes(64 * 1024), out.toByteArray())
    }

    @Test
    fun alwaysMakesProgressEvenOverBudget() {
        val clock = FakeClock()
        val drain = TerminalOutputDrain(1024, clock)
        val source = Bytes(bytes(3 * 1024))
        val sink = TerminalOutputDrain.Sink { _, _ -> clock.now += 50_000_000 }
        assertTrue(drain.drain(source, sink, 0))
        assertEquals(1024, drain.lastBytes)
    }

    @Test
    fun aShortSliceMeansTheQueueIsEmpty() {
        val clock = FakeClock()
        val drain = TerminalOutputDrain(1024, clock)
        val source = Bytes(bytes(1500))
        assertFalse(drain.drain(source, { _, _ -> }, 4_000_000))
        assertEquals(1500, drain.lastBytes)
        assertFalse(drain.drain(source, { _, _ -> }, 4_000_000))
        assertEquals(0, drain.lastBytes)
        // A closed queue reads -1.
        assertFalse(drain.drain({ -1 }, { _, _ -> throw AssertionError() }, 4_000_000))
    }

    @Test
    fun drainAllIgnoresTheBudget() {
        val drain = TerminalOutputDrain(1024, FakeClock())
        val source = Bytes(bytes(10_000))
        val out = ByteArrayOutputStream()
        assertEquals(10_000, drain.drainAll(source) { buffer, length -> out.write(buffer, 0, length) })
        assertArrayEquals(bytes(10_000), out.toByteArray())
        assertEquals(0, drain.drainAll(source) { _, _ -> throw AssertionError() })
    }

    @Test
    fun slicesSplittingSequencesAndCharactersRenderTheSame() {
        val text = buildString {
            repeat(400) { i ->
                append("\u001b[38;5;${i % 256}m línea $i 漢字 ⣿⣿ \u001b[1;4mok\u001b[0m\r\n")
            }
        }.toByteArray(Charsets.UTF_8)
        val whole = emulator()
        whole.append(text, text.size)
        val sliced = emulator()
        // 7-byte slices cut escape sequences and UTF-8 characters in two.
        val drain = TerminalOutputDrain(7, FakeClock())
        drain.drainAll(Bytes(text)) { buffer, length -> sliced.append(buffer, length) }
        assertEquals(screenText(whole), screenText(sliced))
        assertEquals(whole.cursorRow, sliced.cursorRow)
        assertEquals(whole.cursorCol, sliced.cursorCol)
    }

    private fun screenText(e: TerminalEmulator) = e.screen.getSelectedText(0, -e.screen.activeTranscriptRows, 79, 23)

    private fun emulator() = TerminalEmulator(NullOutput(), 80, 24, 10, 20, 2000, NullClient())

    private class NullOutput : TerminalOutput() {
        override fun write(data: ByteArray, offset: Int, count: Int) {}
        override fun titleChanged(oldTitle: String?, newTitle: String?) {}
        override fun onCopyTextToClipboard(text: String?) {}
        override fun onPasteTextFromClipboard() {}
        override fun onBell() {}
        override fun onColorsChanged() {}
    }

    private class NullClient : TerminalSessionClient {
        override fun onTextChanged(changedSession: TerminalSession) {}
        override fun onTitleChanged(changedSession: TerminalSession) {}
        override fun onSessionFinished(finishedSession: TerminalSession) {}
        override fun onCopyTextToClipboard(session: TerminalSession, text: String?) {}
        override fun onPasteTextFromClipboard(session: TerminalSession?) {}
        override fun onBell(session: TerminalSession) {}
        override fun onColorsChanged(session: TerminalSession) {}
        override fun onTerminalCursorStateChange(state: Boolean) {}
        override fun setTerminalShellPid(session: TerminalSession, pid: Int) {}
        override fun getTerminalCursorStyle(): Int? = null
        override fun logError(tag: String?, message: String?) {}
        override fun logWarn(tag: String?, message: String?) {}
        override fun logInfo(tag: String?, message: String?) {}
        override fun logDebug(tag: String?, message: String?) {}
        override fun logVerbose(tag: String?, message: String?) {}
        override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) {}
        override fun logStackTrace(tag: String?, e: Exception?) {}
    }

    /**
     * The real emulator parsing 8 MiB bursts, one main-thread message at a time: before, each
     * message parsed the whole 64 KiB queue; now it parses 8 KiB slices for at most 4 ms. Prints
     * the longest and the 99th-percentile time one message held the thread.
     */
    @Test
    fun budgetBoundsTheLongestMainThreadBlock() {
        val workloads = linkedMapOf(
            "ascii log" to { i: Int -> "2026-12-21 12:00:${i % 60} INFO  request $i served in ${i % 97} ms from 10.0.0.${i % 255}\r\n" },
            "ansi 256c" to { i: Int ->
                buildString { repeat(20) { c -> append("\u001b[38;5;${(i + c) % 256};48;5;${c * 7 % 256}m#${c}") }; append("\u001b[0m\r\n") }
            },
            "cjk" to { i: Int -> "第${i}行 终端模拟器测试 漢字かなカナ 한국어 텍스트 全角文字の幅は二\r\n" },
            "braille" to { i: Int -> "⣿⣷⣯⣟⡿⢿⣻⣽⣾".repeat(8) + " $i\r\n" }
        )
        println("[TermDrain] burst 8 MiB, 80x24, 2000 rows of transcript")
        for ((name, line) in workloads) {
            val data = ByteArrayOutputStream().apply {
                var i = 0
                while (size() < 8 shl 20) write(line(i++).toByteArray(Charsets.UTF_8))
            }.toByteArray()
            // Warm the JIT up on both paths first.
            repeat(2) { measure(data, 64 * 1024, null); measure(data, TerminalOutputDrain.SLICE_BYTES, TerminalOutputDrain.FRAME_BUDGET_NANOS) }
            val before = measure(data, 64 * 1024, null)
            val after = measure(data, TerminalOutputDrain.SLICE_BYTES, TerminalOutputDrain.FRAME_BUDGET_NANOS)
            for ((label, r) in listOf("before" to before, "after" to after)) {
                println(
                    String.format(
                        Locale.ROOT, "[TermDrain]   %-9s %-6s messages=%5d  block max=%6.2f p99=%6.2f ms  parse=%6.1f MB/s",
                        name, label, r.messages, r.maxMs, r.p99Ms, r.mbPerSecond
                    )
                )
            }
            // The bound is the budget plus one slice; a single sample (the maximum) also catches GC
            // pauses and the host's scheduler, so the bound is checked on the 99th percentile.
            assertTrue("$name after ${after.p99Ms}", after.p99Ms <= 4.0 + 2 * after.sliceMs + 1.0)
            assertTrue("$name throughput ${after.mbPerSecond} vs ${before.mbPerSecond}", after.mbPerSecond > 0.8 * before.mbPerSecond)
        }
    }

    private class Result(val messages: Int, val maxMs: Double, val p99Ms: Double, val mbPerSecond: Double, val sliceMs: Double)

    /** Like the main thread: a queue of 64 KiB refilled as it drains, one message per burst. */
    private fun measure(data: ByteArray, slice: Int, budgetNanos: Long?): Result {
        val e = emulator()
        val queue = Bytes(data)
        val blocks = ArrayList<Long>()
        var parseNs = 0L
        var slices = 0
        val drain = TerminalOutputDrain(slice, System::nanoTime)
        val sink = TerminalOutputDrain.Sink { buffer, length -> e.append(buffer, length); slices++ }
        // The queue holds at most 64 KiB: a message sees at most that much.
        queue.limit = minOf(data.size, 64 * 1024)
        while (queue.remaining > 0) {
            val start = System.nanoTime()
            if (budgetNanos == null) {
                drain.drainAll(queue, sink)
            } else {
                drain.drain(queue, sink, budgetNanos)
            }
            val took = System.nanoTime() - start
            blocks += took
            parseNs += took
            // The reader thread refills the queue while the frame runs.
            queue.limit = minOf(data.size, queue.position + 64 * 1024)
        }
        blocks.sort()
        val p99 = blocks[(blocks.size * 99 / 100).coerceAtMost(blocks.size - 1)]
        return Result(
            blocks.size, blocks.last() / 1e6, p99 / 1e6, data.size / 1e6 / (parseNs / 1e9),
            parseNs / 1e6 / slices.coerceAtLeast(1)
        )
    }
}
