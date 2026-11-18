package com.theprobyte.arrowgame

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.View

/** Thin line icons drawn on a 24×24 grid, inside a faint round outline. */
class IconView(context: Context, private val kind: Kind) : View(context) {

    enum class Kind { BACK, RESTART, HINT, FIT }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Palette.TEXT
    }
    private val path = Path()
    private val oval = RectF()

    init {
        val d = resources.displayMetrics.density
        val ring = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setStroke((1 * d).toInt().coerceAtLeast(1), Palette.LINE_FAINT)
        }
        val mask = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFFFFFFFF.toInt()) }
        background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), ring, mask)
        isClickable = true
        contentDescription = kind.name.lowercase()
    }

    override fun onDraw(canvas: Canvas) {
        val s = minOf(width, height) / 24f * 0.62f
        canvas.save()
        canvas.translate(width / 2f - 12 * s, height / 2f - 12 * s)
        canvas.scale(s, s)
        paint.strokeWidth = 1.7f
        path.reset()
        when (kind) {
            Kind.BACK -> {
                path.moveTo(14.5f, 5f); path.lineTo(7.5f, 12f); path.lineTo(14.5f, 19f)
                canvas.drawPath(path, paint)
            }
            Kind.RESTART -> {
                oval.set(4.5f, 4.5f, 19.5f, 19.5f)
                canvas.drawArc(oval, -60f, 300f, false, paint)
                // arrowhead at the arc's start (top right), pointing clockwise
                path.moveTo(15.2f, 2.6f); path.lineTo(15.75f, 5.5f); path.lineTo(12.9f, 6.4f)
                canvas.drawPath(path, paint)
            }
            Kind.HINT -> {
                path.moveTo(9f, 15.5f)
                path.cubicTo(6.5f, 13.8f, 5.5f, 11.8f, 5.5f, 9.8f)
                path.cubicTo(5.5f, 6.2f, 8.4f, 3.5f, 12f, 3.5f)
                path.cubicTo(15.6f, 3.5f, 18.5f, 6.2f, 18.5f, 9.8f)
                path.cubicTo(18.5f, 11.8f, 17.5f, 13.8f, 15f, 15.5f)
                path.lineTo(9f, 15.5f)
                path.moveTo(9.5f, 18.5f); path.lineTo(14.5f, 18.5f)
                path.moveTo(10.5f, 21f); path.lineTo(13.5f, 21f)
                canvas.drawPath(path, paint)
            }
            Kind.FIT -> {
                path.moveTo(4f, 9f); path.lineTo(4f, 4f); path.lineTo(9f, 4f)
                path.moveTo(15f, 4f); path.lineTo(20f, 4f); path.lineTo(20f, 9f)
                path.moveTo(20f, 15f); path.lineTo(20f, 20f); path.lineTo(15f, 20f)
                path.moveTo(9f, 20f); path.lineTo(4f, 20f); path.lineTo(4f, 15f)
                canvas.drawPath(path, paint)
            }
        }
        canvas.restore()
    }
}
