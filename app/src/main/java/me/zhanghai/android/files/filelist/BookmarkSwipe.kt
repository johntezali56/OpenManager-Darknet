/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

/** Which panel a swipe up on the bottom bar opens bookmarks for. Pure, for tests. */
object BookmarkSwipe {
    /**
     * With "position-aware" on and both panels on screen, the side of the divider where the swipe
     * started picks the panel (left of it: left panel), so either side can jump without first
     * tapping it. Otherwise the active panel. [split] is the first panel's share of the width, as
     * the resize handle left it (#19).
     */
    fun targetPanel(
        positionAware: Boolean,
        bothPanelsShown: Boolean,
        activePanel: Int,
        touchX: Float,
        screenWidth: Float,
        isRtl: Boolean = false,
        split: Float = PaneSplit.EQUAL
    ): Int {
        if (!positionAware || !bothPanelsShown || screenWidth <= 0f) return activePanel
        val leftOfDivider = touchX < PaneSplit.dividerX(split, screenWidth, isRtl)
        val first = if (isRtl) !leftOfDivider else leftOfDivider
        return if (first) 0 else 1
    }
}
