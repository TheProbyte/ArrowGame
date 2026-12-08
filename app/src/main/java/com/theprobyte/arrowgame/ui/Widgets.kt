package com.theprobyte.arrowgame.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import com.theprobyte.arrowgame.Palette
import kotlin.math.hypot
import kotlin.math.max

private val Context.dp get() = resources.displayMetrics.density

/** Gives any view a soft spring "press": scales to 97% on touch, overshoots back on release. */
@SuppressLint("ClickableViewAccessibility")
fun View.pressSpring() {
    setOnTouchListener { v, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> v.animate().scaleX(0.965f).scaleY(0.965f).setDuration(90)
                .setInterpolator(DecelerateInterpolator()).start()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.animate().scaleX(1f).scaleY(1f).setDuration(260)
                .setInterpolator(OvershootInterpolator(2.4f)).start()
        }
        false
    }
}

/** A thin-line slider with a white dot, 0..1. */
class LineSlider(context: Context) : View(context) {
    var value = 0.5f
        set(v) { field = v.coerceIn(0f, 1f); invalidate() }
    var onChange: ((Float) -> Unit)? = null
    var onRelease: ((Float) -> Unit)? = null

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeWidth = 1.5f * context.dp }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.TEXT }
    private var dragging = false
    private val inset = 12 * context.dp

    override fun onDraw(c: Canvas) {
        val y = height / 2f
        val x0 = inset
        val x1 = width - inset
        val x = x0 + (x1 - x0) * value
        line.color = Palette.LINE
        c.drawLine(x0, y, x1, y, line)
        line.color = Palette.TEXT
        if (x > x0) c.drawLine(x0, y, x, y, line)
        c.drawCircle(x, y, (if (dragging) 9f else 7f) * context.dp, dot)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val x0 = inset
        val x1 = width - inset
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { dragging = true; parent?.requestDisallowInterceptTouchEvent(true) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> dragging = false
        }
        value = ((e.x - x0) / max(1f, x1 - x0))
        onChange?.invoke(value)
        if (!dragging) onRelease?.invoke(value)
        invalidate()
        return true
    }
}

/** A minimal pill switch: outlined when off, filled white with a black knob when on. */
class PillToggle(context: Context) : View(context) {
    var checked = false
        set(v) {
            if (field == v) return
            field = v
            ValueAnimator.ofFloat(knob, if (v) 1f else 0f).apply {
                duration = 220
                interpolator = OvershootInterpolator(1.6f)
                addUpdateListener { knob = it.animatedValue as Float; invalidate() }
            }.start()
        }
    var onToggle: ((Boolean) -> Unit)? = null
    private var knob = 0f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()

    init {
        setOnClickListener { checked = !checked; onToggle?.invoke(checked) }
    }

    fun setInitial(v: Boolean) { checked = v; knob = if (v) 1f else 0f; invalidate() }

