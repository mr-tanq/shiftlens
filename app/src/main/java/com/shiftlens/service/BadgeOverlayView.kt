package com.shiftlens.service

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.view.View
import com.shiftlens.core.PlacedBadge

/**
 * One full-screen, non-touchable view that draws every badge. Updating badges only invalidates this view,
 * so nothing is added or removed from the window manager while scrolling (no flicker, no touch blocking).
 */
@SuppressLint("ViewConstructor")
class BadgeOverlayView(context: Context, val renderer: BadgeRenderer) : View(context) {
    private var badges: List<PlacedBadge> = emptyList()
    private val loc = IntArray(2)

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    fun show(list: List<PlacedBadge>) {
        if (list == badges) return
        badges = list
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (badges.isEmpty()) return
        getLocationOnScreen(loc)
        canvas.save()
        canvas.translate(-loc[0].toFloat(), -loc[1].toFloat())
        for (b in badges) renderer.draw(canvas, b.box.left.toFloat(), b.box.top.toFloat(), b.shifts)
        canvas.restore()
    }
}
