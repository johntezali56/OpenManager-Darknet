/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class PauseBlurProcessorTest {

    @Test
    fun `captureSize preserves aspect ratio within spec maxDimension`() {
        val (w, h) = PauseBlurProcessor.captureSize(1920, 1080, PauseBlurProcessor.VAULT_SPEC.maxDimension)
        assertEquals(72, w)
        assertEquals(41, h)

        val (pw, ph) = PauseBlurProcessor.captureSize(1080, 1920, PauseBlurProcessor.STANDARD_SPEC.maxDimension)
        assertEquals(63, pw)
        assertEquals(112, ph)
    }

    @Test
    fun `blurAndDimPixels forces opaque pixels removes 1px black border and vault blurs stronger than standard`() {
        val w = 72
        val h = 48
        val black = 0xFF000000.toInt()
        val transparentWhite = 0x00FFFFFF

        fun makeSample(): IntArray = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            when {
                x == 0 || y == 0 || x == w - 1 || y == h - 1 -> black // 1px PixelCopy edge artifact
                x < w / 2 -> transparentWhite
                else -> black
            }
        }

        val stdPixels = makeSample()
        PauseBlurProcessor.blurAndDimPixels(
            stdPixels,
            w,
            h,
            PauseBlurProcessor.STANDARD_SPEC.radius,
            PauseBlurProcessor.STANDARD_SPEC.dimAlpha
        )
        assertTrue(stdPixels.all { (it ushr 24) == 0xFF })

        val vaultPixels = makeSample()
        PauseBlurProcessor.blurAndDimPixels(
            vaultPixels,
            w,
            h,
            PauseBlurProcessor.VAULT_SPEC.radius,
            PauseBlurProcessor.VAULT_SPEC.dimAlpha
        )
        assertTrue(vaultPixels.all { (it ushr 24) == 0xFF })

        // Top-left border pixel (0,0) was replaced by bright inner neighbor before blur, not left black.
        val cornerLuma = vaultPixels[0] and 0xFF
        assertTrue("Expected bright blurred corner instead of black border, got $cornerLuma", cornerLuma > 40)

        // Contrast across center vertical split is smaller and dimmer under VAULT_SPEC than STANDARD_SPEC.
        val midY = h / 2
        val stdDiff = abs((stdPixels[midY * w + (w / 4)] and 0xFF) - (stdPixels[midY * w + (3 * w / 4)] and 0xFF))
        val vaultDiff = abs((vaultPixels[midY * w + (w / 4)] and 0xFF) - (vaultPixels[midY * w + (3 * w / 4)] and 0xFF))
        assertTrue("Expected Vault spec ($vaultDiff) to smooth contrast more than Standard ($stdDiff)", vaultDiff < stdDiff)
    }
}