    override fun onDraw(c: Canvas) {
        val d = context.dp
        val w = 46 * d
        val h = 26 * d
        r.set(width - w, (height - h) / 2f, width.toFloat(), (height + h) / 2f)
        val k = knob.coerceIn(0f, 1f)
        p.style = Paint.Style.FILL
        p.color = Palette.TEXT
        p.alpha = (k * 255).toInt()
        c.drawRoundRect(r, h / 2, h / 2, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = 1.2f * d
        p.color = Palette.LINE
        c.drawRoundRect(r, h / 2, h / 2, p)
        p.style = Paint.Style.FILL
        p.color = if (k > 0.5f) Palette.BG else Palette.TEXT
        p.alpha = 255
        val cx = r.left + h / 2 + (w - h) * knob
        c.drawCircle(cx, r.centerY(), h / 2 - 4 * d, p)
    }
}

/**
 * "31 arrows left · 2 bumps" where the numbers roll: the old value slides up and
 * fades while the new one rises in.
 */
class StatusLine(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.TEXT_DIM
        textSize = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 12f, context.resources.displayMetrics)
        typeface = Typeface.DEFAULT
    }
    private var remaining = 0
    private var prevRemaining = 0
    private var bumps = 0
    private var prevBumps = 0
    private var changedR = 0L
    private var changedB = 0L
    private val rollMs = 260f

    fun set(remaining: Int, bumps: Int, animate: Boolean) {
        val now = SystemClock.uptimeMillis()
        if (remaining != this.remaining) {
            prevRemaining = if (animate) this.remaining else remaining
            this.remaining = remaining; changedR = if (animate) now else 0L
        }
        if (bumps != this.bumps) {
            prevBumps = if (animate) this.bumps else bumps
            this.bumps = bumps; changedB = if (animate) now else 0L
        }
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val h = (paint.fontSpacing + 4 * context.dp).toInt()
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), h)
    }

    override fun onDraw(c: Canvas) {
        val now = SystemClock.uptimeMillis()
        val base = height / 2f - (paint.ascent() + paint.descent()) / 2f
        var x = 0f
        x = rolling(c, x, base, remaining, prevRemaining, changedR, now)
        x = text(c, x, base, if (remaining == 1) " arrow left" else " arrows left")
        if (bumps > 0) {
            x = text(c, x, base, "  ·  ")
            x = rolling(c, x, base, bumps, prevBumps, changedB, now)
            text(c, x, base, if (bumps == 1) " bump" else " bumps")
        }
        if ((changedR > 0 && now - changedR < rollMs) || (changedB > 0 && now - changedB < rollMs)) postInvalidateOnAnimation()
    }

    private fun text(c: Canvas, x: Float, y: Float, s: String): Float {
        paint.alpha = 255
        c.drawText(s, x, y, paint)
        return x + paint.measureText(s)
    }

    private fun rolling(c: Canvas, x: Float, y: Float, value: Int, prev: Int, changed: Long, now: Long): Float {
        val s = value.toString()
        val k = if (changed == 0L) 1f else ((now - changed) / rollMs).coerceIn(0f, 1f)
        val e = 1f - (1f - k) * (1f - k)
        val shift = paint.textSize * 0.9f
        if (k < 1f && prev != value) {
            val ps = prev.toString()
            paint.alpha = ((1f - e) * 255).toInt()
            c.drawText(ps, x, y - shift * e, paint)
            paint.alpha = (e * 255).toInt()
            c.drawText(s, x, y + shift * (1f - e), paint)
            paint.alpha = 255
            return x + max(paint.measureText(s), paint.measureText(ps) * (1f - e))
        }
        paint.alpha = 255
        c.drawText(s, x, y, paint)
        return x + paint.measureText(s)
    }
}

/**
 * Level tile background: outline, or white fill that can sweep in as a radial wipe
 * from the centre ([fill] 0..1).
 */
class TileDrawable(private val density: Float) : Drawable() {
    var fill = 0f
        set(v) { field = v; invalidateSelf() }
    var stroke = 0
    /** For a level left part-way: how much of it is cleared (a thin bar along the bottom). */
    var partial = 0f
        set(v) { field = v; invalidateSelf() }

