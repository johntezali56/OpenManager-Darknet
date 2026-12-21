/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.provider.sftp.client

import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.util.concurrent.ExecutionException
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Pipelined SFTP [InputStream] that keeps several asynchronous read requests outstanding to
 * eliminate round-trip stalls on VPS links. How many is up to [SftpWindowController]: it starts at
 * [SftpWindowController.INITIAL_READ_WINDOW] (a small file or a peek at a file's head does not pull
 * a whole window of speculative reads) and grows to fill the link. [maxInFlight], when given, is a
 * hard cap on it.
 */
class SftpPipelinedReader(
    chunkSize: Int = DEFAULT_READ_CHUNK_SIZE,
    maxInFlight: Int? = null,
    timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
    private val readAsync: (offset: Long, length: Int) -> Future<ByteBuffer>,
    private val onClose: () -> Unit = {},
    window: SftpWindowController? = null
) : InputStream() {

    private data class InFlightRead(
        val offset: Long,
        val requested: Int,
        val future: Future<ByteBuffer>,
        val sentAtNs: Long
    )

    private var currentChunkSize = chunkSize.coerceAtLeast(MIN_CHUNK_SIZE)
    private val window = window ?: SftpWindowController.create(
        SftpWindowController.INITIAL_READ_WINDOW, currentChunkSize, maxInFlight, timeoutMillis
    )
    private val inFlight = ArrayDeque<InFlightRead>(this.window.maxWindow.coerceAtMost(64))
    private var nextRequestOffset = 0L
    private var currentBuffer: ByteBuffer? = null
    private var eof = false
    @Volatile
    private var closed = false
    private var closeInvoked = false
    private var singleByte: ByteArray? = null

    private fun fillPipeline() {
        while (!eof && !closed && inFlight.size < window.window) {
            val reqOffset = nextRequestOffset
            val reqLen = currentChunkSize
            val future = readAsync(reqOffset, reqLen)
            inFlight.addLast(InFlightRead(reqOffset, reqLen, future, window.nowNs()))
            nextRequestOffset = reqOffset + reqLen
        }
    }

    @Throws(IOException::class)
    override fun read(): Int {
        val buf = singleByte ?: ByteArray(1).also { singleByte = it }
        val n = read(buf, 0, 1)
        return if (n <= 0) -1 else buf[0].toInt() and 0xFF
    }

    @Throws(IOException::class)
    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (off < 0 || len < 0 || len > b.size - off) {
            throw IndexOutOfBoundsException()
        }
        if (closed) {
            throw IOException("Stream closed")
        }
        if (len == 0) {
            return 0
        }
        while (true) {
            val buf = currentBuffer
            if (buf != null && buf.hasRemaining()) {
                val count = minOf(len, buf.remaining())
                buf.get(b, off, count)
                if (!buf.hasRemaining()) {
                    currentBuffer = null
                }
                return count
            }
            if (eof) {
                return -1
            }
            fillPipeline()
            if (inFlight.isEmpty()) {
                eof = true
                return -1
            }
            val req = inFlight.removeFirst()
            val waited = !req.future.isDone
            val nextBuf = awaitRead(req.future)
            val got = nextBuf.remaining()
            window.onReply(req.sentAtNs, got, waited, currentChunkSize)
            if (got <= 0) {
                eof = true
                cancelQueuedReads()
                return -1
            }
            if (got < req.requested) {
                // Server capped the reply size or hit EOF tail: discard speculative offsets ahead.
                val hadQueued = inFlight.isNotEmpty()
                cancelQueuedReads()
                nextRequestOffset = req.offset + got
                if (hadQueued && got < currentChunkSize) {
                    val oldChunkSize = currentChunkSize
                    currentChunkSize = minOf(currentChunkSize, got.coerceAtLeast(MIN_CHUNK_SIZE))
                    window.onChunkSizeChanged(oldChunkSize, currentChunkSize)
                }
            }
            currentBuffer = nextBuf
            fillPipeline()
        }
    }

    @Throws(IOException::class)
    private fun awaitRead(future: Future<ByteBuffer>): ByteBuffer {
        try {
            return future.get(window.timeoutMillis(), TimeUnit.MILLISECONDS)
        } catch (e: InterruptedException) {
            cancelQueuedReads()
            Thread.currentThread().interrupt()
            throw InterruptedIOException().apply { initCause(e) }
        } catch (e: TimeoutException) {
            cancelQueuedReads()
            throw IOException("SFTP read timed out", e)
        } catch (e: ExecutionException) {
            cancelQueuedReads()
            val cause = e.cause ?: e
            throw if (cause is IOException) cause else IOException(cause)
        }
    }

    private fun cancelQueuedReads() {
        while (inFlight.isNotEmpty()) {
            inFlight.removeFirst().future.cancel(true)
        }
    }

    @Throws(IOException::class)
    override fun close() {
        if (closeInvoked) {
            return
        }
        closed = true
        closeInvoked = true
        cancelQueuedReads()
        currentBuffer = null
        onClose()
    }

    companion object {
        const val DEFAULT_READ_CHUNK_SIZE = 32 * 1024
        /** The fixed depth reads had before the window adapted. */
        const val DEFAULT_MAX_IN_FLIGHT = 32
        /** The longest wait for one reply; once round trips are known it is shorter. */
        const val DEFAULT_TIMEOUT_MILLIS = 30_000L
        private const val MIN_CHUNK_SIZE = 4 * 1024
    }
}

