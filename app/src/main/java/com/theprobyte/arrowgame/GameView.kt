package com.theprobyte.arrowgame

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import com.theprobyte.arrowgame.game.Board
import com.theprobyte.arrowgame.game.Dir
import com.theprobyte.arrowgame.game.Level
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * Draws and plays a board. All board drawing happens in "world" pixels (the board
 * fitted to the view); a zoom + pan transform maps world to screen.
 */
class GameView(context: Context) : View(context) {

    interface Listener {
        fun onProgress(remaining: Int, total: Int, bumps: Int)
        fun onSolved(bumps: Int)
        fun onZoomChanged(zoomed: Boolean) {}
    }

    var listener: Listener? = null
    var hapticsEnabled = true
    var sfx: Sfx? = null

    /** Background demo for the menu: ignores touch and plays itself. */
    var demoLevels: (() -> Level)? = null
        set(v) {
            field = v
            removeCallbacks(demoTick)
            if (v != null) {
                setLevel(v())
                postDelayed(demoTick, 1200)
            }
        }

    private var level: Level? = null
    private var board: Board? = null
    private var bumps = 0
    private var solvedFired = false
    private var solvedAt = 0L
    private var rippleX = 0f
    private var rippleY = 0f

    private class Anim(
        val exit: Boolean,
        val start: Long,
        val dist: Float,
        val forwardMs: Float,
        val from: Float = 0f,
        /** Offset at which the head crosses the board edge (exit only). */
        val edgeAt: Float = 0f,
    ) {
        var sparked = false
    }

    private class Flash(val start: Long, val dir: Int)
    private class Spark(val x: Float, val y: Float, val vx: Float, val vy: Float, val start: Long, val size: Float)

    private val anims = HashMap<Int, Anim>()
    private val flashes = HashMap<Int, Flash>()
    private val sparks = ArrayList<Spark>()
    private var hintArrow = -1
    private var hintStart = 0L
    private var introStart = 0L

    // Board layout at zoom 1 ("world" pixels).
    private var cell = 0f
    private var ox = 0f
    private var oy = 0f
    private val density = resources.displayMetrics.density
    private val pad = 14 * density

    // View transform: screen = world * zoom + (tx, ty)
    private var zoom = 1f
    private var tx = 0f
    private var ty = 0f
    private var zoomedNotified = false

