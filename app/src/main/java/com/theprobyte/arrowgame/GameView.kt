package com.theprobyte.arrowgame

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Picture
import android.graphics.RectF
import android.graphics.RenderNode
import android.os.Build
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import com.theprobyte.arrowgame.game.Board
import com.theprobyte.arrowgame.game.Dir
import com.theprobyte.arrowgame.game.Level
import com.theprobyte.arrowgame.render.ArrowShape
import com.theprobyte.arrowgame.render.Camera
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Draws and plays a board.
 *
 * Everything on the board lives in "world" pixels (the board fitted to the view);
 * [Camera] maps world to screen. Idle arrows and dots are recorded once into a static
 * layer and replayed each frame; only arrows that are moving, pressed or flashing are
 * drawn live. The draw loop does not allocate.
 */
class GameView(context: Context) : View(context) {

    interface Listener {
        fun onProgress(remaining: Int, total: Int, bumps: Int)
        fun onSolved(bumps: Int)
        fun onZoomChanged(zoomed: Boolean) {}
    }

    var listener: Listener? = null
    var sfx: Sfx? = null
    var haptics: Haptics? = null
    /** In-app "Reduce motion"; the system animator setting is honoured as well. */
    var reduceMotion = false

    /** Background demo for the menu: ignores touch and plays itself. */
    var demoLevels: (() -> Level)? = null
        set(v) {
            field = v
            removeCallbacks(demoTick)
            if (v != null) {
                setLevel(v())
                postDelayed(demoTick, 1400)
            }
        }

    // ------------------------------------------------------------------ state

    private var level: Level? = null
    private var board: Board? = null
    private var n = 0
    private var bumps = 0
    private var solvedFired = false
    private var solvedAt = 0L
    private var rippleX = 0f
    private var rippleY = 0f

    private var shapes = arrayOfNulls<ArrowShape>(0)
    private var bodyPaths = arrayOfNulls<Path>(0)
    private var headPaths = arrayOfNulls<Path>(0)

    // Per-arrow animation state (flat arrays: no per-frame allocation).
    private var kind = IntArray(0)          // 0 idle, 1 exiting, 2 bumping
    private var animStart = LongArray(0)
    private var animFrom = FloatArray(0)    // px offset at animation start
    private var bumpDist = FloatArray(0)    // px
    private var bumpTf = FloatArray(0)      // s, time to impact
    private var exitEdge = FloatArray(0)    // px along the path where the head leaves the board
    private var ringDone = BooleanArray(0)
    private var flashStart = LongArray(0)
    private var flashDir = IntArray(0)
    private var introDelay = FloatArray(0)
    private var introEnd = 0f

    private var introStart = 0L
    private var morphStart = -1L
    private val morphFrom = RectF()

    private var hintArrow = -1
    private var hintStart = 0L
    private var previewArrow = -1
    private var previewBlocker = -1
    private var previewDist = 0f
    private var previewStart = 0L
    private var previewEnd = -1L
    private var pressArrow = -1
    private var pressDown = 0L
    private var pressUp = -1L

    // Particles: sparks (kind 0) and rings (kind 1), fixed pool.
    private val pCap = 48
    private val pX = FloatArray(pCap)
    private val pY = FloatArray(pCap)
    private val pVx = FloatArray(pCap)
    private val pVy = FloatArray(pCap)
    private val pStart = LongArray(pCap)
    private val pSize = FloatArray(pCap)
    private val pKind = IntArray(pCap)
    private val pAlive = BooleanArray(pCap)
    private var pNext = 0

    // Layout ("world" pixels at zoom 1)
    private var cell = 0f
    private var ox = 0f
    private var oy = 0f
    private val density = resources.displayMetrics.density
    private val pad = 14 * density
    private val camera = Camera()
    private var zoomedNotified = false
    private var lastFrame = 0L

    // Static layer
    private var staticVersion = 0
    private var recordedVersion = -1
    private var recordedOpt = -1f
    private var recordedHw = false
    private var lastRecordAt = 0L
    private var lastFrameZoom = 1f
    private val picture = Picture()
    private var node: RenderNode? = null

    // Gestures
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var tapCandidate = false
    private var panning = false
    private var dragStarted = false
    private var pinched = false
    private var velocity: VelocityTracker? = null
    private var lastEmptyTap = 0L
    private var lastEmptyX = 0f
    private var lastEmptyY = 0f
    private var highRate = false

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(d: ScaleGestureDetector): Boolean {
            tapCandidate = false
            panning = false
            pinched = true
            removeCallbacks(longPress)
            cancelPress()
            camera.beginPinch(d.focusX, d.focusY)
            return true
        }

        override fun onScale(d: ScaleGestureDetector): Boolean {
            camera.pinchBy(d.scaleFactor, d.focusX, d.focusY)
            notifyZoom()
            invalidate()
            return true
        }

