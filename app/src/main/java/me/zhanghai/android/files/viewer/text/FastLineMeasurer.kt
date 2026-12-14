/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.text

import kotlin.math.max
import kotlin.math.min

/**
 * O(window) text measurement and word-wrap breaker for huge single lines (e.g. multi-megabyte
 * Base64 or minified JSON blobs).
 *
 * Sora-editor's default [io.github.rosemoe.sora.graphics.GraphicTextRow] scans to `line.length()`
 * for tabs on every wrapped row ($O(N^2)$) and allocates a `float[line.length() + 8]` cache array
 * plus hashes 50k+ soft-breaks on the UI thread. When a line exceeds [FAST_LINE_THRESHOLD], we
 * bypass that full-line array and measure only the active slice using a per-metrics ASCII width
 * table and a bounded non-ASCII cache.
 */
object FastLineMeasurer {
    /** Any line longer than this uses O(window) measurement instead of full-line cache arrays. */
    const val HUGE_LINE_THRESHOLD = TextEditorFragment.HUGE_LINE_CHARS

    /** Shorter threshold applied once the editor is already in basic display mode. */
    const val FAST_LINE_THRESHOLD = 4096

    data class OffsetWidth(val offset: Int, val width: Float)

    interface CharMeasurer {
        fun asciiWidth(ch: Char): Float
        fun measureCluster(chars: CharArray, offset: Int, count: Int): Float
    }

    @JvmStatic
    fun shouldUseFastPath(lineLength: Int, basicDisplayMode: Boolean): Boolean =
        lineLength > HUGE_LINE_THRESHOLD || (basicDisplayMode && lineLength > FAST_LINE_THRESHOLD)

    @JvmStatic
    fun clusterLength(chars: CharArray, index: Int, limit: Int): Int {
        val ch = chars[index]
        return if (Character.isHighSurrogate(ch) &&
            index + 1 < limit &&
            Character.isLowSurrogate(chars[index + 1])
        ) {
            2
        } else {
            1
        }
    }

    @JvmStatic
    fun clusterWidth(chars: CharArray, index: Int, step: Int, measurer: CharMeasurer): Float {
        if (step == 1) {
            val ch = chars[index]
            if (ch.code < 128) {
                return measurer.asciiWidth(ch)
            }
        }
        return measurer.measureCluster(chars, index, step)
    }

    /**
     * Measures `chars[start until end)` without scanning beyond `end`.
     */
    @JvmStatic
    fun measureRange(
        chars: CharArray,
        totalLen: Int,
        start: Int,
        end: Int,
        measurer: CharMeasurer
    ): Float {
        val limit = min(totalLen, chars.size)
        val s = max(0, min(start, limit))
        val e = max(s, min(end, limit))
        var width = 0f
        var i = s
        while (i < e) {
            val step = clusterLength(chars, i, e)
            width += clusterWidth(chars, i, step, measurer)
            i += step
        }
        return width
    }

    /**
     * Finds the wrap break offset in `[start, end)` whose measured width fits within [maxWidth].
     * Always advances at least one code point (`clusterLength`) so callers never spin or split
     * UTF-16 surrogate pairs across wrapped rows.
     */
    @JvmStatic
    fun findWrapBreak(
        chars: CharArray,
        totalLen: Int,
        start: Int,
        end: Int,
        maxWidth: Float,
        measurer: CharMeasurer
    ): OffsetWidth {
        val limit = min(totalLen, chars.size)
        val s = max(0, min(start, limit))
        val e = max(s, min(end, limit))
        if (s >= e) return OffsetWidth(e, 0f)

        var i = s
        var width = 0f
        while (i < e) {
            val step = clusterLength(chars, i, e)
            val cw = clusterWidth(chars, i, step, measurer)
            if (width + cw > maxWidth) {
                return if (i == s) {
                    OffsetWidth(s + step, cw)
                } else {
                    OffsetWidth(i, width)
                }
            }
            width += cw
            i += step
        }
        return OffsetWidth(e, width)
    }

    /**
     * Finds the first (or last, when [forLast] is true) character boundary at or past [target]
     * horizontal pixels inside `[start, end)`.
     */
    @JvmStatic
    fun findDesiredVisibleChar(
        chars: CharArray,
        totalLen: Int,
        start: Int,
        end: Int,
        target: Float,
        forLast: Boolean,
        measurer: CharMeasurer
    ): OffsetWidth {
        val limit = min(totalLen, chars.size)
        val s = max(0, min(start, limit))
        val e = max(s, min(end, limit))
        if (s >= e) return OffsetWidth(e, 0f)
        if (!forLast && target <= 0f) return OffsetWidth(s, 0f)

        var i = s
        var width = 0f
        while (i < e) {
            val step = clusterLength(chars, i, e)
            val cw = clusterWidth(chars, i, step, measurer)
            if (width + cw > target) {
                return if (forLast) {
                    OffsetWidth(i + step, width + cw)
                } else {
                    OffsetWidth(i, width)
                }
            }
            width += cw
            i += step
        }
        return OffsetWidth(e, width)
    }
}
