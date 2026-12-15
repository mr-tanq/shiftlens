package com.shiftlens.service

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import com.shiftlens.core.ShiftType
import kotlin.math.cos
import kotlin.math.sin

/**
 * Small vector icons drawn with the badge text colour: sun (morning), sunset (afternoon), moon (night).
 * Drawn rather than emoji so they look identical in every app and on every phone.
 */
object ShiftIcons {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val path = Path()
    private val cut = Path()
    private val oval = RectF()

    /** Draws the icon for [type] inside a square of side [size] centred on ([cx], [cy]). */
    fun draw(canvas: Canvas, type: ShiftType, cx: Float, cy: Float, size: Float, color: Int, nightEnd: Boolean = false) {
        fill.color = color
        stroke.color = color
        val r = size / 2f
        when {
            type == ShiftType.DAY -> sun(canvas, cx, cy, r)
            type == ShiftType.EVENING -> sunset(canvas, cx, cy, r)
            type == ShiftType.NIGHT || nightEnd -> moon(canvas, cx, cy, r)
        }
    }

    private fun sun(c: Canvas, cx: Float, cy: Float, r: Float) {
        c.drawCircle(cx, cy, r * 0.42f, fill)
        stroke.strokeWidth = r * 0.17f
        for (i in 0 until 8) {
            val a = Math.toRadians(i * 45.0)
            val ca = cos(a).toFloat()
            val sa = sin(a).toFloat()
            c.drawLine(cx + ca * r * 0.66f, cy + sa * r * 0.66f, cx + ca * r * 0.95f, cy + sa * r * 0.95f, stroke)
        }
    }

    private fun sunset(c: Canvas, cx: Float, cy: Float, r: Float) {
        val horizon = cy + r * 0.42f
        val sr = r * 0.58f
        oval.set(cx - sr, horizon - sr, cx + sr, horizon + sr)
        c.drawArc(oval, 180f, 180f, true, fill)
        stroke.strokeWidth = r * 0.17f
        c.drawLine(cx - r * 0.95f, horizon + r * 0.02f, cx + r * 0.95f, horizon + r * 0.02f, stroke)
        for (deg in listOf(-90.0, -140.0, -40.0, 180.0, 0.0)) {
            val a = Math.toRadians(deg)
            val ca = cos(a).toFloat()
            val sa = sin(a).toFloat()
            val inner = if (deg == 180.0 || deg == 0.0) r * 0.72f else r * 0.76f
            val y0 = if (deg == 180.0 || deg == 0.0) horizon - r * 0.32f else horizon
            c.drawLine(cx + ca * inner, y0 + sa * inner, cx + ca * r * 1.0f, y0 + sa * r * 1.0f, stroke)
        }
    }

    private fun moon(c: Canvas, cx: Float, cy: Float, r: Float) {
        path.reset()
        cut.reset()
        path.addCircle(cx - r * 0.08f, cy, r * 0.82f, Path.Direction.CW)
        cut.addCircle(cx + r * 0.38f, cy - r * 0.30f, r * 0.68f, Path.Direction.CW)
        path.op(cut, Path.Op.DIFFERENCE)
        c.drawPath(path, fill)
    }
}