        override fun onScaleEnd(d: ScaleGestureDetector) {
            camera.endPinch()
            dragStarted = false
            lastFrame = SystemClock.uptimeMillis()
            invalidate()
        }
    })

    // Paints and scratch objects (reused every frame)
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val headPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL_AND_STROKE; strokeJoin = Paint.Join.ROUND
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val fxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()
    private val head = Path()
    private val pt = FloatArray(4)
    private val pt2 = FloatArray(4)

    // ------------------------------------------------------------- level setup

    /**
     * Shows a level. [morphFromScreen], if given, is a rectangle in this view's
     * coordinates (e.g. the previous board or a level tile) the dots glide out of.
     */
    fun setLevel(l: Level, morphFromScreen: RectF? = null) {
        level = l
        board = Board(l)
        n = l.arrows.size
        kind = IntArray(n); animStart = LongArray(n); animFrom = FloatArray(n)
        bumpDist = FloatArray(n); bumpTf = FloatArray(n); exitEdge = FloatArray(n)
        ringDone = BooleanArray(n); flashStart = LongArray(n) { -1L }; flashDir = IntArray(n)
        introDelay = FloatArray(n)
        shapes = arrayOfNulls(0)
        hintArrow = -1; previewArrow = -1; pressArrow = -1
        pAlive.fill(false)
        bumps = 0
        solvedFired = false
        val now = SystemClock.uptimeMillis()
        introStart = now
        if (morphFromScreen != null && !reduced()) {
            morphFrom.set(morphFromScreen); morphStart = now
        } else morphStart = -1L
        layoutBoard()
        sfx?.levelStarted(l.seed, n)
        invalidate()
        listener?.onProgress(n, n, 0)
    }

    fun restart() {
        val l = level ?: return
        setLevel(l, boardRectOnScreen(RectF()))
    }

    /** Where the board currently is, in this view's coordinates (for transitions). */
    fun boardRectOnScreen(out: RectF): RectF {
        val l = level
        if (l == null || cell == 0f) return out.apply { set(0f, 0f, width.toFloat(), height.toFloat()) }
        val z = camera.zoom
        out.set(ox * z + camera.tx, oy * z + camera.ty, (ox + l.w * cell) * z + camera.tx, (oy + l.h * cell) * z + camera.ty)
        return out
    }

    /** Shows a travelling light along one arrow that can escape right now. */
    fun showHint() {
        val b = board ?: return
        if (shapes.size != n) return
        if (!(hintArrow >= 0 && b.canExit(hintArrow) && kind[hintArrow] == 0)) {
            var pick = -1
            var seen = 0
            for (a in 0 until n) if (b.alive[a] && kind[a] == 0 && b.blocker(a) == null) {
                seen++
                if (Random.nextInt(seen) == 0) pick = a
            }
            if (pick < 0) return
            hintArrow = pick
        }
        hintStart = SystemClock.uptimeMillis()
        sfx?.hint(panOf(shapes[hintArrow]!!.headX))
        invalidate()
    }

    fun resetZoom() {
        camera.reset()
        lastFrame = SystemClock.uptimeMillis()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = layoutBoard()

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        removeCallbacks(demoTick)
        removeCallbacks(longPress)
    }

    private fun layoutBoard() {
        val l = level ?: return
        if (width == 0 || height == 0) return
        cell = min((width - 2 * pad) / l.w, (height - 2 * pad) / l.h)
        cell = min(cell, 72 * density)
        ox = (width - cell * l.w) / 2f
        oy = (height - cell * l.h) / 2f
        // Zoom until a cell is ~110dp: deep enough to tap comfortably on the biggest boards.
        val maxZ = max(2f, min(14f, 110 * density / cell))
        camera.layout(width.toFloat(), height.toFloat(), ox, oy, cell * l.w, cell * l.h, pad, maxZ)

        // Geometry: rounded centre lines and cached full-body paths.
        val newShapes = arrayOfNulls<ArrowShape>(n)
        bodyPaths = arrayOfNulls(n)
        headPaths = arrayOfNulls(n)
        val boardCx = ox + l.w * cell / 2f
        val boardCy = oy + l.h * cell / 2f
        val maxR = hypot(l.w * cell / 2f, l.h * cell / 2f)
        var latest = 0f
        for (a in 0 until n) {
            val arrow = l.arrows[a]
            val xs = FloatArray(arrow.length) { cx(arrow.cells[it]) }
            val ys = FloatArray(arrow.length) { cy(arrow.cells[it]) }
            val s = ArrowShape(xs, ys, cell * 0.32f, Dir.DX[arrow.dir].toFloat(), Dir.DY[arrow.dir].toFloat())
            newShapes[a] = s
            bodyPaths[a] = Path().also { s.appendTo(it, 0f, s.length, pt) }
            headPaths[a] = Path()
            // Intro wave from the centre outwards.
            val mid = arrow.cells[arrow.length / 2]
            val d = hypot(cx(mid) - boardCx, cy(mid) - boardCy) / max(1f, maxR)
            introDelay[a] = 140f + d * 430f + (a % 5) * 9f + if (morphStart >= 0) 220f else 0f
            latest = max(latest, introDelay[a])
        }
        shapes = newShapes
        introEnd = latest + 340f + 240f
        staticVersion++
        notifyZoom()
    }

    private fun cx(c: Int) = ox + (c % level!!.w + 0.5f) * cell
    private fun cy(c: Int) = oy + (c / level!!.w + 0.5f) * cell

    private fun reduced() = reduceMotion || !ValueAnimator.areAnimatorsEnabled()

    // ------------------------------------------------------------ test hooks

    internal val boardForTest: Board? get() = board
    internal val zoomForTest: Float get() = camera.zoom
    internal val maxZoomForTest: Float get() = camera.maxZoom
    internal fun cellCenterForTest(c: Int) = (cx(c) * camera.zoom + camera.tx) to (cy(c) * camera.zoom + camera.ty)
    internal fun zoomForTest(z: Float, focusX: Float, focusY: Float) {
        camera.zoomAroundNow(z, focusX, focusY); notifyZoom(); invalidate()
    }

    private fun notifyZoom() {
        val zoomed = camera.zoom > 1.01f
        if (zoomed != zoomedNotified) {
            zoomedNotified = zoomed
            listener?.onZoomChanged(zoomed)
        }
    }

    // ---------------------------------------------------------------- touch

    private val longPress = Runnable {
        val a = pressArrow
        val b = board
        if (!tapCandidate || a < 0 || b == null || !b.alive[a]) return@Runnable
        tapCandidate = false
        previewArrow = a
        val blocked = b.blocker(a)
        previewBlocker = blocked?.first ?: -1
        previewDist = blocked?.second?.toFloat() ?: -1f
        previewStart = SystemClock.uptimeMillis()
        previewEnd = -1L
        haptics?.preview(this)
        invalidate()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (demoLevels != null || shapes.size != n) return false
        scaleDetector.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; lastX = e.x; lastY = e.y
                tapCandidate = true
                panning = false
                pinched = false
                dragStarted = false
                velocity?.recycle()
                velocity = VelocityTracker.obtain().also { it.addMovement(e) }
                val a = arrowAtScreen(e.x, e.y)
                if (a >= 0 && kind[a] != 1) {
                    pressArrow = a; pressDown = SystemClock.uptimeMillis(); pressUp = -1L
                    staticVersion++
                    postDelayed(longPress, 380)
                }
                if (camera.isMoving) { camera.beginDrag(); dragStarted = true }
                invalidate()
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                tapCandidate = false
                panning = false
                removeCallbacks(longPress)
            }
            MotionEvent.ACTION_MOVE -> {
                velocity?.addMovement(e)
                if (e.pointerCount == 1 && !scaleDetector.isInProgress) {
                    if (!panning && hypot(e.x - downX, e.y - downY) > touchSlop) {
                        panning = true
                        tapCandidate = false
                        removeCallbacks(longPress)
                        if (previewArrow < 0) cancelPress()
                    }
                    if (panning && previewArrow < 0) {
                        if (!dragStarted) { camera.beginDrag(); dragStarted = true }
                        camera.dragBy(e.x - lastX, e.y - lastY)
                        notifyZoom()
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
                removeCallbacks(longPress)
                val now = SystemClock.uptimeMillis()
                if (previewArrow >= 0 && previewEnd < 0) previewEnd = now
                if (tapCandidate) {
                    val a = arrowAtScreen(downX, downY)
                    if (a >= 0) trigger(a) else emptyTap(e.x, e.y, now)
                } else if (panning && !pinched && previewArrow < 0) {
                    val v = velocity
                    v?.computeCurrentVelocity(1000)
                    val vx = v?.xVelocity ?: 0f
                    val vy = v?.yVelocity ?: 0f
                    if (hypot(vx, vy) > 150f && camera.zoom > 1.01f) camera.fling(vx, vy) else camera.release()
                }
                cancelPress()
                velocity?.recycle(); velocity = null
                tapCandidate = false
                panning = false
                lastFrame = now
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPress)
                if (previewArrow >= 0 && previewEnd < 0) previewEnd = SystemClock.uptimeMillis()
                cancelPress()
                velocity?.recycle(); velocity = null
                tapCandidate = false
                panning = false
                camera.release()
                invalidate()
            }
        }
        return true
    }

    private fun cancelPress() {
        if (pressArrow >= 0 && pressUp < 0) pressUp = SystemClock.uptimeMillis()
    }

    /** Double-tap on empty space zooms in around that point, or back out. */
    private fun emptyTap(x: Float, y: Float, now: Long) {
        if (now - lastEmptyTap < 320 && hypot(x - lastEmptyX, y - lastEmptyY) < 36 * density) {
            lastEmptyTap = 0L
            if (camera.zoom > 1.05f) camera.reset() else camera.settleTo(min(camera.maxZoom, 2.6f), x, y)
        } else {
            lastEmptyTap = now; lastEmptyX = x; lastEmptyY = y
        }
    }

    private fun trigger(a: Int) {
        val b = board ?: return
        val l = level ?: return
        if (!b.alive[a] || shapes.size != n) return
        val now = SystemClock.uptimeMillis()
        val shape = shapes[a]!!
        // A bouncing arrow can be tapped again; it continues from where it is.
        val current = if (kind[a] == 2) bumpOffset(a, now) else 0f
        if (a == hintArrow) hintArrow = -1
        if (a == pressArrow) pressArrow = -1
        val arrow = l.arrows[a]
        val blocked = b.blocker(a)
        if (blocked == null) {
            b.remove(a)
            var ahead = 0
            var c = b.step(arrow.head, arrow.dir)
            while (c >= 0) { ahead++; c = b.step(c, arrow.dir) }
            kind[a] = 1; animStart[a] = now; animFrom[a] = current
            flashStart[a] = -1L
            exitEdge[a] = shape.length + (ahead + 0.5f) * cell
            ringDone[a] = false
            rippleX = shape.headX; rippleY = shape.headY
            haptics?.escape(this)
            sfx?.escape(panOf(shape.headX), 1f - (shape.headY - oy) / (l.h * cell), arrow.dir, arrow.length)
        } else {
            val (blocker, dist) = blocked
            val travel = (dist - 1 + 0.32f) * cell
            kind[a] = 2; animStart[a] = now; animFrom[a] = min(current, travel)
            bumpDist[a] = travel
            val tf = if (reduced()) 0.12f else max(0.075f, (travel - animFrom[a]) / (26f * cell))
            bumpTf[a] = tf
            flashStart[blocker] = now + (tf * 1000).toLong()
            flashDir[blocker] = arrow.dir
            bumps++
            val pan = panOf(shape.headX)
            val travelled = dist - 1f
            postDelayed({
                haptics?.impact(this)
                sfx?.bump(pan, travelled)
            }, (tf * 1000).toLong())
        }
        staticVersion++
        listener?.onProgress(b.remaining, n, bumps)
        invalidate()
    }

    private fun panOf(worldX: Float): Float {
        val sx = worldX * camera.zoom + camera.tx
        return ((sx / max(1, width)) * 2f - 1f).coerceIn(-1f, 1f)
    }

    private fun arrowAtScreen(sx: Float, sy: Float) =
        arrowAt((sx - camera.tx) / camera.zoom, (sy - camera.ty) / camera.zoom)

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
                if (allSettled()) {
                    setLevel(next(), boardRectOnScreen(RectF()))
                    postDelayed(this, 1600)
                } else postDelayed(this, 300)
                return
            }
            var pick = -1
            var seen = 0
            for (a in 0 until n) if (b.alive[a] && kind[a] == 0 && b.blocker(a) == null) {
                seen++
                if (Random.nextInt(seen) == 0) pick = a
            }
            if (pick >= 0) trigger(pick)
            postDelayed(this, 560)
        }
    }

    private fun allSettled(): Boolean {
        for (a in 0 until n) if (kind[a] != 0) return false
        return true
    }

    // --------------------------------------------------------------- timing

    /** Frame time from the Choreographer (via drawingTime) when available. */
    private fun frameNow(): Long {
        val up = SystemClock.uptimeMillis()
        val dt = drawingTime
        return if (dt in (up - 100)..up) dt else up
    }

    // -------------------------------------------------------------- animation

    private fun exitOffset(a: Int, now: Long): Float {
        val t = max(0f, (now - animStart[a]) / 1000f)
        if (reduced()) return animFrom[a] + 16f * cell * t
        val ant = 0.045f
        val pull = 0.09f * cell * if (t < ant) easeOut(t / ant) else max(0f, 1f - (t - ant) / 0.06f)
        val tt = max(0f, t - ant)
        return animFrom[a] - pull + (7f * tt + 0.5f * 110f * tt * tt) * cell
    }

    private fun exitSpeed(a: Int, now: Long): Float {
        val tt = max(0f, (now - animStart[a]) / 1000f - 0.045f)
        return (7f + 110f * tt) * cell
    }

    private fun bumpOffset(a: Int, now: Long): Float {
        val t = max(0f, (now - animStart[a]) / 1000f)
        val tf = bumpTf[a]
        val d = bumpDist[a]
        if (t < tf) {
            val k = t / tf
            return animFrom[a] + (d - animFrom[a]) * (if (reduced()) easeInOut(k) else k * k)
        }
        val t2 = t - tf - 0.025f
        if (t2 <= 0f) return d
        if (reduced()) return d * (1f - easeInOut(min(1f, t2 / 0.18f)))
        // Under-damped spring back to rest: a small, calm overshoot.
        val w = 16f
        val z = 0.72f
        val wd = w * sqrt(1 - z * z)
        val x = exp(-z * w * t2) * (cos(wd * t2) + (z * w / wd) * sin(wd * t2))
        return d * x
    }

    private fun bumpDone(a: Int, now: Long): Boolean {
        val t = (now - animStart[a]) / 1000f
        return t > bumpTf[a] + if (reduced()) 0.22f else 0.6f
    }

    /** Arrowhead squash at impact, decaying. */
    private fun squash(a: Int, now: Long): Float {
        if (reduced() || kind[a] != 2) return 0f
        val t2 = (now - animStart[a]) / 1000f - bumpTf[a]
        if (t2 < 0f) return 0f
        return 0.2f * exp(-t2 / 0.06f) * cos(2f * PI.toFloat() * t2 / 0.18f)
    }

    private fun spawn(kindOf: Int, x: Float, y: Float, vx: Float, vy: Float, size: Float, now: Long) {
        val i = pNext
        pNext = (pNext + 1) % pCap
        pKind[i] = kindOf; pX[i] = x; pY[i] = y; pVx[i] = vx; pVy[i] = vy; pSize[i] = size
        pStart[i] = now; pAlive[i] = true
    }

    // --------------------------------------------------------------- drawing

    override fun onDraw(canvas: Canvas) {
        val l = level ?: return
        val b = board ?: return
        if (shapes.size != n) return
        val now = frameNow()
        val dtSec = if (lastFrame == 0L) 0.016f else ((now - lastFrame) / 1000f)
        lastFrame = now
        var animating = camera.step(dtSec)
        notifyZoom()
        val reduce = reduced()

        val zoom = camera.zoom
        // Optical sizing: on screen, lines thicken only gently as you zoom in.
        val opt = zoom.pow(-0.6f)
        val headOpt = zoom.pow(-0.45f)
        val lineW = cell * 0.17f * opt

        val introT = (now - introStart).toFloat()
        val introActive = introT < introEnd
        val morphActive = morphStart >= 0 && now - morphStart < 520
        val rippleT = if (solvedFired) (now - solvedAt) / 1000f else -1f
        val rippleActive = rippleT in 0f..1.4f
        if (introActive || morphActive || rippleActive) animating = true

        // Finish animations that are over (before deciding what is static).
        for (a in 0 until n) {
            when (kind[a]) {
                1 -> if (exitOffset(a, now) > exitEdge[a] + 2.2f * cell) { kind[a] = 0; staticVersion++ }
                2 -> if (bumpDone(a, now)) { kind[a] = 0; staticVersion++ }
            }
            if (flashStart[a] >= 0 && now - flashStart[a] > 460) { flashStart[a] = -1L; staticVersion++ }
        }
        val pressAmt = pressAmount(now)
        if (pressArrow >= 0 && pressUp >= 0 && pressAmt <= 0f) { pressArrow = -1; staticVersion++ }

        canvas.save()
        canvas.translate(camera.tx, camera.ty)
        canvas.scale(zoom, zoom)

        // Breath on clear: the board swells by ~1% once.
        if (rippleActive && !reduce && rippleT < 0.9f) {
            val s = 1f + 0.012f * sin(PI.toFloat() * rippleT / 0.9f)
            canvas.scale(s, s, ox + l.w * cell / 2f, oy + l.h * cell / 2f)
        }

        // ---- static layer (dots + idle arrows)
        // Small boards redraw live while zooming (line weights follow the zoom smoothly);
        // big boards reuse the cached layer and re-record it a few times a second.
        val zooming = abs(zoom - lastFrameZoom) > 1e-5f
        val direct = introActive || morphActive || rippleActive || (zooming && n <= 180)
        lastFrameZoom = zoom
        if (direct) {
            drawStatic(canvas, l, b, now, lineW, headOpt, introT, rippleT, intro = introActive, live = true)
        } else {
            val hw = canvas.isHardwareAccelerated
            val contentStale = recordedVersion != staticVersion || recordedHw != hw
            if (contentStale || (recordedOpt != opt && (!zooming || now - lastRecordAt > 120))) {
                record(l, b, now, lineW, headOpt, opt, hw)
                lastRecordAt = now
            }
            drawRecorded(canvas)
            // Drew a layer recorded at a slightly different zoom: come back to refresh it.
            if (recordedOpt != opt) animating = true
        }

        // ---- long-press preview: escape guide and the first blocker
        val pv = previewAmount(now)
        if (previewArrow >= 0) {
            if (pv <= 0f && previewEnd >= 0) previewArrow = -1
            else {
                animating = true
                val s = shapes[previewArrow]!!
                val reach = if (previewDist > 0f) s.length + (previewDist - 0.5f) * cell else farEdge(previewArrow)
                drawGuide(canvas, s, s.length + 0.5f * cell, reach, pv * 0.55f, lineW)
                if (previewBlocker >= 0 && b.alive[previewBlocker] && kind[previewBlocker] == 0) {
                    val bs = shapes[previewBlocker]!!
                    path.rewind(); bs.appendTo(path, 0f, bs.length, pt)
                    fxPaint.color = Palette.BUMP
                    fxPaint.alpha = (pv * 90).toInt()
                    fxPaint.strokeWidth = lineW * 3.2f
                    canvas.drawPath(path, fxPaint)
                    drawArrowLive(canvas, previewBlocker, 0f, 1f, 1f, Color.WHITE, 255, lineW, headOpt, 0f)
                }
            }
        }

        // ---- live arrows: pressed, flashing, bumping, then exiting on top
        for (pass in 0..1) {
            for (a in 0 until n) {
                val k = kind[a]
                val flashing = flashStart[a] >= 0 && k != 1
                val pressed = a == pressArrow
                if (pass == 0 && !(k == 2 || (k == 0 && b.alive[a] && (flashing || pressed)))) continue
                if (pass == 1 && k != 1) continue
                animating = true
                canvas.save()
                var color = Color.WHITE
                if (flashing) {
                    val ft = (now - flashStart[a]) / 460f
                    if (ft >= 0f) {
                        val wob = if (reduce) 0f else 0.11f * cell * exp(-ft * 4.6f) * sin(2f * PI.toFloat() * ft * 3.3f)
                        canvas.translate(Dir.DX[flashDir[a]] * wob, Dir.DY[flashDir[a]] * wob)
                        val red = (1f - ft).coerceIn(0f, 1f)
                        color = blend(Color.WHITE, Palette.BUMP, red * 0.9f)
                        // soft red halo
                        val s = shapes[a]!!
                        path.rewind(); s.appendTo(path, 0f, s.length, pt)
                        fxPaint.color = Palette.BUMP
                        fxPaint.alpha = (red * 70).toInt()
                        fxPaint.strokeWidth = lineW * 3f
                        canvas.drawPath(path, fxPaint)
                    }
                }
                if (pressed && pressAmt > 0f) {
                    val s = shapes[a]!!
                    path.rewind(); s.appendTo(path, 0f, s.length, pt)
                    fxPaint.color = Color.WHITE
                    fxPaint.alpha = (pressAmt * 34).toInt()
                    fxPaint.strokeWidth = lineW * 2.8f
                    canvas.drawPath(path, fxPaint)
                }
                when (k) {
                    1 -> drawExiting(canvas, a, now, lineW, headOpt, reduce)
                    2 -> drawArrowLive(canvas, a, bumpOffset(a, now), 1f, 1f, color, 255, lineW, headOpt, squash(a, now))
                    else -> drawArrowLive(canvas, a, 0f, 1f, 1f, color, 255, lineW * (1f + 0.14f * pressAmt), headOpt, 0f)
                }
                canvas.restore()
            }
        }

        // ---- hint: a travelling light, then a dotted guide along the escape line
        if (hintArrow >= 0 && b.alive[hintArrow] && kind[hintArrow] == 0) {
            val ht = (now - hintStart) / 1000f
            if (ht < 3.4f) {
                drawHint(canvas, hintArrow, ht, lineW, reduce)
                animating = true
            } else hintArrow = -1
        }

        if (drawParticles(canvas, now, lineW)) animating = true
        canvas.restore()

        if (b.remaining == 0 && allSettled() && !solvedFired) {
            solvedFired = true
            solvedAt = now
            animating = true
            if (demoLevels == null) {
                haptics?.clear(this)
                sfx?.solved(bumps == 0)
            }
            postDelayed({ if (level === l) listener?.onSolved(bumps) }, 700)
        }
        if (animating || flashActive() || camera.isMoving) {
            requestHighRate(true)
            postInvalidateOnAnimation()
        } else requestHighRate(false)
    }

    private fun flashActive(): Boolean {
        for (a in 0 until n) if (flashStart[a] >= 0) return true
        return false
    }

    private fun requestHighRate(on: Boolean) {
        if (on == highRate) return
        highRate = on
        if (Build.VERSION.SDK_INT >= 35) {
            setRequestedFrameRate(if (on) View.REQUESTED_FRAME_RATE_CATEGORY_HIGH else View.REQUESTED_FRAME_RATE_CATEGORY_NO_PREFERENCE)
        }
    }

    private fun pressAmount(now: Long): Float {
        if (pressArrow < 0) return 0f
        val inAmt = ((now - pressDown) / 70f).coerceIn(0f, 1f)
        if (pressUp < 0) return inAmt
        val held = ((pressUp - pressDown) / 70f).coerceIn(0f, 1f)
        return held * (1f - ((now - pressUp) / 140f).coerceIn(0f, 1f))
    }

    private fun previewAmount(now: Long): Float {
        if (previewArrow < 0) return 0f
        val inAmt = ((now - previewStart) / 150f).coerceIn(0f, 1f)
        return if (previewEnd < 0) inAmt else inAmt * (1f - ((now - previewEnd) / 200f).coerceIn(0f, 1f))
    }

    /** Arc length (from tail) at which an arrow's straight escape line reaches the board edge. */
    private fun farEdge(a: Int): Float {
        val b = board!!
        val arrow = level!!.arrows[a]
        var ahead = 0
        var c = b.step(arrow.head, arrow.dir)
        while (c >= 0) { ahead++; c = b.step(c, arrow.dir) }
        return shapes[a]!!.length + (ahead + 0.5f) * cell
    }

    // ---- static layer

    private fun record(l: Level, b: Board, now: Long, lineW: Float, headOpt: Float, opt: Float, hw: Boolean) {
        recordedVersion = staticVersion
        recordedOpt = opt
        recordedHw = hw
        if (hw && Build.VERSION.SDK_INT >= 29) {
            val rn = node ?: RenderNode("arrows-static").also { node = it }
            rn.setPosition(0, 0, width, height)
            rn.clipToBounds = false
            val c = rn.beginRecording()
            drawStatic(c, l, b, now, lineW, headOpt, 0f, -1f, intro = false, live = false)
            rn.endRecording()
        } else {
            val c = picture.beginRecording(width, height)
            drawStatic(c, l, b, now, lineW, headOpt, 0f, -1f, intro = false, live = false)
            picture.endRecording()
        }
    }

    private fun drawRecorded(canvas: Canvas) {
        val rn = node
        if (recordedHw && Build.VERSION.SDK_INT >= 29 && rn != null) canvas.drawRenderNode(rn)
        else canvas.drawPicture(picture)
    }

    /** Dots and every idle arrow. [live] = drawn directly this frame (intro, ripple, morph, zooming). */
    private fun drawStatic(
        c: Canvas, l: Level, b: Board, now: Long, lineW: Float, headOpt: Float,
        introT: Float, rippleT: Float, intro: Boolean, live: Boolean,
    ) {
        drawDots(c, l, now, introT, rippleT, live)
        val reduce = reduced()
        for (a in 0 until n) {
            if (!b.alive[a] || kind[a] != 0 || flashStart[a] >= 0 || a == pressArrow) continue
            if (intro) {
                val t = introT - introDelay[a]
                if (reduce) {
                    val alpha = (t / 260f).coerceIn(0f, 1f)
                    if (alpha <= 0f) continue
                    drawArrowLive(c, a, 0f, 1f, 1f, Color.WHITE, (alpha * 255).toInt(), lineW, headOpt, 0f)
                } else {
                    val trace = easeOutCubic((t / 340f).coerceIn(0f, 1f))
                    if (trace <= 0f) continue
                    val pop = easeOutBack(((t - 340f * 0.8f) / 240f).coerceIn(0f, 1f))
                    drawArrowLive(c, a, 0f, trace, pop, Color.WHITE, 255, lineW, headOpt, 0f)
                }
                continue
            }
            linePaint.color = Color.WHITE
            linePaint.alpha = 255
            linePaint.strokeWidth = lineW
            c.drawPath(bodyPaths[a]!!, linePaint)
            val hp = headPaths[a]!!
            hp.rewind()
            val s = shapes[a]!!
            buildHead(hp, s.headX, s.headY, s.dx, s.dy, headOpt, 0f)
            headPaint.color = Color.WHITE
            headPaint.alpha = 255
            headPaint.strokeWidth = cell * 0.035f * headOpt
            c.drawPath(hp, headPaint)
        }
    }

    private fun drawDots(c: Canvas, l: Level, now: Long, introT: Float, rippleT: Float, live: Boolean) {
        val centerX = ox + l.w * cell / 2f
        val centerY = oy + l.h * cell / 2f
        val maxR = max(1f, hypot(l.w * cell / 2f, l.h * cell / 2f))
        // The ripple crosses even the biggest board in about a second.
        val rippleR = rippleT * max(15f, max(l.w, l.h) * 1.1f) * cell
        val rippleFade = (1f - rippleT / 1.3f).coerceIn(0f, 1f)
        val baseR = cell * 0.055f * camera.zoom.pow(-0.5f)
        val morphK = if (live && morphStart >= 0) easeInOutCubic(((now - morphStart) / 520f).coerceIn(0f, 1f)) else 1f
        val reduce = reduced()
        for (cIdx in l.mask.indices) {
            if (!l.mask[cIdx]) continue
            var x = cx(cIdx)
            var y = cy(cIdx)
            val edge = hypot(x - centerX, y - centerY) / maxR
            var alpha = 0.16f - 0.08f * edge
            var r = baseR
            if (live) {
                if (introT < 600f && !reduce && morphStart < 0) {
                    alpha *= ((introT - edge * 260f) / 220f).coerceIn(0f, 1f)
                }
                if (morphK < 1f) {
                    val u = (x - ox) / (l.w * cell)
                    val v = (y - oy) / (l.h * cell)
                    // morphFrom is in view space; a new level starts at zoom 1, where view == world.
                    val fx = morphFrom.left + u * morphFrom.width()
                    val fy = morphFrom.top + v * morphFrom.height()
                    x = fx + (x - fx) * morphK
                    y = fy + (y - fy) * morphK
                }
                if (rippleT >= 0f && rippleFade > 0f) {
                    val d = (hypot(x - rippleX, y - rippleY) - rippleR) / (cell * 1.4f)
                    val boost = exp(-d * d) * rippleFade
                    alpha += 0.75f * boost
                    r += cell * 0.05f * boost
                }
            }
            dotPaint.alpha = (alpha.coerceIn(0f, 1f) * 255).toInt()
            c.drawCircle(x, y, r, dotPaint)
        }
    }

    // ---- arrows

    /**
     * Draws an arrow slid forward by [p] px, showing the first [trace] fraction of its
     * body (intro), with the head scaled by [pop] and squashed by [sq].
     */
    private fun drawArrowLive(
        c: Canvas, a: Int, p: Float, trace: Float, pop: Float, color: Int, alpha: Int,
        lineW: Float, headOpt: Float, sq: Float,
    ) {
        val s = shapes[a]!!
        val end = p + s.length * trace
        path.rewind()
        s.appendTo(path, p, end, pt)
        linePaint.color = color
        linePaint.alpha = alpha
        linePaint.strokeWidth = lineW
        c.drawPath(path, linePaint)
        if (pop <= 0f) return
        s.sample(end, pt2)
        head.rewind()
        buildHead(head, pt2[0], pt2[1], pt2[2], pt2[3], headOpt * pop, sq)
        headPaint.color = color
        headPaint.alpha = alpha
        headPaint.strokeWidth = cell * 0.035f * headOpt
        c.drawPath(head, headPaint)
    }

    /** A sleek chevron head with a slightly concave back, tip on the line's centre. */
    private fun buildHead(p: Path, x: Float, y: Float, dx: Float, dy: Float, scale: Float, sq: Float) {
        val along = scale * (1f - sq)
        val across = scale * (1f + sq * 0.5f)
        val tip = cell * 0.31f * along
        val back = cell * 0.13f * along
        val notch = cell * 0.04f * along
        val half = cell * 0.25f * across
        p.moveTo(x + dx * tip, y + dy * tip)
        p.lineTo(x - dx * back - dy * half, y - dy * back + dx * half)
        p.lineTo(x - dx * notch, y - dy * notch)
        p.lineTo(x - dx * back + dy * half, y - dy * back - dx * half)
        p.close()
    }

    /** An escaping arrow: streak trail, fade past the board edge, ring where it crossed. */
    private fun drawExiting(c: Canvas, a: Int, now: Long, lineW: Float, headOpt: Float, reduce: Boolean) {
        val s = shapes[a]!!
        val p = exitOffset(a, now)
        val end = p + s.length
        val edge = exitEdge[a]
        val fade = 2f * cell

        // ring + a few sparks where the head crosses the edge
        if (!ringDone[a] && end >= edge) {
            ringDone[a] = true
            if (!reduce) {
                s.sample(edge, pt2)
                spawn(1, pt2[0], pt2[1], 0f, 0f, cell * 0.62f, now)
                val base = atan2(s.dy, s.dx)
                for (i in 0 until 3) {
                    val ang = base + (Random.nextFloat() - 0.5f) * 1.6f
                    val sp = cell * (2.5f + Random.nextFloat() * 3f)
                    spawn(0, pt2[0], pt2[1], cos(ang) * sp, sin(ang) * sp, cell * (0.035f + Random.nextFloat() * 0.03f), now)
                }
            }
        }

        // black halo so the moving line reads cleanly over neighbours
        val haloEnd = min(end, edge + fade * 0.5f)
        if (haloEnd > p) {
            linePaint.color = Color.BLACK
            linePaint.alpha = 255
            linePaint.strokeWidth = lineW + cell * 0.14f
            path.rewind(); s.appendTo(path, p, haloEnd, pt)
            c.drawPath(path, linePaint)
        }

        // light-streak trail behind the tail, longer at speed
        if (!reduce) {
            val trail = min(2.4f * cell, exitSpeed(a, now) * 0.03f)
            if (trail > cell * 0.05f) {
                fxPaint.strokeCap = Paint.Cap.BUTT
                fxPaint.color = Color.WHITE
                val slices = 8
                for (k in 0 until slices) {
                    val s1 = p - trail * k / slices
                    val s0 = p - trail * (k + 1) / slices
                    val f = 1f - (k + 0.5f) / slices
                    val al = 0.34f * f * f * edgeFade((s0 + s1) / 2f, edge, fade)
                    if (al <= 0.01f) continue
                    path.rewind(); s.appendTo(path, s0, s1, pt)
                    fxPaint.alpha = (al * 255).toInt()
                    fxPaint.strokeWidth = lineW * (0.55f + 0.4f * f)
                    c.drawPath(path, fxPaint)
                }
                fxPaint.strokeCap = Paint.Cap.ROUND
            }
        }

        // body: full strength inside the board, fading over [edge, edge + fade]
        linePaint.color = Color.WHITE
        linePaint.strokeWidth = lineW
        val inside = min(end, edge)
        if (inside > p) {
            linePaint.alpha = 255
            path.rewind(); s.appendTo(path, p, inside, pt)
            c.drawPath(path, linePaint)
        }
        if (end > edge) {
            linePaint.strokeCap = Paint.Cap.BUTT
            val slices = 14
            for (k in 0 until slices) {
                val s0 = max(p, edge + fade * k / slices)
                val s1 = min(end, edge + fade * (k + 1) / slices)
                if (s1 <= s0) continue
                linePaint.alpha = (255 * (1f - (k + 0.5f) / slices)).toInt()
                path.rewind(); s.appendTo(path, s0, s1, pt)
                c.drawPath(path, linePaint)
            }
            linePaint.strokeCap = Paint.Cap.ROUND
        }
        val ha = edgeFade(end, edge, fade)
        if (ha > 0f) {
            s.sample(end, pt2)
            head.rewind()
            buildHead(head, pt2[0], pt2[1], pt2[2], pt2[3], headOpt, 0f)
            headPaint.color = Color.WHITE
            headPaint.alpha = (ha * 255).toInt()
            headPaint.strokeWidth = cell * 0.035f * headOpt
            c.drawPath(head, headPaint)
        }
    }

    private fun edgeFade(s: Float, edge: Float, fade: Float) = (1f - (s - edge) / fade).coerceIn(0f, 1f)

    // ---- hint and guides

    private fun drawHint(c: Canvas, a: Int, ht: Float, lineW: Float, reduce: Boolean) {
        val s = shapes[a]!!
        val far = farEdge(a)
        val fadeOut = (1f - (ht - 2.9f) / 0.5f).coerceIn(0f, 1f)
        // soft persistent glow so the arrow is identifiable
        path.rewind(); s.appendTo(path, 0f, s.length, pt)
        fxPaint.color = Color.WHITE
        fxPaint.alpha = (fadeOut * min(1f, ht / 0.2f) * 28).toInt()
        fxPaint.strokeWidth = lineW * 3.2f
        c.drawPath(path, fxPaint)
        if (reduce) {
            drawGuide(c, s, s.length + 0.5f * cell, far, 0.45f * fadeOut, lineW)
            return
        }
        // Light runs tail -> head -> along the escape line, twice.
        val cycle = 1.45f
        val ph = (ht % cycle) / cycle
        val pos = easeInOut(min(1f, ph / 0.85f)) * far
        val lightA = fadeOut * (if (ht > cycle * 2) 0f else 1f) * (1f - max(0f, (ph - 0.85f) / 0.15f))
        if (lightA > 0f) {
            val len = 0.9f * cell
            for (layer in 0 until 3) {
                path.rewind(); s.appendTo(path, max(0f, pos - len), pos, pt)
                fxPaint.color = Color.WHITE
                fxPaint.alpha = (lightA * (0.10f + layer * 0.12f) * 255).toInt()
                fxPaint.strokeWidth = lineW * (3.4f - layer * 1.1f)
                c.drawPath(path, fxPaint)
            }
        }
        // guide dots appear as the light passes them, then stay until the hint fades
        val reveal = if (ht > cycle) far else pos
        drawGuide(c, s, s.length + 0.5f * cell, min(reveal, far), 0.5f * fadeOut, lineW)
    }

    /** Dots along an arrow's escape line between arc lengths [from] and [to]. */
    private fun drawGuide(c: Canvas, s: ArrowShape, from: Float, to: Float, alpha: Float, lineW: Float) {
        if (alpha <= 0f) return
        var at = from
        val gap = 0.5f * cell
        dotPaint.alpha = (alpha * 255).toInt()
        while (at <= to + 0.01f) {
            s.sample(at, pt2)
            c.drawCircle(pt2[0], pt2[1], lineW * 0.42f, dotPaint)
            at += gap
        }
    }

    private fun drawParticles(c: Canvas, now: Long, lineW: Float): Boolean {
        var any = false
        for (i in 0 until pCap) {
            if (!pAlive[i]) continue
            val t = (now - pStart[i]) / 1000f
            if (pKind[i] == 1) {
                val life = 0.42f
                if (t >= life) { pAlive[i] = false; continue }
                val k = max(0f, t / life)
                fxPaint.color = Color.WHITE
                fxPaint.alpha = ((1f - k) * (1f - k) * 150).toInt()
                fxPaint.strokeWidth = lineW * 0.32f * (1f - k * 0.5f)
                c.drawCircle(pX[i], pY[i], pSize[i] * easeOut(k), fxPaint)
            } else {
                val life = 0.4f
                if (t >= life) { pAlive[i] = false; continue }
                val k = max(0f, t / life)
                val travel = max(0f, t) * (1 - k * 0.5f)
                dotPaint.alpha = ((1 - k) * 200).toInt()
                c.drawCircle(pX[i] + pVx[i] * travel, pY[i] + pVy[i] * travel, pSize[i] * (1 - k * 0.6f), dotPaint)
            }
            any = true
        }
        return any
    }

    // ---- easing

    private fun easeOut(t: Float) = 1 - (1 - t) * (1 - t)
    private fun easeOutCubic(t: Float) = 1 - (1 - t) * (1 - t) * (1 - t)
    private fun easeInOut(t: Float) = if (t < 0.5f) 2 * t * t else 1 - (-2 * t + 2) * (-2 * t + 2) / 2
    private fun easeInOutCubic(t: Float) = if (t < 0.5f) 4 * t * t * t else 1 - (-2 * t + 2).pow(3) / 2
    private fun easeOutBack(t: Float): Float {
        if (t <= 0f) return 0f
        val c1 = 1.5f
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
}
