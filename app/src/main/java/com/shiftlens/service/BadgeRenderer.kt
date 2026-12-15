package com.shiftlens.service

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import com.shiftlens.core.BadgeMeasurer
import com.shiftlens.core.ShiftInfo
import com.shiftlens.core.ShiftType

/** Colours (as in the phone calendar): light blue morning, orange afternoon, purple night, green free. */
object ShiftColors {
    fun fill(t: ShiftType): Int = when (t) {
        ShiftType.DAY -> 0xFF2F8BE6.toInt()
        ShiftType.EVENING -> 0xFFF28C1E.toInt()
        ShiftType.NIGHT -> 0xFF8B5CF6.toInt()
        ShiftType.OFF -> 0xFF2E9E5B.toInt()
        ShiftType.LEAVE -> 0xFF1E8C74.toInt()
    }

    fun text(t: ShiftType): Int = when (t) {
        ShiftType.EVENING -> 0xFF2A1200.toInt()
        else -> Color.WHITE
    }
}

/**
 * Measures and draws shift badges. Shared by the overlay and by the in-app preview so they always match.
 * A badge is a rounded pill; several days become adjoining coloured segments inside one pill.
 */
class BadgeRenderer(private val density: Float) : BadgeMeasurer {
    var scale: Float = 1f
        set(v) { field = v; updateMetrics() }
    var opacity: Float = 0.95f

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        letterSpacing = 0.02f
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val rect = RectF()
    private val clipPath = android.graphics.Path()
    private val clipRect = RectF()

    private var padH = 0f
    private var height = 0f
    private var segGap = 0f
    private var iconSize = 0f
    private var iconGap = 0f

    init { updateMetrics() }

    private fun updateMetrics() {
        val s = density * scale
        textPaint.textSize = 10.5f * s
        padH = 5.5f * s
        height = 17f * s
        segGap = 1f * density
        iconSize = 10.5f * s
        iconGap = 3f * s
    }

    private class Segment(val info: ShiftInfo?, val text: String, val icon: Boolean)

    private fun segments(shifts: List<ShiftInfo>): List<Segment> = when {
        shifts.size == 1 -> listOf(Segment(shifts[0], shifts[0].badgeLabel, shifts[0].hasIcon))
        else -> shifts.take(MAX_SEGMENTS).map { Segment(it, it.compactLabel, it.type.isWork) } +
            (if (shifts.size > MAX_SEGMENTS) listOf(Segment(null, "+${shifts.size - MAX_SEGMENTS}", false)) else emptyList())
    }

    private fun segmentWidth(seg: Segment): Float =
        textPaint.measureText(seg.text) + 2 * padH + if (seg.icon) iconSize + iconGap else 0f

    override fun measure(shifts: List<ShiftInfo>): Pair<Int, Int> {
        val segs = segments(shifts)
        var w = 0f
        segs.forEach { w += segmentWidth(it) }
        w += segGap * (segs.size - 1)
        return Pair(kotlin.math.ceil(w).toInt() + 2, kotlin.math.ceil(height).toInt() + 2)
    }

    fun draw(canvas: Canvas, left: Float, top: Float, shifts: List<ShiftInfo>) {
        val segs = segments(shifts)
        val (w, h) = measure(shifts)
        val alpha = (opacity * 255).toInt().coerceIn(0, 255)
        val l = left + 1
        val t = top + 1
        val r = left + w - 1
        val b = top + h - 1
        val radius = (b - t) / 2f

        // Halo so the badge stays readable on both light and dark content.
        strokePaint.strokeWidth = 1.5f * density
        strokePaint.color = Color.argb((alpha * 0.35f).toInt(), 0, 0, 0)
        rect.set(l - 0.5f, t - 0.5f, r + 0.5f, b + 0.5f)
        canvas.drawRoundRect(rect, radius, radius, strokePaint)

        canvas.save()
        clipPath.reset()
        clipRect.set(l, t, r, b)
        clipPath.addRoundRect(clipRect, radius, radius, android.graphics.Path.Direction.CW)
        canvas.clipPath(clipPath)
        var x = l
        segs.forEachIndexed { i, seg ->
            val type = seg.info?.type
            val sw = segmentWidth(seg)
            val segRight = if (i == segs.lastIndex) r else x + sw
            fillPaint.color = if (type != null) ShiftColors.fill(type) else 0xFF5F6368.toInt()
            fillPaint.alpha = alpha
            canvas.drawRect(x, t, segRight, b, fillPaint)
            val fg = if (type != null) ShiftColors.text(type) else Color.WHITE
            val fgA = (fg and 0x00FFFFFF) or (alpha shl 24)
            var tx = x + padH
            if (seg.icon && type != null) {
                ShiftIcons.draw(canvas, type, tx + iconSize / 2f, (t + b) / 2f, iconSize, fgA, seg.info.endsNightShift)
                tx += iconSize + iconGap
            }
            textPaint.color = fgA
            val baseline = (t + b) / 2f - (textPaint.descent() + textPaint.ascent()) / 2f
            canvas.drawText(seg.text, tx, baseline, textPaint)
            x = segRight + segGap
        }
        canvas.restore()

        strokePaint.strokeWidth = 1f * density
        strokePaint.color = Color.argb((alpha * 0.85f).toInt(), 255, 255, 255)
        rect.set(l, t, r, b)
        canvas.drawRoundRect(rect, radius, radius, strokePaint)
    }

    companion object {
        const val MAX_SEGMENTS = 7
    }
}
