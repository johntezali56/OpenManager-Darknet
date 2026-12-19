/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

import org.junit.Assert.assertEquals
import org.junit.Test

/** The resize handle between the panels (#19). */
class PaneSplitTest {

    @Test
    fun theFingerSetsTheLeftPanelsShare() {
        assertEquals(0.75f, PaneSplit.fromTouch(810f, 1080f, isRtl = false), 0.001f)
        assertEquals(0f, PaneSplit.fromTouch(-20f, 1080f, isRtl = false), 0.001f)
        assertEquals(1f, PaneSplit.fromTouch(1200f, 1080f, isRtl = false), 0.001f)
        // Panel A is on the right in right-to-left languages.
        assertEquals(0.25f, PaneSplit.fromTouch(810f, 1080f, isRtl = true), 0.001f)
        assertEquals(PaneSplit.EQUAL, PaneSplit.fromTouch(10f, 0f, isRtl = false), 0.001f)
    }

    @Test
    fun theDividerFollowsTheShare() {
        assertEquals(810f, PaneSplit.dividerX(0.75f, 1080f, isRtl = false), 0.01f)
        assertEquals(270f, PaneSplit.dividerX(0.75f, 1080f, isRtl = true), 0.01f)
        assertEquals(0f, PaneSplit.dividerX(0f, 1080f, isRtl = false), 0.01f)
    }

    @Test
    fun lettingGoNearAnEdgeHidesThatPanel() {
        val min = PaneSplit.MIN_PANEL_DP * 2.75f
        val snap = PaneSplit.CENTER_SNAP_DP * 2.75f
        // All the way left: panel A goes; all the way right: panel B goes.
        assertEquals(0f, PaneSplit.settle(0.05f, 1080f, min, snap), 0f)
        assertEquals(1f, PaneSplit.settle(0.97f, 1080f, min, snap), 0f)
        // In between it stays where the finger left it.
        assertEquals(0.7f, PaneSplit.settle(0.7f, 1080f, min, snap), 0.0001f)
        assertEquals(0.3f, PaneSplit.settle(0.3f, 1080f, min, snap), 0.0001f)
        // Close to the middle it snaps to equal halves.
        assertEquals(PaneSplit.EQUAL, PaneSplit.settle(0.52f, 1080f, min, snap), 0f)
    }

    @Test
    fun theHandleStaysOnScreenAtTheEdges() {
        val handle = 99f
        assertEquals(810f - 49.5f, PaneSplit.handleLeft(810f, handle, 1080f), 0.01f)
        // A hidden panel leaves the handle at the screen edge, whole, to drag it back.
        assertEquals(0f, PaneSplit.handleLeft(0f, handle, 1080f), 0.01f)
        assertEquals(1080f - handle, PaneSplit.handleLeft(1080f, handle, 1080f), 0.01f)
    }

    @Test
    fun theShareIsStoredAsThousandths() {
        assertEquals(750, PaneSplit.toPermille(0.75f))
        assertEquals(0.75f, PaneSplit.fromPermille(750), 0.0001f)
        assertEquals(1f, PaneSplit.fromPermille(5000), 0f)
        assertEquals(0, PaneSplit.toPermille(-1f))
    }

    @Test
    fun aShareOfZeroOrOneHidesAPanel() {
        assertEquals(0, PaneSplit.hiddenPanel(0f))
        assertEquals(1, PaneSplit.hiddenPanel(1f))
        assertEquals(-1, PaneSplit.hiddenPanel(0.5f))
    }
}