/**
 * Pipelined SFTP [OutputStream] that sends sequential write packets with several unacknowledged
 * requests before awaiting the oldest server acknowledgment. Writes speculate nothing, so the
 * window starts at [DEFAULT_MAX_IN_FLIGHT] and [SftpWindowController] grows it to fill the link or
 * shrinks it when the acknowledgments queue up. [maxInFlight], when given, is a hard cap on it.
 */
class SftpPipelinedWriter(
    initialOffset: Long = 0L,
    private val chunkSize: Int = DEFAULT_WRITE_CHUNK_SIZE,
    maxInFlight: Int? = null,
    timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
    private val writeAsync: (offset: Long, data: ByteArray, off: Int, len: Int) -> Future<Unit>,
    private val onClose: () -> Unit = {},
    window: SftpWindowController? = null
) : OutputStream() {

    private class InFlightWrite(val future: Future<Unit>, val length: Int, val sentAtNs: Long)

    private val staging = ByteArray(chunkSize.coerceAtLeast(1024))
    private var stagingLen = 0
    private var nextOffset = initialOffset
    private val window = window ?: SftpWindowController.create(
        DEFAULT_MAX_IN_FLIGHT, staging.size, maxInFlight, timeoutMillis
    )
    private val inFlight = ArrayDeque<InFlightWrite>(this.window.maxWindow.coerceAtMost(64))
    private var closed = false
    private val singleByte = ByteArray(1)

    @Throws(IOException::class)
    override fun write(b: Int) {
        singleByte[0] = b.toByte()
        write(singleByte, 0, 1)
    }

    @Throws(IOException::class)
    override fun write(b: ByteArray, off: Int, len: Int) {
        if (off < 0 || len < 0 || len > b.size - off) {
            throw IndexOutOfBoundsException()
        }
        if (closed) {
            throw IOException("Stream closed")
        }
        if (len == 0) {
            return
        }
        var cursor = off
        var remaining = len
        if (stagingLen > 0) {
            val space = staging.size - stagingLen
            val copyLen = minOf(space, remaining)
            System.arraycopy(b, cursor, staging, stagingLen, copyLen)
            stagingLen += copyLen
            cursor += copyLen
            remaining -= copyLen
            if (stagingLen == staging.size) {
                dispatchChunk(staging, 0, stagingLen)
                stagingLen = 0
            }
        }
        while (remaining >= staging.size) {
            dispatchChunk(b, cursor, staging.size)
            cursor += staging.size
            remaining -= staging.size
        }
        if (remaining > 0) {
            System.arraycopy(b, cursor, staging, stagingLen, remaining)
            stagingLen += remaining
        }
    }

    @Throws(IOException::class)
    private fun dispatchChunk(data: ByteArray, off: Int, len: Int) {
        while (inFlight.size >= window.window) {
            awaitWrite(inFlight.removeFirst())
        }
        val writeOffset = nextOffset
        val future = writeAsync(writeOffset, data, off, len)
        nextOffset = writeOffset + len
        // Sent once writeAsync returns: it may have waited for the SSH channel window first.
        inFlight.addLast(InFlightWrite(future, len, window.nowNs()))
    }

    @Throws(IOException::class)
    private fun awaitWrite(write: InFlightWrite) {
        val waited = !write.future.isDone
        try {
            write.future.get(window.timeoutMillis(), TimeUnit.MILLISECONDS)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw InterruptedIOException().apply { initCause(e) }
        } catch (e: TimeoutException) {
            throw IOException("SFTP write timed out", e)
        } catch (e: ExecutionException) {
            val cause = e.cause ?: e
            throw if (cause is IOException) cause else IOException(cause)
        }
        window.onReply(write.sentAtNs, write.length, waited, staging.size)
    }

    @Throws(IOException::class)
    override fun flush() {
        if (closed) {
            throw IOException("Stream closed")
        }
        flushInternal()
    }

    @Throws(IOException::class)
    private fun flushInternal() {
        if (stagingLen > 0) {
            val len = stagingLen
            stagingLen = 0
            dispatchChunk(staging, 0, len)
        }
        while (inFlight.isNotEmpty()) {
            awaitWrite(inFlight.removeFirst())
        }
    }

    @Throws(IOException::class)
    override fun close() {
        if (closed) {
            return
        }
        closed = true
        var primaryError: Throwable? = null
        try {
            flushInternal()
        } catch (t: Throwable) {
            primaryError = t
        }
        try {
            onClose()
        } catch (t: Throwable) {
            if (primaryError == null) {
                primaryError = t
            } else {
                primaryError.addSuppressed(t)
            }
        }
        if (primaryError != null) {
            if (primaryError is IOException) {
                throw primaryError
            }
            throw IOException(primaryError)
        }
    }

    companion object {
        const val DEFAULT_WRITE_CHUNK_SIZE = 31 * 1024
        /** Where the write window starts (the fixed depth it had before). */
        const val DEFAULT_MAX_IN_FLIGHT = 32
        const val DEFAULT_TIMEOUT_MILLIS = 30_000L
    }
}