    /** Optional tiny silhouette of the level's board shape (unit width, see [Silhouettes]). */
    var silhouette: Silhouettes.Shape? = null
        set(v) { field = v; invalidateSelf() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private val clip = Path()

    override fun draw(c: Canvas) {
        r.set(bounds)
        val rad = 16 * density
        if (stroke != 0 && fill < 1f) {
            p.style = Paint.Style.STROKE
            p.strokeWidth = max(1f, 1.2f * density)
            p.color = stroke
            r.inset(p.strokeWidth / 2, p.strokeWidth / 2)
            c.drawRoundRect(r, rad, rad, p)
            r.set(bounds)
        }
        if (fill > 0f) {
            p.style = Paint.Style.FILL
            p.color = Palette.TEXT
            if (fill >= 1f) c.drawRoundRect(r, rad, rad, p)
            else {
                clip.rewind()
                clip.addRoundRect(r, rad, rad, Path.Direction.CW)
                c.save()
                c.clipPath(clip)
                val maxR = hypot(r.width(), r.height()) / 2f
                c.drawCircle(r.centerX(), r.centerY(), maxR * fill, p)
                c.restore()
            }
        }
        if (partial > 0f && fill < 0.5f) {
            val inset = 12 * density
            val y = r.bottom - 9 * density
            p.style = Paint.Style.STROKE
            p.strokeCap = Paint.Cap.ROUND
            p.strokeWidth = 2 * density
            p.color = Palette.LINE
            c.drawLine(r.left + inset, y, r.right - inset, y, p)
            p.color = Palette.TEXT
            c.drawLine(r.left + inset, y, r.left + inset + (r.width() - 2 * inset) * partial.coerceIn(0f, 1f), y, p)
            p.strokeCap = Paint.Cap.BUTT
        }
        val sil = silhouette
        if (sil != null && fill > 0.5f) {
            // the board's shape, very faint behind the number
            val box = minOf(r.width() / 1f, r.height() / sil.aspect) * 0.78f
            val w = box
            val h = box * sil.aspect
            c.save()
            c.translate(r.centerX() - w / 2f, r.centerY() - h / 2f)
            c.scale(w, w)
            p.style = Paint.Style.FILL
            p.color = Palette.BG
            p.alpha = (((fill - 0.5f) * 2f).coerceIn(0f, 1f) * 30).toInt()
            c.drawPath(sil.path, p)
            p.alpha = 255
            c.restore()
        }
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}


/** Tiny silhouettes of board shapes for the level grid, cached per level shape. */
object Silhouettes {
    class Shape(val path: Path, val aspect: Float)

    private val cache = HashMap<String, Shape?>()

    /** Null for plain rectangular boards (nothing interesting to show). */
    fun forLevel(level: Int): Shape? {
        val spec = com.theprobyte.arrowgame.game.LevelCatalog.spec(level)
        if (spec.shape == com.theprobyte.arrowgame.game.Shape.RECT) return null
        val aspect = spec.h / spec.w.toFloat()
        val key = "${spec.shape}-${(aspect * 20).toInt()}"
        return cache.getOrPut(key) {
            val cols = 14
            val rows = (cols * aspect).toInt().coerceAtLeast(1)
            val mask = com.theprobyte.arrowgame.game.Shapes.mask(spec.shape, cols, rows)
            val path = Path()
            val cell = 1f / cols
            for (y in 0 until rows) for (x in 0 until cols) {
                if (!mask[y * cols + x]) continue
                path.addRect(x * cell, y * cell, (x + 1) * cell, (y + 1) * cell, Path.Direction.CW)
            }
            Shape(path, rows / cols.toFloat())
        }
    }
}

/**
 * A five-pointed star that draws its outline, then fills softly, in gold. Used on the
 * win card for perfect clears.
 */
class StarView(context: Context) : View(context) {
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND
        color = Palette.GOLD; strokeWidth = 2f * context.dp
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.GOLD }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND; color = Palette.GOLD; strokeWidth = 7f * context.dp
    }
    private val star = Path()
    private val part = Path()
    private val measure = android.graphics.PathMeasure()
    private var start = 0L
    private var length = 0f

    fun play(delayMs: Long) {
        start = SystemClock.uptimeMillis() + delayMs
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        star.rewind()
        val cx = w / 2f
        val cy = h / 2f + h * 0.03f
        val outer = minOf(w, h) * 0.44f
        val inner = outer * 0.45f
        for (i in 0 until 10) {
            val r = if (i % 2 == 0) outer else inner
            val a = -Math.PI / 2 + i * Math.PI / 5
            val x = cx + (r * Math.cos(a)).toFloat()
            val y = cy + (r * Math.sin(a)).toFloat()
            if (i == 0) star.moveTo(x, y) else star.lineTo(x, y)
        }
        star.close()
        measure.setPath(star, true)
        length = measure.length
    }

    override fun onDraw(c: Canvas) {
        if (start == 0L) return
        val t = (SystemClock.uptimeMillis() - start) / 1000f
        if (t < 0f) { postInvalidateOnAnimation(); return }
        val trace = (t / 0.7f).coerceIn(0f, 1f)
        val eased = 1f - (1f - trace) * (1f - trace) * (1f - trace)
        part.rewind()
        measure.getSegment(0f, length * eased, part, true)
        val fillK = ((t - 0.55f) / 0.5f).coerceIn(0f, 1f)
        if (fillK > 0f) {
            glow.alpha = (fillK * 40).toInt()
            c.drawPath(star, glow)
            fill.alpha = (fillK * 235).toInt()
            c.drawPath(star, fill)
        }
        c.drawPath(part, stroke)
        if (trace < 1f || fillK < 1f) postInvalidateOnAnimation()
    }
}
