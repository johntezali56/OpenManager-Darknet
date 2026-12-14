/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.provider.sftp.client

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class SftpPipelinedStreamsTest {

    private fun buildPayload(size: Int): ByteArray =
        ByteArray(size) { i -> ((i * 31 + (i ushr 8)) and 0xFF).toByte() }

    @Test
    fun readerTransfersMultiChunkPayloadWithConcurrentPipelining() {
        val payload = buildPayload(512 * 1024 + 321)
        val pending = ArrayList<Triple<Long, Int, CompletableFuture<ByteBuffer>>>()
        val maxObservedInFlight = AtomicInteger(0)
        val firstBatchReady = CountDownLatch(4)

        val reader = SftpPipelinedReader(
            chunkSize = 32 * 1024,
            maxInFlight = 6,
            readAsync = { offset, length ->
                val future = CompletableFuture<ByteBuffer>()
                synchronized(pending) {
                    pending += Triple(offset, length, future)
                    val cur = pending.size
                    if (cur > maxObservedInFlight.get()) maxObservedInFlight.set(cur)
                }
                firstBatchReady.countDown()
                future
            }
        )

        val feeder = Thread {
            assertTrue(firstBatchReady.await(5, TimeUnit.SECONDS))
            while (true) {
                val item = synchronized(pending) {
                    if (pending.isNotEmpty()) pending.removeAt(0) else null
                }
                if (item == null) {
                    if (Thread.currentThread().isInterrupted) break
                    Thread.yield()
                    continue
                }
                val (offset, length, future) = item
                if (offset >= payload.size) {
                    future.complete(ByteBuffer.allocate(0))
                } else {
                    val end = minOf(payload.size, offset.toInt() + length)
                    future.complete(ByteBuffer.wrap(payload.copyOfRange(offset.toInt(), end)))
                }
            }
        }
        feeder.isDaemon = true
        feeder.start()

        val out = ByteArrayOutputStream()
        reader.use { input ->
            val buf = ByteArray(17 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n == -1) break
                out.write(buf, 0, n)
            }
        }
        feeder.interrupt()

        assertArrayEquals(payload, out.toByteArray())
        assertTrue(
            "Expected multiple read requests in flight simultaneously, was ${maxObservedInFlight.get()}",
            maxObservedInFlight.get() >= 4
        )
    }

    @Test
    fun readerAdaptsCleanlyWhenServerCapsReadLengthTo16Kb() {
        val payload = buildPayload(250 * 1024 + 77)
        val closed = AtomicInteger(0)
        val reader = SftpPipelinedReader(
            chunkSize = 32 * 1024,
            maxInFlight = 8,
            readAsync = { offset, length ->
                val cappedLen = minOf(length, 16 * 1024)
                val future = CompletableFuture<ByteBuffer>()
                if (offset >= payload.size) {
                    future.complete(ByteBuffer.allocate(0))
                } else {
                    val end = minOf(payload.size, offset.toInt() + cappedLen)
                    future.complete(ByteBuffer.wrap(payload.copyOfRange(offset.toInt(), end)))
                }
                future
            },
            onClose = { closed.incrementAndGet() }
        )

        val actual = reader.use { it.readBytes() }
        assertArrayEquals(payload, actual)
        assertEquals(1, closed.get())
    }

    @Test
    fun readerPropagatesServerError() {
        val reader = SftpPipelinedReader(
            chunkSize = 4096,
            maxInFlight = 4,
            readAsync = { offset, _ ->
                CompletableFuture<ByteBuffer>().apply {
                    if (offset == 0L) {
                        complete(ByteBuffer.wrap(byteArrayOf(1, 2, 3, 4)))
                    } else {
                        completeExceptionally(IOException("disk read error"))
                    }
                }
            }
        )
        val first = ByteArray(4)
        assertEquals(4, reader.read(first))
        try {
            reader.read(first)
            fail("Expected IOException")
        } catch (e: IOException) {
            assertTrue(e.message.orEmpty().contains("disk read error"))
        } finally {
            reader.close()
        }
    }

    @Test
    fun writerCoalescesWritesPipelinesAcksAndFlushesAllBytes() {
        val payload = buildPayload(300 * 1024 + 519)
        val writtenSegments = ConcurrentHashMap<Long, ByteArray>()
        val pendingAcks = ArrayList<CompletableFuture<Unit>>()
        val maxInFlightObserved = AtomicInteger(0)
        val batchReady = CountDownLatch(4)

        val closed = AtomicInteger(0)
        val writer = SftpPipelinedWriter(
            chunkSize = 31 * 1024,
            maxInFlight = 8,
            writeAsync = { offset, data, off, len ->
                writtenSegments[offset] = data.copyOfRange(off, off + len)
                val ack = CompletableFuture<Unit>()
                synchronized(pendingAcks) {
                    pendingAcks += ack
                    if (pendingAcks.size > maxInFlightObserved.get()) {
                        maxInFlightObserved.set(pendingAcks.size)
                    }
                }
                batchReady.countDown()
                ack
            },
            onClose = { closed.incrementAndGet() }
        )

        val acker = Thread {
            batchReady.await(5, TimeUnit.SECONDS)
            while (!Thread.currentThread().isInterrupted) {
                val ack = synchronized(pendingAcks) {
                    if (pendingAcks.isNotEmpty()) pendingAcks.removeAt(0) else null
                }
                if (ack != null) {
                    ack.complete(Unit)
                } else {
                    Thread.yield()
                }
            }
        }
        acker.isDaemon = true
        acker.start()

        writer.use { out ->
            out.write(payload[0].toInt())
            var pos = 1
            var step = 4093
            while (pos < payload.size) {
                val n = minOf(step, payload.size - pos)
                out.write(payload, pos, n)
                pos += n
                step = if (step == 4093) 40_000 else 7_919
            }
        }
        acker.interrupt()

        assertEquals(1, closed.get())
        assertTrue(
            "Expected multiple write requests in flight simultaneously, was ${maxInFlightObserved.get()}",
            maxInFlightObserved.get() >= 4
        )
        val assembled = ByteArray(payload.size)
        for ((offset, bytes) in writtenSegments) {
            System.arraycopy(bytes, 0, assembled, offset.toInt(), bytes.size)
        }
        assertArrayEquals(payload, assembled)
    }

    @Test
    fun writerPropagatesAsyncAckFailureDuringCloseAndStillClosesResource() {
        val closed = AtomicInteger(0)
        val writer = SftpPipelinedWriter(
            chunkSize = 4096,
            maxInFlight = 4,
            writeAsync = { _, _, _, _ ->
                CompletableFuture<Unit>().apply {
                    completeExceptionally(IOException("write failed"))
                }
            },
            onClose = { closed.incrementAndGet() }
        )
        writer.write(byteArrayOf(1, 2, 3))
        try {
            writer.close()
            fail("Expected IOException")
        } catch (e: IOException) {
            assertTrue(e.message.orEmpty().contains("write failed"))
        }
        assertEquals(1, closed.get())
    }
}
