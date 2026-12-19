/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

import android.content.Context
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import androidx.annotation.ColorInt
import kotlin.math.abs

/**
 * The small pill on the divider, just above the bottom bar (#19): dragged sideways it resizes the
 * panels, and a tap gives them equal halves again. The pill is drawn smaller than the view, so
 * the finger has room to grab it.
 */
class PaneResizeHandleView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {
    /**
     * [centerRawX] is where the pill's center goes, on screen: the finger keeps the grip it took,
     * so the pill does not jump under it.
     */
    interface Listener {
        fun onResizeStart()
        fun onResizeMove(centerRawX: Float)
        fun onResizeEnd(centerRawX: Float)
        fun onResizeTap()
    }

    var listener: Listener? = null

    private val density = resources.displayMetrics.density
    private val pillWidth = 14 * density
    private val pillHeight = 40 * density
    private val pillRect = RectF()
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density
    }
    private val gripPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 1.5f * density
        strokeCap = Paint.Cap.ROUND
    }
    @ColorInt private var fillColor = 0xFF3A3A3A.toInt()
    @ColorInt private var pressedColor = 0xFF5C6BC0.toInt()
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downRawX = 0f
    private var grabOffset = 0f
    private var dragging = false

    init {
        isClickable = true
        isFocusable = true
        setColors(fillColor, 0xFF1D1D1D.toInt(), 0xFFBDBDBD.toInt(), pressedColor)
        // A light shadow under the pill, so it reads as something to grab over the list.
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                updatePillRect()
                val radius = pillWidth / 2
                outline.setRoundRect(
                    pillRect.left.toInt(), pillRect.top.toInt(), pillRect.right.toInt(),
                    pillRect.bottom.toInt(), radius
                )
            }
        }
        elevation = 3 * density
    }

    fun setColors(
        @ColorInt fill: Int,
        @ColorInt stroke: Int,
        @ColorInt grip: Int,
        @ColorInt pressed: Int
    ) {
        fillColor = fill
        pressedColor = pressed
        strokePaint.color = stroke
        gripPaint.color = grip
        invalidate()
    }

    private fun updatePillRect() {
        val cx = width / 2f
        val cy = height / 2f
        pillRect.set(cx - pillWidth / 2, cy - pillHeight / 2, cx + pillWidth / 2, cy + pillHeight / 2)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        updatePillRect()
        val radius = pillWidth / 2
        fillPaint.color = if (isPressed || dragging) pressedColor else fillColor
        canvas.drawRoundRect(pillRect, radius, radius, fillPaint)
        canvas.drawRoundRect(pillRect, radius, radius, strokePaint)
        val cx = pillRect.centerX()
        val cy = pillRect.centerY()
        val gap = 2.25f * density
        val half = 7 * density
        canvas.drawLine(cx - gap, cy - half, cx - gap, cy + half, gripPaint)
        canvas.drawLine(cx + gap, cy - half, cx + gap, cy + half, gripPaint)
    }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        invalidate()
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        // At a screen edge the system back gesture would take the drag (gesture navigation).
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            systemGestureExclusionRects = listOf(Rect(0, 0, width, height))
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                grabOffset = width / 2f - event.x
                dragging = false
                // Keeps the side menu (and any list) from taking the drag.
                parent?.requestDisallowInterceptTouchEvent(true)
                isPressed = true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && abs(event.rawX - downRawX) > touchSlop) {
                    dragging = true
                    listener?.onResizeStart()
                }
                if (dragging) listener?.onResizeMove(event.rawX + grabOffset)
            }
            MotionEvent.ACTION_UP -> {
                isPressed = false
                if (dragging) {
                    dragging = false
                    listener?.onResizeEnd(event.rawX + grabOffset)
                } else {
                    performClick()
                }
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> {
                isPressed = false
                if (dragging) {
                    dragging = false
                    listener?.onResizeEnd(event.rawX + grabOffset)
                }
                invalidate()
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        listener?.onResizeTap()
        return true
    }
}
