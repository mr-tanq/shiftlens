package com.shiftlens.service

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import com.shiftlens.core.BadgeMeasurer
import com.shiftlens.core.ShiftInfo
import com.shiftlens.core.ShiftType

/** Colours of the visual language: green OFF, yellow 07–15, orange 15–23, blue 23–07. */
object ShiftColors {
    fun fill(t: ShiftType): Int = when (t) {
        ShiftType.OFF -> 0xFF2E9E5B.toInt()
        ShiftType.LEAVE -> 0xFF1E8C74.toInt()
        ShiftType.DAY -> 0xFFF7C948.toInt()
        ShiftType.EVENING -> 0xFFF2862E.toInt()
        ShiftType.NIGHT -> 0xFF2F66E0.toInt()
    }

    fun text(t: ShiftType): Int = when (t) {
        ShiftType.DAY -> 0xFF2B2100.toInt()
        ShiftType.EVENING -> 0xFF2A1200.toInt()
        else -> Color.WHITE
    }

    /** Accent used to mark "you finish a night shift at 07:00 this morning". */
    val nightEnd: Int = 0xFF2F66E0.toInt()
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
    private var stripe = 0f

    init { updateMetrics() }

    private fun updateMetrics() {
        val s = density * scale
        textPaint.textSize = 10.5f * s
        padH = 5.5f * s
        height = 16f * s
        segGap = 1f * density
        stripe = 3f * s
    }

    private fun labels(shifts: List<ShiftInfo>): List<String> = when {
        shifts.size == 1 -> listOf(shifts[0].badgeLabel)
        shifts.size <= 3 -> shifts.map { it.type.label }
        else -> shifts.take(MAX_SEGMENTS).map { it.compactLabel } +
            (if (shifts.size > MAX_SEGMENTS) listOf("+${shifts.size - MAX_SEGMENTS}") else emptyList())
    }

    private fun segmentWidth(label: String, endsNight: Boolean): Float =
        textPaint.measureText(label) + 2 * padH + if (endsNight) stripe + padH * 0.4f else 0f

    override fun measure(shifts: List<ShiftInfo>): Pair<Int, Int> {
        val ls = labels(shifts)
        var w = 0f
        ls.forEachIndexed { i, l -> w += segmentWidth(l, shifts.getOrNull(i)?.endsNightShift == true && ls.size == 1) }
        w += segGap * (ls.size - 1)
        return Pair(kotlin.math.ceil(w).toInt() + 2, kotlin.math.ceil(height).toInt() + 2)
    }

    fun draw(canvas: Canvas, left: Float, top: Float, shifts: List<ShiftInfo>) {
        val ls = labels(shifts)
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
        ls.forEachIndexed { i, label ->
            val info = shifts.getOrNull(i)
            val type = info?.type
            val endsNight = info?.endsNightShift == true
            val single = ls.size == 1
            val sw = segmentWidth(label, endsNight && single)
            val segRight = if (i == ls.lastIndex) r else x + sw
            fillPaint.color = if (type != null) ShiftColors.fill(type) else 0xFF5F6368.toInt()
            fillPaint.alpha = alpha
            canvas.drawRect(x, t, segRight, b, fillPaint)
            var tx = x + padH
            if (endsNight) {
                // Blue stripe: the night shift ends at 07:00 that morning.
                fillPaint.color = ShiftColors.nightEnd
                fillPaint.alpha = alpha
                val sw2 = if (single) stripe + padH * 0.4f else stripe
                canvas.drawRect(x, t, x + sw2, b, fillPaint)
                if (single) tx += stripe + padH * 0.4f
            }
            textPaint.color = if (type != null) ShiftColors.text(type) else Color.WHITE
            textPaint.alpha = alpha
            val baseline = (t + b) / 2f - (textPaint.descent() + textPaint.ascent()) / 2f
            canvas.drawText(label, tx, baseline, textPaint)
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
