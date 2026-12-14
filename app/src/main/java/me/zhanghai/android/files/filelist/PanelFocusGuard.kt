/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

import kotlin.math.abs

/**
 * Guards dual-panel focus against Android edge Back gestures and pilfered touches.
 *
 * When a user works in one panel and performs an edge Back gesture starting near the opposite
 * screen edge, Android delivers `ACTION_DOWN` to the opposite panel before cancelling it with
 * `ACTION_CANCEL` and invoking `onBackPressedDispatcher`. Switching focus inside the edge zone is
 * deferred until real intent (vertical scroll, tap release, or user action), and short unconfirmed
 * switches outside the nominal edge zone are rolled back on `ACTION_CANCEL` or immediate Back.
 */
class PanelFocusGuard {

    private var pendingEdgePanel: Int? = null
    private var downX: Float = 0f
    private var downY: Float = 0f
    private var switchFromPanel: Int? = null
    private var switchToPanel: Int? = null
    private var switchDownTimeMs: Long = 0L
    private var switchConfirmed: Boolean = false

    fun onTouchDown(
        touchedPanel: Int,
        activePanel: Int,
        localX: Float,
        rawY: Float,
        windowWidth: Float,
        leftEdgePx: Float,
        rightEdgePx: Float,
        eventTimeMs: Long
    ): Int? {
        reset()
        if (touchedPanel == activePanel) {
            return null
        }
        downX = localX
        downY = rawY
        val inEdgeZone = windowWidth > 0f &&
            (localX < leftEdgePx || localX > windowWidth - rightEdgePx)
        if (inEdgeZone) {
            pendingEdgePanel = touchedPanel
            return null
        }
        switchFromPanel = activePanel
        switchToPanel = touchedPanel
        switchDownTimeMs = eventTimeMs
        switchConfirmed = false
        return touchedPanel
    }

    fun onTouchMove(localX: Float, rawY: Float, touchSlopPx: Float): Int? {
        val dx = abs(localX - downX)
        val dy = abs(rawY - downY)
        val isVerticalScroll = dy > touchSlopPx && dy > dx * 1.5f
        val pending = pendingEdgePanel
        if (pending != null) {
            if (isVerticalScroll) {
                pendingEdgePanel = null
                return pending
            }
            return null
        }
        if (switchFromPanel != null && isVerticalScroll) {
            switchConfirmed = true
        }
        return null
    }

    fun onPointerDown() {
        if (pendingEdgePanel == null && switchFromPanel != null) {
            switchConfirmed = true
        }
    }

    fun onTouchUp(): Int? {
        val pending = pendingEdgePanel
        reset()
        return pending
    }

    fun onUserAction(panel: Int) {
        if (pendingEdgePanel == panel) {
            pendingEdgePanel = null
        }
        if (switchToPanel == panel) {
            switchConfirmed = true
            switchFromPanel = null
            switchToPanel = null
            switchDownTimeMs = 0L
        } else if (switchFromPanel != null && switchToPanel != panel) {
            reset()
        }
    }

    fun onTouchCancel(activePanel: Int, eventTimeMs: Long): Int? =
        consumeRollback(activePanel, eventTimeMs)

    fun panelToRestoreOnBack(activePanel: Int, nowMs: Long): Int? =
        consumeRollback(activePanel, nowMs)

    fun reset() {
        pendingEdgePanel = null
        clearSwitchTracking()
    }

    private fun consumeRollback(activePanel: Int, timestampMs: Long): Int? {
        pendingEdgePanel = null
        val restore = rollbackTargetIfEligible(activePanel, timestampMs)
        clearSwitchTracking()
        return restore
    }

    private fun clearSwitchTracking() {
        switchFromPanel = null
        switchToPanel = null
        switchDownTimeMs = 0L
        switchConfirmed = false
    }

    private fun rollbackTargetIfEligible(activePanel: Int, nowMs: Long): Int? {
        val from = switchFromPanel ?: return null
        val to = switchToPanel ?: return null
        if (switchConfirmed || activePanel != to) {
            return null
        }
        return if ((nowMs - switchDownTimeMs) in 0L..CANCEL_ROLLBACK_WINDOW_MS) from else null
    }

    companion object {
        const val MIN_EDGE_DP = 32f
        const val CANCEL_ROLLBACK_WINDOW_MS = 1000L
    }
}