    // Gesture state
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var tapCandidate = false
    private var panning = false
    private var velocity: VelocityTracker? = null
    private var flingVx = 0f
    private var flingVy = 0f
    private var lastFrame = 0L
    private var zoomAnimStart = -1L
    private var zoomFrom = floatArrayOf(1f, 0f, 0f)

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
            tapCandidate = false
            panning = false
            flingVx = 0f; flingVy = 0f
            zoomAnimStart = -1L
            return maxZoom() > 1.01f
        }

        override fun onScale(detector: ScaleGestureDetector): Boolean {
            zoomAround(zoom * detector.scaleFactor, detector.focusX, detector.focusY)
            return true
        }
    })

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val headPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL_AND_STROKE
        strokeJoin = Paint.Join.ROUND
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val sparkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.WHITE
    }
    private val path = Path()
    private val head = Path()
    private val pt = FloatArray(2)

    // ------------------------------------------------------------- level setup

    fun setLevel(l: Level) {
        level = l
        board = Board(l)
        anims.clear()
        flashes.clear()
        sparks.clear()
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
        sfx?.hint()
        invalidate()
    }

    /** Smoothly returns to the whole-board view. */
    fun resetZoom() {
        if (zoom <= 1.001f) return
        zoomFrom = floatArrayOf(zoom, tx, ty)
        zoomAnimStart = SystemClock.uptimeMillis()
        flingVx = 0f; flingVy = 0f
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        layoutBoard()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        removeCallbacks(demoTick)
    }

    private fun layoutBoard() {
        val l = level ?: return
        if (width == 0 || height == 0) return
        cell = min((width - 2 * pad) / l.w, (height - 2 * pad) / l.h)
        cell = min(cell, 72 * density)
        ox = (width - cell * l.w) / 2f
        oy = (height - cell * l.h) / 2f
        zoom = 1f; tx = 0f; ty = 0f
        zoomAnimStart = -1L
        flingVx = 0f; flingVy = 0f
        notifyZoom()
    }

    private fun cx(c: Int) = ox + (c % level!!.w + 0.5f) * cell
    private fun cy(c: Int) = oy + (c / level!!.w + 0.5f) * cell

    // ------------------------------------------------------------ test hooks

    internal val boardForTest: Board? get() = board
    internal val zoomForTest: Float get() = zoom
    internal val maxZoomForTest: Float get() = maxZoom()

    /** Screen position of a cell centre, with the current zoom and pan applied. */
    internal fun cellCenterForTest(c: Int) = (cx(c) * zoom + tx) to (cy(c) * zoom + ty)

    internal fun zoomForTest(z: Float, focusX: Float, focusY: Float) = zoomAround(z, focusX, focusY)

    // ---------------------------------------------------------- zoom and pan

    /** Big boards can zoom until a cell is ~150dp; every board can at least double. */
    private fun maxZoom() = if (cell <= 0f) 1f else max(2f, min(6f, 150 * density / cell))

    private fun zoomAround(newZoom: Float, fx: Float, fy: Float) {
        val z = newZoom.coerceIn(1f, maxZoom())
        tx = fx - (fx - tx) * (z / zoom)
        ty = fy - (fy - ty) * (z / zoom)
        zoom = z
        clampPan()
        notifyZoom()
        invalidate()
    }

    /**
     * Keeps the board reachable. At the whole-board view it is centred; once zoomed in,
     * its edges may be pulled about a third of the way into the screen so there is
     * breathing room around them.
     */
    private fun clampPan() {
        val l = level ?: return
        val ramp = ((zoom - 1f) / 0.6f).coerceIn(0f, 1f)
        tx = clampAxis(tx, width.toFloat(), l.w * cell * zoom, ox * zoom, ramp)
        ty = clampAxis(ty, height.toFloat(), l.h * cell * zoom, oy * zoom, ramp)
    }

    private fun clampAxis(t: Float, view: Float, board: Float, origin: Float, ramp: Float): Float {
        val margin = pad + view * 0.34f * ramp
        val centred = (view - board) / 2f
        // Allowed range for the board's leading edge on screen.
        val lo = min(view - margin - board, centred)
        val hi = max(margin, centred)
        return (t + origin).coerceIn(lo, hi) - origin
    }

    private fun notifyZoom() {
        val zoomed = zoom > 1.01f
        if (zoomed != zoomedNotified) {
            zoomedNotified = zoomed
            listener?.onZoomChanged(zoomed)
        }
    }

    // ---------------------------------------------------------------- touch

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (demoLevels != null) return false
        scaleDetector.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; lastX = e.x; lastY = e.y
                tapCandidate = true
                panning = false
                flingVx = 0f; flingVy = 0f
                zoomAnimStart = -1L
                velocity?.recycle()
                velocity = VelocityTracker.obtain().also { it.addMovement(e) }
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                tapCandidate = false
                panning = false
            }
            MotionEvent.ACTION_MOVE -> {
                velocity?.addMovement(e)
                if (e.pointerCount == 1 && !scaleDetector.isInProgress) {
                    if (!panning && hypot(e.x - downX, e.y - downY) > touchSlop) {
                        panning = true
                        tapCandidate = false
                    }
                    if (panning) {
                        tx += e.x - lastX
                        ty += e.y - lastY
                        clampPan()
                        invalidate()
                    }
                }
                lastX = e.getX(0); lastY = e.getY(0)
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val keep = if (e.actionIndex == 0) 1 else 0
                lastX = e.getX(keep); lastY = e.getY(keep)
            }
            MotionEvent.ACTION_UP -> {
                if (tapCandidate) {
                    handleTap(downX, downY)
                } else if (panning && zoom > 1.01f) {
                    velocity?.let {
                        it.computeCurrentVelocity(1000)
                        flingVx = it.xVelocity
                        flingVy = it.yVelocity
                        lastFrame = SystemClock.uptimeMillis()
                        invalidate()
                    }
                }
                velocity?.recycle(); velocity = null
                tapCandidate = false
                panning = false
            }
            MotionEvent.ACTION_CANCEL -> {
                velocity?.recycle(); velocity = null
                tapCandidate = false
                panning = false
            }
        }
        return true
    }

    private fun handleTap(sx: Float, sy: Float) {
        val a = arrowAt((sx - tx) / zoom, (sy - ty) / zoom)
        if (a >= 0) trigger(a)
    }

    private fun trigger(a: Int) {
        val b = board ?: return
        val l = level ?: return
        val now = SystemClock.uptimeMillis()
        // An arrow that is still bouncing can be tapped again; it continues from where it is.
        val current = anims[a]?.let { offsetOf(a, it, now) } ?: 0f
        if (a == hintArrow) hintArrow = -1
        val arrow = l.arrows[a]
        val blocked = b.blocker(a)
        if (blocked == null) {
            b.remove(a)
            var ahead = 0
            var c = b.step(arrow.head, arrow.dir)
            while (c >= 0) { ahead++; c = b.step(c, arrow.dir) }
            anims[a] = Anim(true, now, 0f, 0f, from = current, edgeAt = arrow.length - 1 + ahead + 0.5f)
            rippleX = cx(arrow.head); rippleY = cy(arrow.head)
            haptic(HapticFeedbackConstants.KEYBOARD_TAP)
            sfx?.escape(1f - b.remaining.toFloat() / l.arrows.size)
        } else {
            val (blocker, dist) = blocked
            val travel = dist - 1 + 0.3f
            val forward = maxOf(80f, travel / 32f * 1000f)
            anims[a] = Anim(false, now, travel, forward, from = minOf(current, travel))
            flashes[blocker] = Flash(now + forward.toLong(), arrow.dir)
            bumps++
            haptic(HapticFeedbackConstants.VIRTUAL_KEY)
            sfx?.bump()
        }
        listener?.onProgress(b.remaining, l.arrows.size, bumps)
        invalidate()
    }

    private fun haptic(type: Int) {
        if (hapticsEnabled && demoLevels == null) performHapticFeedback(type)
    }

    /** Arrow under a world-space point, forgiving near-misses. */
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
        var best = -1
        var bestD = 0.85f * 0.85f
        for (j in iy - 1..iy + 1) for (i in ix - 1..ix + 1) {
            if (i !in 0 until l.w || j !in 0 until l.h) continue
            val o = b.occ[j * l.w + i]
            if (o < 0) continue
            val dx = fx - (i + 0.5f)
            val dy = fy - (j + 0.5f)
            val d = dx * dx + dy * dy
            if (d < bestD) { bestD = d; best = o }
        }
        return best
    }

    // ------------------------------------------------------------------ demo

    private val demoTick = object : Runnable {
        override fun run() {
            val next = demoLevels ?: return
            val b = board ?: return
            if (b.remaining == 0) {
                if (anims.isEmpty()) {
                    setLevel(next())
                    postDelayed(this, 1400)
                } else postDelayed(this, 300)
                return
            }
            val free = b.freeArrows().filter { anims[it] == null }
            if (free.isNotEmpty()) trigger(free[Random.nextInt(free.size)])
            postDelayed(this, 520)
        }
    }

    // --------------------------------------------------------------- drawing

    override fun onDraw(canvas: Canvas) {
        val l = level ?: return
        val b = board ?: return
        val now = SystemClock.uptimeMillis()
        var animating = stepCamera(now)

        canvas.save()
        canvas.translate(tx, ty)
        canvas.scale(zoom, zoom)

        // Introduction: arrows trace themselves from tail to head, centre first.
        val n = l.arrows.size
        val stagger = min(22f, 650f / max(1, n))
        val traceMs = 280f
        val introElapsed = (now - introStart).toFloat()
        val introActive = introElapsed < n * stagger + traceMs + 220f
        if (introActive) animating = true

        drawDots(canvas, l, now)
        if (solvedFired && now - solvedAt < 1400) animating = true

        // Advance slide animations.
        val offsets = HashMap<Int, Float>()
        val done = ArrayList<Int>()
        for ((a, anim) in anims) {
            val p = offsetOf(a, anim, now)
            if (p == null) done.add(a) else {
                offsets[a] = p
                if (anim.exit && !anim.sparked && p >= anim.edgeAt) {
                    anim.sparked = true
                    spawnSparks(l, a, anim.edgeAt, now)
                }
            }
        }
        done.forEach { anims.remove(it) }
        if (anims.isNotEmpty()) animating = true

        val lineW = cell * 0.17f

        // Hint: a soft breathing glow.
        if (hintArrow >= 0 && b.alive[hintArrow]) {
            val ht = (now - hintStart) / 1000f
            if (ht < 5f) {
                val pulse = 0.55f + 0.45f * sin(ht * 2 * PI.toFloat() * 0.9f)
                val arrow = l.arrows[hintArrow]
                buildSegment(arrow.cells, arrow.dir, 0f, arrow.length - 1f)
                for ((wMul, alpha) in GLOW_LAYERS) {
                    glowPaint.strokeWidth = cell * wMul
                    glowPaint.alpha = (alpha * pulse * 255).toInt()
                    canvas.drawPath(path, glowPaint)
                }
                animating = true
            } else hintArrow = -1
        }

        // Static arrows first, moving ones on top.
        for (pass in 0..1) {
            for (a in 0 until n) {
                val moving = anims.containsKey(a)
                if ((pass == 1) != moving) continue
                if (!b.alive[a] && !moving) continue
                var color = Color.WHITE
                var trace = 1f
                var headScale = 1f
                if (introActive) {
                    val t = introElapsed - a * stagger
                    trace = (t / traceMs).coerceIn(0f, 1f)
                    headScale = easeOutBack(((t - traceMs * 0.85f) / 170f).coerceIn(0f, 1f))
                    if (trace <= 0f) continue
                }
                canvas.save()
                flashes[a]?.let { f ->
                    val ft = (now - f.start) / 380f
                    if (ft >= 1f) flashes.remove(a)
                    else if (ft >= 0f) {
                        val shake = sin(ft * PI.toFloat() * 5) * (1 - ft) * cell * 0.09f
                        canvas.translate(Dir.DX[f.dir] * shake, Dir.DY[f.dir] * shake)
                        color = blend(Color.WHITE, Palette.BUMP, (1 - ft) * 0.9f)
                    }
                    animating = true
                }
                drawArrow(canvas, a, offsets[a] ?: 0f, color, lineW, trace, headScale,
                    halo = moving, trail = anims[a]?.exit == true)
                canvas.restore()
            }
        }

        if (drawSparks(canvas, now)) animating = true
        canvas.restore()

        if (b.remaining == 0 && anims.isEmpty() && !solvedFired) {
            solvedFired = true
            solvedAt = now
            animating = true
            sfx?.solved()
            postDelayed({ if (level === l) listener?.onSolved(bumps) }, 650)
        }
        if (animating || flashes.isNotEmpty()) postInvalidateOnAnimation()
    }

    /** Fling momentum and the reset-zoom animation. Returns true while moving. */
    private fun stepCamera(now: Long): Boolean {
        if (zoomAnimStart >= 0) {
            val t = ((now - zoomAnimStart) / 280f).coerceIn(0f, 1f)
            val e = easeInOut(t)
            zoom = zoomFrom[0] + (1f - zoomFrom[0]) * e
            tx = zoomFrom[1] * (1 - e)
            ty = zoomFrom[2] * (1 - e)
            if (t >= 1f) {
                zoomAnimStart = -1L
                zoom = 1f; tx = 0f; ty = 0f
            }
            clampPan()
            notifyZoom()
            return zoomAnimStart >= 0
        }
        if (abs(flingVx) > 20f || abs(flingVy) > 20f) {
            val dt = ((now - lastFrame) / 1000f).coerceIn(0f, 0.05f)
            lastFrame = now
            val bx = tx
            val by = ty
            tx += flingVx * dt
            ty += flingVy * dt
            clampPan()
            if (tx == bx) flingVx = 0f
            if (ty == by) flingVy = 0f
            val decay = exp(-5f * dt)
            flingVx *= decay
            flingVy *= decay
            return true
        }
        flingVx = 0f; flingVy = 0f
        return false
    }

    private fun drawDots(canvas: Canvas, l: Level, now: Long) {
        val centerX = ox + l.w * cell / 2f
        val centerY = oy + l.h * cell / 2f
        val maxR = hypot(l.w * cell / 2f, l.h * cell / 2f).coerceAtLeast(1f)
        val rippleT = if (solvedFired) (now - solvedAt) / 1000f else -1f
        val rippleR = rippleT * 16f * cell
        val rippleFade = (1f - rippleT / 1.3f).coerceIn(0f, 1f)
        for (c in l.mask.indices) {
            if (!l.mask[c]) continue
            val x = cx(c)
            val y = cy(c)
            val edge = hypot(x - centerX, y - centerY) / maxR
            var alpha = 0.16f - 0.08f * edge
            var r = cell * 0.055f
            if (rippleT >= 0f && rippleFade > 0f) {
                val d = (hypot(x - rippleX, y - rippleY) - rippleR) / (cell * 1.4f)
                val boost = exp(-d * d) * rippleFade
                alpha += 0.75f * boost
                r += cell * 0.05f * boost
            }
            dotPaint.alpha = (alpha.coerceIn(0f, 1f) * 255).toInt()
            canvas.drawCircle(x, y, r, dotPaint)
        }
    }

    private fun spawnSparks(l: Level, a: Int, at: Float, now: Long) {
        val arrow = l.arrows[a]
        pointAt(arrow.cells, arrow.dir, at)
        val base = atan2(Dir.DY[arrow.dir].toFloat(), Dir.DX[arrow.dir].toFloat())
        repeat(7) {
            val ang = base + (Random.nextFloat() - 0.5f) * 1.9f
            val speed = cell * (2.5f + Random.nextFloat() * 4f)
            sparks.add(Spark(pt[0], pt[1], cos(ang) * speed, sin(ang) * speed, now, cell * (0.04f + Random.nextFloat() * 0.04f)))
        }
    }

    private fun drawSparks(canvas: Canvas, now: Long): Boolean {
        if (sparks.isEmpty()) return false
        val it = sparks.iterator()
        while (it.hasNext()) {
            val s = it.next()
            val t = (now - s.start) / 1000f
            val life = 0.45f
            if (t >= life) { it.remove(); continue }
            val k = t / life
            val travel = t * (1 - k * 0.5f)
            sparkPaint.alpha = ((1 - k) * 230).toInt()
            canvas.drawCircle(s.x + s.vx * travel, s.y + s.vy * travel, s.size * (1 - k * 0.6f), sparkPaint)
        }
        return true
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

    private fun drawArrow(
        canvas: Canvas, a: Int, p: Float, color: Int, lineW: Float,
        trace: Float, headScale: Float, halo: Boolean, trail: Boolean,
    ) {
        val arrow = level!!.arrows[a]
        val len = arrow.length
        val end = p + (len - 1) * trace

        // Fading afterimage behind an escaping arrow.
        if (trail && p > 0.2f) {
            for (k in 1..3) {
                val s1 = p - 0.55f * (k - 1)
                val s0 = p - 0.55f * k
                if (s1 <= 0f) break
                buildSegment(arrow.cells, arrow.dir, max(0f, s0), s1)
                linePaint.color = color
                linePaint.alpha = (255 * 0.30f / (k * k)).toInt()
                linePaint.strokeWidth = lineW * (1f - 0.18f * k)
                canvas.drawPath(path, linePaint)
            }
        }

        buildSegment(arrow.cells, arrow.dir, p, end)
        if (halo) {
            linePaint.color = Color.BLACK
            linePaint.strokeWidth = lineW + cell * 0.14f
            canvas.drawPath(path, linePaint)
        }
        linePaint.color = color
        linePaint.strokeWidth = lineW
        canvas.drawPath(path, linePaint)

        if (headScale <= 0f) return
        pointAt(arrow.cells, arrow.dir, end)
        val ex = pt[0]
        val ey = pt[1]
        val dx = Dir.DX[arrow.dir].toFloat()
        val dy = Dir.DY[arrow.dir].toFloat()
        val tip = cell * 0.30f * headScale
        val back = cell * 0.12f * headScale
        val half = cell * 0.24f * headScale
        head.reset()
        head.moveTo(ex + dx * tip, ey + dy * tip)
        head.lineTo(ex - dx * back - dy * half, ey - dy * back + dx * half)
        head.lineTo(ex - dx * back + dy * half, ey - dy * back - dx * half)
        head.close()
        if (halo) {
            headPaint.color = Color.BLACK
            headPaint.strokeWidth = cell * 0.14f
            canvas.drawPath(head, headPaint)
        }
        headPaint.color = color
        headPaint.strokeWidth = cell * 0.03f
        canvas.drawPath(head, headPaint)
    }

    /** Builds the polyline of an arrow's path between offsets [s0] and [s1] (in cells). */
    private fun buildSegment(cells: IntArray, dir: Int, s0: Float, s1: Float) {
        val len = cells.size
        path.reset()
        pointAt(cells, dir, s0)
        path.moveTo(pt[0], pt[1])
        var i = floor(s0).toInt() + 1
        while (i < s1 && i <= len - 1) {
            pointAt(cells, dir, i.toFloat())
            path.lineTo(pt[0], pt[1])
            i++
        }
        pointAt(cells, dir, s1)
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

    private fun easeOut(t: Float) = 1 - (1 - t) * (1 - t)
    private fun easeInOut(t: Float) = if (t < 0.5f) 2 * t * t else 1 - (-2 * t + 2) * (-2 * t + 2) / 2
    private fun easeOutBack(t: Float): Float {
        if (t <= 0f) return 0f
        val c1 = 1.7f
        val c3 = c1 + 1
        val u = t - 1
        return 1 + c3 * u * u * u + c1 * u * u
    }

    private fun blend(a: Int, b: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        val r = (Color.red(a) + (Color.red(b) - Color.red(a)) * k).toInt()
        val g = (Color.green(a) + (Color.green(b) - Color.green(a)) * k).toInt()
        val bl = (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * k).toInt()
        return Color.rgb(r, g, bl)
    }

    private companion object {
        /** (stroke width in cells, alpha) for the layered hint glow. */
        val GLOW_LAYERS = listOf(1.0f to 0.05f, 0.72f to 0.08f, 0.48f to 0.14f, 0.32f to 0.22f)
    }
}
