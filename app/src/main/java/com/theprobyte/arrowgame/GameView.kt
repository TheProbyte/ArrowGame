package com.theprobyte.arrowgame

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import com.theprobyte.arrowgame.game.Board
import com.theprobyte.arrowgame.game.Dir
import com.theprobyte.arrowgame.game.Level
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

class GameView(context: Context) : View(context) {

    interface Listener {
        fun onProgress(remaining: Int, total: Int, bumps: Int)
        fun onSolved(bumps: Int)
    }

    var listener: Listener? = null
    var hapticsEnabled = true

    private var level: Level? = null
    private var board: Board? = null
    private var colors = IntArray(0)
    private var bumps = 0
    private var solvedFired = false

    private class Anim(val exit: Boolean, val start: Long, val dist: Float, val forwardMs: Float, val from: Float = 0f)
    private class Flash(val start: Long, val dir: Int)

    private val anims = HashMap<Int, Anim>()
    private val flashes = HashMap<Int, Flash>()
    private var hintArrow = -1
    private var hintStart = 0L
    private var introStart = 0L

    private var cell = 0f
    private var ox = 0f
    private var oy = 0f
    private val density = resources.displayMetrics.density

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val headPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL_AND_STROKE
        strokeJoin = Paint.Join.ROUND
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.DOT }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.WHITE
    }
    private val path = Path()
    private val head = Path()
    private val pt = FloatArray(2)

    fun setLevel(l: Level) {
        level = l
        board = Board(l)
        colors = assignColors(l)
        anims.clear()
        flashes.clear()
        hintArrow = -1
        bumps = 0
        solvedFired = false
        introStart = SystemClock.uptimeMillis()
        layoutBoard()
        invalidate()
        listener?.onProgress(l.arrows.size, l.arrows.size, 0)
    }

    fun restart() {
        level?.let { setLevel(it) }
    }

    /** Highlights one arrow that can escape right now. */
    fun showHint() {
        val b = board ?: return
        if (hintArrow >= 0 && b.canExit(hintArrow) && anims[hintArrow] == null) {
            hintStart = SystemClock.uptimeMillis(); invalidate(); return
        }
        val free = b.freeArrows().filter { anims[it] == null }
        if (free.isEmpty()) return
        hintArrow = free[Random.nextInt(free.size)]
        hintStart = SystemClock.uptimeMillis()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        layoutBoard()
    }

    private fun layoutBoard() {
        val l = level ?: return
        if (width == 0 || height == 0) return
        val pad = 14 * density
        cell = min((width - 2 * pad) / l.w, (height - 2 * pad) / l.h)
        cell = min(cell, 72 * density)
        ox = (width - cell * l.w) / 2f
        oy = (height - cell * l.h) / 2f
    }

    /** For tests: current board state and the on-screen centre of a grid cell. */
    internal val boardForTest: Board? get() = board
    internal fun cellCenterForTest(c: Int) = cx(c) to cy(c)

    private fun cx(c: Int) = ox + (c % level!!.w + 0.5f) * cell
    private fun cy(c: Int) = oy + (c / level!!.w + 0.5f) * cell

    // ---------------------------------------------------------------- touch

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked != MotionEvent.ACTION_DOWN) return true
        val b = board ?: return true
        val a = arrowAt(event.x, event.y)
        if (a < 0) return true
        val now = SystemClock.uptimeMillis()
        // An arrow that is still bouncing can be tapped again; it continues from where it is.
        val current = anims[a]?.let { offsetOf(a, it, now) } ?: 0f
        if (a == hintArrow) hintArrow = -1
        val blocked = b.blocker(a)
        if (blocked == null) {
            b.remove(a)
            anims[a] = Anim(true, now, 0f, 0f, from = current)
            haptic(HapticFeedbackConstants.KEYBOARD_TAP)
        } else {
            val (blocker, dist) = blocked
            val travel = dist - 1 + 0.3f
            val forward = maxOf(80f, travel / 32f * 1000f)
            anims[a] = Anim(false, now, travel, forward, from = minOf(current, travel))
            flashes[blocker] = Flash(now + forward.toLong(), level!!.arrows[a].dir)
            bumps++
            haptic(HapticFeedbackConstants.VIRTUAL_KEY)
        }
        listener?.onProgress(b.remaining, level!!.arrows.size, bumps)
        invalidate()
        return true
    }

    private fun haptic(type: Int) {
        if (hapticsEnabled) performHapticFeedback(type)
    }

    private fun arrowAt(x: Float, y: Float): Int {
        val l = level ?: return -1
        val b = board ?: return -1
        val fx = (x - ox) / cell
        val fy = (y - oy) / cell
        val ix = floor(fx).toInt()
        val iy = floor(fy).toInt()
        if (ix in 0 until l.w && iy in 0 until l.h) {
            val o = b.occ[iy * l.w + ix]
            if (o >= 0) return o
        }
        // Forgiving touch: nearest arrow cell within reach.
        var best = -1
        var bestD = 0.85f * 0.85f
        for (j in iy - 1..iy + 1) for (i in ix - 1..ix + 1) {
            if (i !in 0 until l.w || j !in 0 until l.h) continue
            val o = b.occ[j * l.w + i]
            if (o < 0) continue
            val dx = fx - (i + 0.5f)
            val dy = fy - (j + 0.5f)
            val d = dx * dx + dy * dy
            if (d < bestD) {
                bestD = d; best = o
            }
        }
        return best
    }

    // ---------------------------------------------------------------- drawing

    override fun onDraw(canvas: Canvas) {
        val l = level ?: return
        val b = board ?: return
        val now = SystemClock.uptimeMillis()
        var animating = false

        // Board dots
        val dotR = cell * 0.07f
        for (c in l.mask.indices) if (l.mask[c]) canvas.drawCircle(cx(c), cy(c), dotR, dotPaint)

        // Intro: arrows pop in
        val intro = ((now - introStart) / 350f).coerceIn(0f, 1f)
        if (intro < 1f) animating = true

        // Advance animations
        val offsets = HashMap<Int, Float>()
        val done = ArrayList<Int>()
        for ((a, anim) in anims) {
            val p = offsetOf(a, anim, now)
            if (p == null) done.add(a) else offsets[a] = p
        }
        done.forEach { anims.remove(it) }
        if (anims.isNotEmpty()) animating = true

        // Hint glow
        if (hintArrow >= 0 && b.alive[hintArrow]) {
            val ht = (now - hintStart) / 1000f
            if (ht < 4f) {
                val pulse = 0.5f + 0.5f * sin(ht * 2 * PI.toFloat() * 1.2f)
                glowPaint.alpha = (60 + 110 * pulse).toInt()
                glowPaint.strokeWidth = cell * 0.55f
                buildArrowPath(l.arrows[hintArrow].cells, l.arrows[hintArrow].dir, offsets[hintArrow] ?: 0f)
                canvas.drawPath(path, glowPaint)
                animating = true
            } else hintArrow = -1
        }

        linePaint.strokeWidth = cell * 0.24f
        headPaint.strokeWidth = cell * 0.06f

        // Static arrows first, moving ones on top.
        for (pass in 0..1) {
            for (a in l.arrows.indices) {
                val moving = anims.containsKey(a)
                if ((pass == 1) != moving) continue
                if (!b.alive[a] && !moving) continue
                var color = colors[a]
                canvas.save()
                if (intro < 1f) {
                    val delay = (a % 7) * 0.05f
                    val s = ((intro - delay) / (1f - 0.3f)).coerceIn(0f, 1f)
                    val sc = easeOut(s)
                    val hc = l.arrows[a].head
                    canvas.scale(sc, sc, cx(hc), cy(hc))
                }
                flashes[a]?.let { f ->
                    val ft = (now - f.start) / 380f
                    if (ft >= 1f) flashes.remove(a)
                    else if (ft >= 0f) {
                        val shake = sin(ft * PI.toFloat() * 5) * (1 - ft) * cell * 0.09f
                        canvas.translate(Dir.DX[f.dir] * shake, Dir.DY[f.dir] * shake)
                        color = blend(color, Palette.BUMP, (1 - ft) * 0.85f)
                    }
                    animating = true
                }
                drawArrow(canvas, a, offsets[a] ?: 0f, color)
                canvas.restore()
            }
        }

        if (b.remaining == 0 && anims.isEmpty() && !solvedFired) {
            solvedFired = true
            post { listener?.onSolved(bumps) }
        }
        if (animating || flashes.isNotEmpty()) postInvalidateOnAnimation()
    }

    /** Current slide offset (in cells) of an animating arrow, or null once the animation is over. */
    private fun offsetOf(a: Int, anim: Anim, now: Long): Float? {
        val t = (now - anim.start) / 1000f
        return if (anim.exit) {
            val p = anim.from + 9f * t + 0.5f * 90f * t * t
            val viewSpan = (width + height) / cell + 2
            if (p > level!!.arrows[a].length + viewSpan) null else p
        } else {
            val tf = anim.forwardMs / 1000f
            val tb = tf * 1.2f + 0.05f
            when {
                t < tf -> anim.from + (anim.dist - anim.from) * easeOut(t / tf)
                t < tf + tb -> anim.dist * (1f - easeInOut((t - tf) / tb))
                else -> null
            }
        }
    }

    private fun drawArrow(canvas: Canvas, a: Int, p: Float, color: Int) {
        val arrow = level!!.arrows[a]
        buildArrowPath(arrow.cells, arrow.dir, p)
        linePaint.color = color
        canvas.drawPath(path, linePaint)

        // Arrowhead at the front end of the snake.
        pointAt(arrow.cells, arrow.dir, p + arrow.length - 1)
        val ex = pt[0]
        val ey = pt[1]
        val dx = Dir.DX[arrow.dir].toFloat()
        val dy = Dir.DY[arrow.dir].toFloat()
        val tip = cell * 0.32f
        val back = cell * 0.10f
        val half = cell * 0.30f
        head.reset()
        head.moveTo(ex + dx * tip, ey + dy * tip)
        head.lineTo(ex - dx * back - dy * half, ey - dy * back + dx * half)
        head.lineTo(ex - dx * back + dy * half, ey - dy * back - dx * half)
        head.close()
        headPaint.color = color
        canvas.drawPath(head, headPaint)
    }

    /** Builds the visible polyline of an arrow that has slid forward by [p] cells. */
    private fun buildArrowPath(cells: IntArray, dir: Int, p: Float) {
        val len = cells.size
        val end = p + len - 1
        path.reset()
        pointAt(cells, dir, p)
        path.moveTo(pt[0], pt[1])
        var i = floor(p).toInt() + 1
        while (i < end && i <= len - 1) {
            pointAt(cells, dir, i.toFloat())
            path.lineTo(pt[0], pt[1])
            i++
        }
        pointAt(cells, dir, end)
        path.lineTo(pt[0], pt[1])
    }

    /** Position along the arrow's body, continuing straight out past the head. */
    private fun pointAt(cells: IntArray, dir: Int, s: Float) {
        val len = cells.size
        if (s <= len - 1) {
            val i = floor(s).toInt().coerceIn(0, len - 1)
            val f = s - i
            val c0 = cells[i]
            val c1 = cells[min(i + 1, len - 1)]
            pt[0] = cx(c0) + (cx(c1) - cx(c0)) * f
            pt[1] = cy(c0) + (cy(c1) - cy(c0)) * f
        } else {
            val e = s - (len - 1)
            val hc = cells[len - 1]
            pt[0] = cx(hc) + Dir.DX[dir] * e * cell
            pt[1] = cy(hc) + Dir.DY[dir] * e * cell
        }
    }

    private fun assignColors(l: Level): IntArray {
        val rnd = Random(l.seed)
        val owner = IntArray(l.w * l.h) { -1 }
        l.arrows.forEachIndexed { i, a -> a.cells.forEach { owner[it] = i } }
        val out = IntArray(l.arrows.size) { -1 }
        val pal = Palette.ARROWS
        for (i in l.arrows.indices) {
            val used = HashSet<Int>()
            for (c in l.arrows[i].cells) {
                val x = c % l.w
                val y = c / l.w
                for (d in 0..3) {
                    val nx = x + Dir.DX[d]
                    val ny = y + Dir.DY[d]
                    if (nx !in 0 until l.w || ny !in 0 until l.h) continue
                    val o = owner[ny * l.w + nx]
                    if (o >= 0 && o != i && out[o] >= 0) used.add(out[o])
                }
            }
            val choices = pal.indices.filter { it !in used }
            out[i] = if (choices.isEmpty()) rnd.nextInt(pal.size) else choices[rnd.nextInt(choices.size)]
        }
        return IntArray(out.size) { pal[out[it]] }
    }

    private fun easeOut(t: Float) = 1 - (1 - t) * (1 - t)
    private fun easeInOut(t: Float) = if (t < 0.5f) 2 * t * t else 1 - (-2 * t + 2) * (-2 * t + 2) / 2

    private fun blend(a: Int, b: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        val r = (Color.red(a) + (Color.red(b) - Color.red(a)) * k).toInt()
        val g = (Color.green(a) + (Color.green(b) - Color.green(a)) * k).toInt()
        val bl = (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * k).toInt()
        return Color.rgb(r, g, bl)
    }
}
