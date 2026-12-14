/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PanelFocusGuardTest {

    @Test
    fun rightEdgeBackSwipeOverPanelBLeavesPanelAActive() {
        val guard = PanelFocusGuard()
        val downFocus = guard.onTouchDown(
            touchedPanel = 1,
            activePanel = 0,
            localX = 1070f,
            rawY = 600f,
            windowWidth = 1080f,
            leftEdgePx = 96f,
            rightEdgePx = 96f,
            eventTimeMs = 1000L
        )
        assertNull(downFocus)

        val moveFocus = guard.onTouchMove(localX = 1020f, rawY = 606f, touchSlopPx = 24f)
        assertNull(moveFocus)

        val cancelRestore = guard.onTouchCancel(activePanel = 0, eventTimeMs = 1120L)
        assertNull(cancelRestore)

        val backRestore = guard.panelToRestoreOnBack(activePanel = 0, nowMs = 1130L)
        assertNull(backRestore)
    }

    @Test
    fun leftEdgeBackSwipeOverPanelALeavesPanelBActive() {
        val guard = PanelFocusGuard()
        val downFocus = guard.onTouchDown(
            touchedPanel = 0,
            activePanel = 1,
            localX = 12f,
            rawY = 600f,
            windowWidth = 1080f,
            leftEdgePx = 96f,
            rightEdgePx = 96f,
            eventTimeMs = 2000L
        )
        assertNull(downFocus)

        val moveFocus = guard.onTouchMove(localX = 58f, rawY = 605f, touchSlopPx = 24f)
        assertNull(moveFocus)

        val cancelRestore = guard.onTouchCancel(activePanel = 1, eventTimeMs = 2110L)
        assertNull(cancelRestore)

        val backRestore = guard.panelToRestoreOnBack(activePanel = 1, nowMs = 2120L)
        assertNull(backRestore)
    }

    @Test
    fun widerSystemGestureInsetIsRespected() {
        val guard = PanelFocusGuard()
        val deferred = guard.onTouchDown(
            touchedPanel = 1,
            activePanel = 0,
            localX = 960f,
            rawY = 500f,
            windowWidth = 1080f,
            leftEdgePx = 96f,
            rightEdgePx = 140f,
            eventTimeMs = 1000L
        )
        assertNull(deferred)

        val immediate = guard.onTouchDown(
            touchedPanel = 1,
            activePanel = 0,
            localX = 960f,
            rawY = 500f,
            windowWidth = 1080f,
            leftEdgePx = 96f,
            rightEdgePx = 80f,
            eventTimeMs = 2000L
        )
        assertEquals(1, immediate)
    }

    @Test
    fun realTapInsideEdgeZoneCommitsFocusOnTouchUp() {
        val guard = PanelFocusGuard()
        assertNull(
            guard.onTouchDown(
                touchedPanel = 1,
                activePanel = 0,
                localX = 1050f,
                rawY = 400f,
                windowWidth = 1080f,
                leftEdgePx = 96f,
                rightEdgePx = 96f,
                eventTimeMs = 1000L
            )
        )
        assertEquals(1, guard.onTouchUp())
        assertNull(guard.onTouchUp())
    }

    @Test
    fun verticalScrollInsideEdgeZoneCommitsFocus() {
        val guard = PanelFocusGuard()
        assertNull(
            guard.onTouchDown(
                touchedPanel = 1,
                activePanel = 0,
                localX = 1045f,
                rawY = 500f,
                windowWidth = 1080f,
                leftEdgePx = 96f,
                rightEdgePx = 96f,
                eventTimeMs = 1000L
            )
        )
        assertNull(guard.onTouchMove(localX = 1042f, rawY = 515f, touchSlopPx = 24f))
        assertEquals(1, guard.onTouchMove(localX = 1040f, rawY = 560f, touchSlopPx = 24f))
        assertNull(guard.onTouchUp())
    }

    @Test
    fun horizontalInwardMoveInsideEdgeZoneNeverCommitsFocus() {
        val guard = PanelFocusGuard()
        assertNull(
            guard.onTouchDown(
                touchedPanel = 1,
                activePanel = 0,
                localX = 1068f,
                rawY = 500f,
                windowWidth = 1080f,
                leftEdgePx = 96f,
                rightEdgePx = 96f,
                eventTimeMs = 1000L
            )
        )
        assertNull(guard.onTouchMove(localX = 900f, rawY = 530f, touchSlopPx = 24f))
        assertNull(guard.onTouchCancel(activePanel = 0, eventTimeMs = 1150L))
        assertNull(guard.onTouchUp())
    }

    @Test
    fun normalTapOutsideEdgeZoneFocusesImmediatelyAndStaysFocused() {
        val guard = PanelFocusGuard()
        val downFocus = guard.onTouchDown(
            touchedPanel = 1,
            activePanel = 0,
            localX = 760f,
            rawY = 500f,
            windowWidth = 1080f,
            leftEdgePx = 96f,
            rightEdgePx = 96f,
            eventTimeMs = 1000L
        )
        assertEquals(1, downFocus)
        assertNull(guard.onTouchUp())
        assertNull(guard.panelToRestoreOnBack(activePanel = 1, nowMs = 1150L))
    }

    @Test
    fun wideGestureOutsideNominalEdgeRollsBackOnCancelWithinWindow() {
        val guard = PanelFocusGuard()
        val downFocus = guard.onTouchDown(
            touchedPanel = 1,
            activePanel = 0,
            localX = 950f,
            rawY = 500f,
            windowWidth = 1080f,
            leftEdgePx = 96f,
            rightEdgePx = 96f,
            eventTimeMs = 1000L
        )
        assertEquals(1, downFocus)

        val restored = guard.onTouchCancel(activePanel = 1, eventTimeMs = 1180L)
        assertEquals(0, restored)
    }

    @Test
    fun panelToRestoreOnBackRollsBackWithinWindowAndExpiresAfterWindow() {
        val guard = PanelFocusGuard()
        assertEquals(
            1,
            guard.onTouchDown(
                touchedPanel = 1,
                activePanel = 0,
                localX = 950f,
                rawY = 500f,
                windowWidth = 1080f,
                leftEdgePx = 96f,
                rightEdgePx = 96f,
                eventTimeMs = 1000L
            )
        )
        assertEquals(0, guard.panelToRestoreOnBack(activePanel = 1, nowMs = 1300L))
        assertNull(guard.panelToRestoreOnBack(activePanel = 1, nowMs = 1310L))

        assertEquals(
            1,
            guard.onTouchDown(
                touchedPanel = 1,
                activePanel = 0,
                localX = 950f,
                rawY = 500f,
                windowWidth = 1080f,
                leftEdgePx = 96f,
                rightEdgePx = 96f,
                eventTimeMs = 2000L
            )
        )
        assertNull(
            guard.panelToRestoreOnBack(
                activePanel = 1,
                nowMs = 2000L + PanelFocusGuard.CANCEL_ROLLBACK_WINDOW_MS + 1L
            )
        )
    }

    @Test
    fun confirmedInteractionsPreventRollbackOnSubsequentCancel() {
        val guard = PanelFocusGuard()

        assertEquals(
            1,
            guard.onTouchDown(
                touchedPanel = 1,
                activePanel = 0,
                localX = 800f,
                rawY = 500f,
                windowWidth = 1080f,
                leftEdgePx = 96f,
                rightEdgePx = 96f,
                eventTimeMs = 1000L
            )
        )
        guard.onUserAction(1)
        assertNull(guard.onTouchCancel(activePanel = 1, eventTimeMs = 1120L))

        assertEquals(
            1,
            guard.onTouchDown(
                touchedPanel = 1,
                activePanel = 0,
                localX = 800f,
                rawY = 500f,
                windowWidth = 1080f,
                leftEdgePx = 96f,
                rightEdgePx = 96f,
                eventTimeMs = 2000L
            )
        )
        assertNull(guard.onTouchMove(localX = 802f, rawY = 560f, touchSlopPx = 24f))
        assertNull(guard.onTouchCancel(activePanel = 1, eventTimeMs = 2200L))

        assertEquals(
            1,
            guard.onTouchDown(
                touchedPanel = 1,
                activePanel = 0,
                localX = 800f,
                rawY = 500f,
                windowWidth = 1080f,
                leftEdgePx = 96f,
                rightEdgePx = 96f,
                eventTimeMs = 3000L
            )
        )
        guard.onPointerDown()
        assertNull(guard.onTouchCancel(activePanel = 1, eventTimeMs = 3150L))
    }
}
