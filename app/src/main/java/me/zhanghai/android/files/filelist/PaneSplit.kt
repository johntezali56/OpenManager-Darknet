/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * How the two panels share the width (#19): the split is the left panel's ("A") share, 0 hides
 * panel A and 1 hides panel B. The resize handle sits on the divider and waits at the screen edge
 * while a panel is hidden.
 */
object PaneSplit {
    const val EQUAL = 0.5f

    /** Let go with a panel narrower than this and it is hidden. */
    const val MIN_PANEL_DP = 72f

    /** Let go this close to the middle and the panels go back to equal halves. */
    const val CENTER_SNAP_DP = 14f

    /** Kept as thousandths, so the preference is an int. */
    fun fromPermille(permille: Int): Float = permille.coerceIn(0, 1000) / 1000f

    fun toPermille(split: Float): Int = (split.coerceIn(0f, 1f) * 1000).roundToInt()

    /** Panel A's share for a finger [x] pixels from the panels' left edge. */
    fun fromTouch(x: Float, width: Float, isRtl: Boolean): Float {
        if (width <= 0f) return EQUAL
        val share = (x / width).coerceIn(0f, 1f)
        return if (isRtl) 1f - share else share
    }

    /** The divider's distance from the panels' left edge (panel A is on the right in RTL). */
    fun dividerX(split: Float, width: Float, isRtl: Boolean): Float =
        (if (isRtl) 1f - split else split).coerceIn(0f, 1f) * width

    /**
     * Where a drag let go at [split] settles: a panel narrower than [minPanelPx] is hidden, and
     * near the middle snaps to equal halves.
     */
    fun settle(split: Float, width: Float, minPanelPx: Float, centerSnapPx: Float): Float {
        if (width <= 0f) return EQUAL
        val share = split.coerceIn(0f, 1f)
        return when {
            share * width < minPanelPx -> 0f
            (1f - share) * width < minPanelPx -> 1f
            abs(share - EQUAL) * width < centerSnapPx -> EQUAL
            else -> share
        }
    }

    /** The left edge of a [handleWidth]-wide handle centered on the divider, kept on screen. */
    fun handleLeft(dividerX: Float, handleWidth: Float, width: Float): Float =
        (dividerX - handleWidth / 2f).coerceIn(0f, maxOf(0f, width - handleWidth))

    /** The panel [split] hides: 0 (A), 1 (B) or -1 when both show. */
    fun hiddenPanel(split: Float): Int = when {
        split <= 0f -> 0
        split >= 1f -> 1
        else -> -1
    }
}
