/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filejob

import java.util.Locale

/**
 * Computes exponentially weighted transfer speed (bytes/sec) and formats human-readable rates
 * such as `12.4 MB/s` for file copy/move notifications and progress dialogs.
 */
class TransferSpeedTracker(private val startedAtMs: Long) {

    private var lastSampleMs = startedAtMs
    private var lastSampleBytes = 0L
    private var smoothedBytesPerSec = 0.0

    fun update(totalTransferredBytes: Long, nowMs: Long): Long {
        if (totalTransferredBytes <= 0L) {
            return 0L
        }
        val dt = nowMs - lastSampleMs
        if (dt >= SAMPLE_WINDOW_MS && totalTransferredBytes >= lastSampleBytes) {
            val instant = ((totalTransferredBytes - lastSampleBytes) * 1000.0) / dt
            smoothedBytesPerSec = if (smoothedBytesPerSec <= 0.0) {
                instant
            } else {
                EWMA_ALPHA * instant + (1.0 - EWMA_ALPHA) * smoothedBytesPerSec
            }
            lastSampleMs = nowMs
            lastSampleBytes = totalTransferredBytes
        }
        if (smoothedBytesPerSec <= 0.0) {
            val totalElapsed = nowMs - startedAtMs
            if (totalElapsed >= MIN_INITIAL_ELAPSED_MS) {
                return ((totalTransferredBytes * 1000.0) / totalElapsed).toLong().coerceAtLeast(0L)
            }
            return 0L
        }
        return smoothedBytesPerSec.toLong().coerceAtLeast(0L)
    }

    companion object {
        private const val SAMPLE_WINDOW_MS = 250L
        private const val MIN_INITIAL_ELAPSED_MS = 150L
        private const val EWMA_ALPHA = 0.35

        @JvmStatic
        fun formatSpeed(bytesPerSecond: Long): String {
            if (bytesPerSecond <= 0L) return "0 B/s"
            return when {
                bytesPerSecond < 1024L -> "$bytesPerSecond B/s"
                bytesPerSecond < 1024L * 1024L ->
                    String.format(Locale.US, "%.1f KB/s", bytesPerSecond / 1024.0)
                bytesPerSecond < 1024L * 1024L * 1024L ->
                    String.format(Locale.US, "%.1f MB/s", bytesPerSecond / (1024.0 * 1024.0))
                else ->
                    String.format(Locale.US, "%.2f GB/s", bytesPerSecond / (1024.0 * 1024.0 * 1024.0))
            }
        }
    }
}
