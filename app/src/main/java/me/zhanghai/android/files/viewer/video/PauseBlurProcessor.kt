/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.video

import android.graphics.Bitmap
import kotlin.math.roundToInt

/**
 * Computes strong, border-safe pause blur thumbnails for video playback without relying on
 * live View `RenderEffect` shaders over a `SurfaceView` punch-hole (which flicker at the
 * surface seam when controls or marquee text re-composite over the window).
 */
object PauseBlurProcessor {

    data class Spec(
        val maxDimension: Int,
        val radius: Int,
        val dimAlpha: Int
    )

    val STANDARD_SPEC = Spec(maxDimension = 112, radius = 6, dimAlpha = 75)
    val VAULT_SPEC = Spec(maxDimension = 72, radius = 11, dimAlpha = 115)

    fun captureSize(surfaceWidth: Int, surfaceHeight: Int, maxDim: Int): Pair<Int, Int> {
        if (surfaceWidth <= 0 || surfaceHeight <= 0) return 1 to 1
        val cap = maxDim.coerceAtLeast(8)
        val longest = maxOf(surfaceWidth, surfaceHeight)
        val scale = cap.toFloat() / longest.toFloat()
        val minBound = minOf(8, surfaceWidth)
        val minBoundH = minOf(8, surfaceHeight)
        val w = (surfaceWidth * scale).roundToInt().coerceIn(minBound, cap)
        val h = (surfaceHeight * scale).roundToInt().coerceIn(minBoundH, cap)
        return w to h
    }

    /**
     * Eliminates 1px PixelCopy surface-edge stride/black borders by replicating the inner frame,
     * applies 3 passes of clamped separable box blur (equivalent to a smooth Gaussian blur),
     * bakes dim darkness into RGB channels, and forces full 0xFF opacity so no border leaks.
     */
    fun blurAndDimPixels(
        pixels: IntArray,
        width: Int,
        height: Int,
        radius: Int,
        dimAlpha: Int
    ) {
        if (width <= 0 || height <= 0 || pixels.size < width * height) return

        // Replace 1px outer frame with inner neighbors to remove Surface/PixelCopy seam artifacts.
        if (width >= 4 && height >= 4) {
            System.arraycopy(pixels, width, pixels, 0, width)
            System.arraycopy(pixels, (height - 2) * width, pixels, (height - 1) * width, width)
            for (y in 0 until height) {
                val row = y * width
                pixels[row] = pixels[row + 1]
                pixels[row + width - 1] = pixels[row + width - 2]
            }
        }

        val r = radius.coerceIn(1, 24)
        val div = r * 2 + 1
        val total = width * height
        val temp = IntArray(total)

        repeat(3) {
            // Horizontal pass (clamped edges — never black).
            for (y in 0 until height) {
                val row = y * width
                var rSum = 0
                var gSum = 0
                var bSum = 0
                for (dx in -r..r) {
                    val sx = dx.coerceIn(0, width - 1)
                    val p = pixels[row + sx]
                    rSum += (p ushr 16) and 0xFF
                    gSum += (p ushr 8) and 0xFF
                    bSum += p and 0xFF
                }
                for (x in 0 until width) {
                    temp[row + x] = (0xFF shl 24) or
                        ((rSum / div) shl 16) or
                        ((gSum / div) shl 8) or
                        (bSum / div)
                    val prevX = (x - r).coerceIn(0, width - 1)
                    val nextX = (x + r + 1).coerceIn(0, width - 1)
                    val prevP = pixels[row + prevX]
                    val nextP = pixels[row + nextX]
                    rSum += ((nextP ushr 16) and 0xFF) - ((prevP ushr 16) and 0xFF)
                    gSum += ((nextP ushr 8) and 0xFF) - ((prevP ushr 8) and 0xFF)
                    bSum += (nextP and 0xFF) - (prevP and 0xFF)
                }
            }

            // Vertical pass (clamped edges — never black).
            for (x in 0 until width) {
                var rSum = 0
                var gSum = 0
                var bSum = 0
                for (dy in -r..r) {
                    val sy = dy.coerceIn(0, height - 1)
                    val p = temp[sy * width + x]
                    rSum += (p ushr 16) and 0xFF
                    gSum += (p ushr 8) and 0xFF
                    bSum += p and 0xFF
                }
                for (y in 0 until height) {
                    pixels[y * width + x] = (0xFF shl 24) or
                        ((rSum / div) shl 16) or
                        ((gSum / div) shl 8) or
                        (bSum / div)
                    val prevY = (y - r).coerceIn(0, height - 1)
                    val nextY = (y + r + 1).coerceIn(0, height - 1)
                    val prevP = temp[prevY * width + x]
                    val nextP = temp[nextY * width + x]
                    rSum += ((nextP ushr 16) and 0xFF) - ((prevP ushr 16) and 0xFF)
                    gSum += ((nextP ushr 8) and 0xFF) - ((prevP ushr 8) and 0xFF)
                    bSum += (nextP and 0xFF) - (prevP and 0xFF)
                }
            }
        }

        val keep = (255 - dimAlpha.coerceIn(0, 245))
        for (i in 0 until total) {
            val p = pixels[i]
            val pr = (((p ushr 16) and 0xFF) * keep) / 255
            val pg = (((p ushr 8) and 0xFF) * keep) / 255
            val pb = ((p and 0xFF) * keep) / 255
            pixels[i] = (0xFF shl 24) or (pr shl 16) or (pg shl 8) or pb
        }
    }

    fun blurBitmapInPlace(bitmap: Bitmap, spec: Spec) {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        blurAndDimPixels(pixels, w, h, spec.radius, spec.dimAlpha)
        bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
    }
}
