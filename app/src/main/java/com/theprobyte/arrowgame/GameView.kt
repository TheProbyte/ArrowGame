package com.theprobyte.arrowgame

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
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
import com.theprobyte.arrowgame.render.BoardLayer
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
 * [Camera] maps world to screen. Resting dots and arrows are drawn by [BoardLayer]
 * (chunked, culled, snapshotted while zooming big boards); only arrows that are moving,
 * pressed or flashing are drawn live, plus a few light overlays. The draw loop does not
 * allocate.
 */
class GameView(context: Context) : View(context) {

    interface Listener {
        fun onProgress(remaining: Int, total: Int, bumps: Int)
        fun onSolved(bumps: Int)
        /** Whether the "fit" button is useful right now (zoomed in, or a few arrows left to frame). */
        fun onZoomChanged(zoomed: Boolean) {}
    }

    var listener: Listener? = null
    var sfx: Sfx? = null
    var haptics: Haptics? = null
    /** In-app "Reduce motion"; the system animator setting is honoured as well. */
    var reduceMotion = false
    /** Campaign progress 0..1 (shapes the music) and whether this is a showcase level. */
    var levelProgress = 0f
    var showcase = false
    /** Frame-time readout for diagnosing smoothness. */
    var debugOverlay = false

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
    private var clearStyle = 0          // 0 radial, 1 spiral, 2 wave, 3 outline
    private var clearDir = 0

    private var shapes = arrayOfNulls<ArrowShape>(0)
    private var bodyPaths = arrayOfNulls<Path>(0)
    private val layer = BoardLayer()
    private var cxs = FloatArray(0)
    private var cys = FloatArray(0)

    // Per-arrow animation state (flat arrays: no per-frame allocation).
    private var kind = IntArray(0)          // 0 idle, 1 exiting, 2 bumping
    private var animStart = LongArray(0)
    private var animFrom = FloatArray(0)    // px offset at animation start
    private var bumpDist = FloatArray(0)    // px
    private var bumpTf = FloatArray(0)      // s, time to impact
    private var exitEdge = FloatArray(0)    // px along the path where the head leaves the board
    private var exitSlow = BooleanArray(0)  // the last arrow leaves in slow motion
    private var exitTrail = FloatArray(0)   // trail length multiplier (flow)
    private var ringDone = BooleanArray(0)
    private var flashStart = LongArray(0)
    private var flashDir = IntArray(0)
    private var shimmerStart = LongArray(0)
    private var introDelay = FloatArray(0)
    private var introEnd = 0f
    private var bigIntro = false

    // Per-chunk overlay state
    private var chunkAlive = IntArray(0)
    private var chunkPulse = LongArray(0)
    private var chunkMulA = FloatArray(0)
    private var chunkMulB = FloatArray(0)
    private var chunkScale = FloatArray(0)

    // Per-dot data for the clear finishes
    private var dotX = FloatArray(0)
    private var dotY = FloatArray(0)
    private var dotR01 = FloatArray(0)
    private var dotAng01 = FloatArray(0)
    private var dotOutline = FloatArray(0)  // position along the outline 0..1, or -1
    private val buckets = Array(4) { FloatArray(0) }
    private val bucketN = IntArray(4)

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

    // Flow (quick successive escapes) and idle breath
    private var flow = 0
    private var lastEscapeAt = 0L
    private var lastInputAt = 0L
    private var breathStart = -1L
    private var breathDone = false

    // Fit / framing
    private var fitAvailable = false
    private val remainingBox = RectF()

    // Particles: sparks (kind 0) and rings (kind 1), fixed pool.
    private val pCap = 64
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
    private var lastFrame = 0L
    private var lastFrameZoom = 1f

    // Static layer bookkeeping
    private var staticVersion = 0
    private var staticChangedAt = 0L
    private var snapFadeStart = -1L
    private var usedSnapLastFrame = false
    private val staticTest = BoardLayer.StaticTest { a -> isStatic(a) }

    // Debug frame stats
    private val frameMs = FloatArray(120)
    private val frameSorted = FloatArray(120)
    private var frameCount = 0
    private var frameNext = 0
    private val debugPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 11f * density; typeface = android.graphics.Typeface.MONOSPACE
    }
    private val debugText = StringBuilder()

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
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; color = Color.WHITE
    }
    private val headPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL_AND_STROKE; strokeJoin = Paint.Join.ROUND; color = Color.WHITE
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val fxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()
    private val head = Path()
    private val pt = FloatArray(4)
    private val pt2 = FloatArray(4)

    private fun isStatic(a: Int): Boolean {
        val b = board ?: return false
        return b.alive[a] && kind[a] == 0 && flashStart[a] < 0 && a != pressArrow
    }

    /** An arrow's resting state changed: rebuild its chunk, invalidate the zoom snapshot. */
    private fun touched(a: Int) {
        layer.markDirty(a)
        staticVersion++
        staticChangedAt = SystemClock.uptimeMillis()
        if (n > 150) { removeCallbacks(snapshotCheck); postDelayed(snapshotCheck, 300) }
    }

    /** Wakes a frame once the board has been still for a moment, to refresh the zoom texture. */
    private val snapshotCheck = Runnable { invalidate() }

    // ------------------------------------------------------------- level setup

    /**
     * Shows a level. [morphFromScreen], if given, is a rectangle in this view's
     * coordinates (e.g. the previous board or a level tile) the dots glide out of.
     */
    fun setLevel(l: Level, morphFromScreen: RectF? = null, restoreRemoved: IntArray? = null, restoreBumps: Int = 0) {
        level = l
        val bd = Board(l)
        board = bd
        n = l.arrows.size
        // Pick up where the player left off (never restoring a fully cleared board).
        if (restoreRemoved != null && restoreRemoved.size < n) {
            for (a in restoreRemoved) if (a in 0 until n) bd.remove(a)
        }
        kind = IntArray(n); animStart = LongArray(n); animFrom = FloatArray(n)
        bumpDist = FloatArray(n); bumpTf = FloatArray(n); exitEdge = FloatArray(n)
        exitSlow = BooleanArray(n); exitTrail = FloatArray(n) { 1f }
        ringDone = BooleanArray(n); flashStart = LongArray(n) { -1L }; flashDir = IntArray(n)
        shimmerStart = LongArray(n) { -1L }
        introDelay = FloatArray(n)
        shapes = arrayOfNulls(0)
        hintArrow = -1; previewArrow = -1; pressArrow = -1
        pAlive.fill(false)
        bumps = if (restoreRemoved != null) restoreBumps else 0
        flow = 0
        solvedFired = false
        breathStart = -1L; breathDone = false
        val now = SystemClock.uptimeMillis()
        introStart = now
        lastInputAt = now
        if (morphFromScreen != null && !reduced()) {
            morphFrom.set(morphFromScreen); morphStart = now
        } else morphStart = -1L
        clearStyle = if (showcase) 3 else ((l.seed ushr 4) % 3).toInt()
        layoutBoard()
        sfx?.levelStarted(l.seed, n, levelProgress, showcase)
        scheduleIdle()
        invalidate()
        listener?.onProgress(bd.remaining, n, bumps)
    }

    /** Indices of the arrows already cleared (for saving progress). */
    fun removedArrows(): IntArray {
        val b = board ?: return IntArray(0)
        return (0 until n).filter { !b.alive[it] }.toIntArray()
    }

    val currentLevel: Level? get() = level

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
        markInput()
        if (!(hintArrow >= 0 && b.canExit(hintArrow) && kind[hintArrow] == 0)) {
            var pick = -1
            var seen = 0
            // Prefer a free arrow that is on screen.
            for (pass in 0..1) {
                for (a in 0 until n) if (b.canExit(a) && kind[a] == 0) {
                    val s = shapes[a]!!
                    if (pass == 0 && !camera.isVisible(s.headX, s.headY, 0f)) continue
                    seen++
                    if (Random.nextInt(seen) == 0) pick = a
                }
                if (pick >= 0) break
            }
            if (pick < 0) return
            hintArrow = pick
        }
        val s = shapes[hintArrow]!!
        if (!camera.isVisible(s.headX, s.headY, 40 * density)) camera.settleToCenter(camera.zoom, s.headX, s.headY)
        hintStart = SystemClock.uptimeMillis()
        sfx?.hint(panOf(s.headX))
        invalidate()
    }

    /**
     * The fit button: frames the remaining arrows once most of the board is clear,
     * otherwise (or if already framed) returns to the whole board.
     */
    fun resetZoom() {
        val b = board
        val target = if (b != null && b.remaining in 1..max(1, n / 2)) framingZoom() else 1f
        if (target > 1.25f && abs(camera.zoom - target) > 0.15f) {
            camera.settleToCenter(target, remainingBox.centerX(), remainingBox.centerY())
        } else camera.reset()
        lastFrame = SystemClock.uptimeMillis()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = layoutBoard()

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        removeCallbacks(demoTick)
        removeCallbacks(longPress)
        removeCallbacks(idleCheck)
        removeCallbacks(snapshotCheck)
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

        val cells = l.w * l.h
        cxs = FloatArray(cells) { ox + (it % l.w + 0.5f) * cell }
        cys = FloatArray(cells) { oy + (it / l.w + 0.5f) * cell }

        // Geometry: rounded centre lines and cached full-body paths.
        val newShapes = arrayOfNulls<ArrowShape>(n)
        bodyPaths = arrayOfNulls(n)
        val boardCx = ox + l.w * cell / 2f
        val boardCy = oy + l.h * cell / 2f
        val maxR = hypot(l.w * cell / 2f, l.h * cell / 2f)
        var latest = 0f
        for (a in 0 until n) {
            val arrow = l.arrows[a]
            val xs = FloatArray(arrow.length) { cxs[arrow.cells[it]] }
            val ys = FloatArray(arrow.length) { cys[arrow.cells[it]] }
            val s = ArrowShape(xs, ys, cell * 0.32f, Dir.DX[arrow.dir].toFloat(), Dir.DY[arrow.dir].toFloat())
            newShapes[a] = s
            bodyPaths[a] = Path().also { s.appendTo(it, 0f, s.length, pt) }
            val mid = arrow.cells[arrow.length / 2]
            val d = hypot(cxs[mid] - boardCx, cys[mid] - boardCy) / max(1f, maxR)
            introDelay[a] = 140f + d * 430f + (a % 5) * 9f + if (morphStart >= 0) 220f else 0f
            latest = max(latest, introDelay[a])
        }
        shapes = newShapes
        val boardRect = RectF(ox, oy, ox + l.w * cell, oy + l.h * cell)
        layer.build(l, shapes, bodyPaths, cxs, cys, cell, boardRect)
        // Big boards reveal chunk by chunk instead of arrow by arrow (keeps frames light).
        bigIntro = n > 220
        introEnd = if (bigIntro) 140f + 520f + 360f + (if (morphStart >= 0) 220f else 0f) else latest + 340f + 240f
        val chunks = layer.chunkCount
        chunkAlive = IntArray(chunks)
        for (a in 0 until n) if (board?.alive?.get(a) == true) chunkAlive[layer.arrowChunk[a]]++
        chunkPulse = LongArray(chunks) { -1L }
        chunkMulA = FloatArray(chunks)
        chunkMulB = FloatArray(chunks)
        chunkScale = FloatArray(chunks)

        // Per-dot data for the clear finishes.
        var count = 0
        for (c in 0 until cells) if (l.mask[c]) count++
        dotX = FloatArray(count); dotY = FloatArray(count)
        dotR01 = FloatArray(count); dotAng01 = FloatArray(count); dotOutline = FloatArray(count) { -1f }
        var k = 0
        val outlineAngles = ArrayList<Pair<Float, Int>>()
        for (c in 0 until cells) {
            if (!l.mask[c]) continue
            dotX[k] = cxs[c]; dotY[k] = cys[c]
            dotR01[k] = (hypot(cxs[c] - boardCx, cys[c] - boardCy) / max(1f, maxR)).coerceIn(0f, 1f)
            val ang = ((atan2(cys[c] - boardCy, cxs[c] - boardCx) + PI) / (2 * PI)).toFloat()
            dotAng01[k] = ang
            val x = c % l.w
            val y = c / l.w
            var edge = false
            for (d in 0..3) {
                val nx = x + Dir.DX[d]
                val ny = y + Dir.DY[d]
                if (nx !in 0 until l.w || ny !in 0 until l.h || !l.mask[ny * l.w + nx]) { edge = true; break }
            }
            if (edge) outlineAngles.add(ang to k)
            k++
        }
        outlineAngles.sortBy { it.first }
        outlineAngles.forEachIndexed { i, (_, idx) -> dotOutline[idx] = i / max(1f, outlineAngles.size.toFloat()) }
        for (i in 0 until 4) buckets[i] = FloatArray(count * 2)

        staticVersion++
        updateFit()
    }

    private fun reduced() = reduceMotion || !ValueAnimator.areAnimatorsEnabled()

    // ------------------------------------------------------------ test hooks

    internal val boardForTest: Board? get() = board
    internal val zoomForTest: Float get() = camera.zoom
    internal val maxZoomForTest: Float get() = camera.maxZoom
    internal val visibleChunksForTest: Int get() = layer.visibleCount
    internal val totalChunksForTest: Int get() = layer.chunkCount
    internal fun cellCenterForTest(c: Int) = (cxs[c] * camera.zoom + camera.tx) to (cys[c] * camera.zoom + camera.ty)
    internal fun zoomForTest(z: Float, focusX: Float, focusY: Float) {
        camera.zoomAroundNow(z, focusX, focusY); updateFit(); invalidate()
    }

    private fun framingZoom(): Float {
        val b = board ?: return 1f
        var l = Float.MAX_VALUE
        var t = Float.MAX_VALUE
        var r = -Float.MAX_VALUE
        var bt = -Float.MAX_VALUE
        for (a in 0 until n) if (b.alive[a]) {
            for (c in level!!.arrows[a].cells) {
                l = min(l, cxs[c]); r = max(r, cxs[c]); t = min(t, cys[c]); bt = max(bt, cys[c])
            }
        }
        if (l > r) return 1f
        remainingBox.set(l, t, r, bt)
        return camera.zoomToFit(r - l, bt - t, cell * 1.6f)
    }

    private fun updateFit() {
        val b = board
        val few = b != null && b.remaining in 1..max(1, n / 2) && framingZoom() > 1.25f
        val available = camera.zoom > 1.01f || few
        if (available != fitAvailable) {
            fitAvailable = available
            listener?.onZoomChanged(available)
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

    private val idleCheck = Runnable { invalidate() }

    private fun scheduleIdle() {
        removeCallbacks(idleCheck)
        if (demoLevels == null) postDelayed(idleCheck, 6100)
    }

    private fun markInput() {
        lastInputAt = SystemClock.uptimeMillis()
        breathDone = false
        breathStart = -1L
        scheduleIdle()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (demoLevels != null || shapes.size != n) return false
        scaleDetector.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                markInput()
                downX = e.x; downY = e.y; lastX = e.x; lastY = e.y
                tapCandidate = true
                panning = false
                pinched = false
                dragStarted = false
                velocity?.recycle()
                velocity = VelocityTracker.obtain().also { it.addMovement(e) }
                val a = arrowAtScreen(e.x, e.y)
                if (a >= 0 && kind[a] != 1) {
                    val old = pressArrow
                    pressArrow = a; pressDown = SystemClock.uptimeMillis(); pressUp = -1L
                    if (old >= 0) touched(old)
                    touched(a)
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
        if (b.canExit(a)) {
            b.remove(a)
            var ahead = 0
            var c = b.step(arrow.head, arrow.dir)
            while (c >= 0) { ahead++; c = b.step(c, arrow.dir) }
            // Flow: quick successive escapes build a gentle run.
            flow = if (now - lastEscapeAt < 800) min(flow + 1, 8) else 0
            lastEscapeAt = now
            val last = b.remaining == 0
            kind[a] = 1; animStart[a] = now; animFrom[a] = current
            flashStart[a] = -1L
            exitEdge[a] = shape.length + (ahead + 0.5f) * cell
            exitSlow[a] = last && !reduced()
            exitTrail[a] = (1f + 0.07f * flow) * if (exitSlow[a]) 1.6f else 1f
            ringDone[a] = false
            rippleX = shape.headX; rippleY = shape.headY
            clearDir = arrow.dir
            val pan = panOf(shape.headX)
            haptics?.escape(this, flow / 8f, arrow.length, last)
            sfx?.escape(pan, 1f - (shape.headY - oy) / (l.h * cell), arrow.dir, arrow.length, flow, last)
            // Cascade: arrows this escape just freed glint shortly after.
            if (b.freedCount > 0) {
                for (i in 0 until b.freedCount) shimmerStart[b.freed[i]] = now + 90L + i * 45L
                sfx?.cascade(b.freedCount, pan)
            }
            // Settling dust: a chunk that just emptied pulses once.
            val ch = layer.arrowChunk[a]
            chunkAlive[ch]--
            if (chunkAlive[ch] == 0) chunkPulse[ch] = now + 220
            // The last arrow: bring it into view.
            if (b.remaining == 1) {
                for (o in 0 until n) if (b.alive[o]) {
                    val s = shapes[o]!!
                    if (!camera.isVisible(s.headX, s.headY, 48 * density)) camera.settleToCenter(camera.zoom, s.headX, s.headY)
                }
            }
            updateFit()
        } else {
            val (blocker, dist) = b.blocker(a)!!
            val travel = (dist - 1 + 0.32f) * cell
            kind[a] = 2; animStart[a] = now; animFrom[a] = min(current, travel)
            bumpDist[a] = travel
            val tf = if (reduced()) 0.12f else max(0.075f, (travel - animFrom[a]) / (26f * cell))
            bumpTf[a] = tf
            flashStart[blocker] = now + (tf * 1000).toLong()
            flashDir[blocker] = arrow.dir
            touched(blocker)
            bumps++
            flow = 0
            val pan = panOf(shape.headX)
            val travelled = dist - 1f
            postDelayed({
                haptics?.impact(this)
                sfx?.bump(pan, travelled)
            }, (tf * 1000).toLong())
        }
        touched(a)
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
            for (a in 0 until n) if (b.canExit(a) && kind[a] == 0) {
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
        var t = max(0f, (now - animStart[a]) / 1000f)
        if (reduced()) return animFrom[a] + 16f * cell * t
        if (exitSlow[a]) t *= 0.5f
        val ant = 0.045f
        val pull = 0.09f * cell * if (t < ant) easeOut(t / ant) else max(0f, 1f - (t - ant) / 0.06f)
        val tt = max(0f, t - ant)
        return animFrom[a] - pull + (7f * tt + 0.5f * 110f * tt * tt) * cell
    }

    private fun exitSpeed(a: Int, now: Long): Float {
        var t = (now - animStart[a]) / 1000f
        if (exitSlow[a]) t *= 0.5f
        return (7f + 110f * max(0f, t - 0.045f)) * cell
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
        val dtMs = if (lastFrame == 0L) 16f else (now - lastFrame).toFloat()
        lastFrame = now
        if (debugOverlay && dtMs in 1f..100f) { frameMs[frameNext] = dtMs; frameNext = (frameNext + 1) % frameMs.size; frameCount++ }
        var animating = camera.step(dtMs / 1000f)
        val reduce = reduced()

        val zoom = camera.zoom
        val zooming = abs(zoom - lastFrameZoom) > 1e-5f
        lastFrameZoom = zoom
        if (zooming) updateFit()
        // Optical sizing: on screen, lines thicken only gently as you zoom in.
        val opt = zoom.pow(-0.6f)
        val headOpt = zoom.pow(-0.45f)
        val lineW = cell * 0.17f * opt
        val dotR = cell * 0.055f * zoom.pow(-0.5f)

        val introT = (now - introStart).toFloat()
        val introActive = introT < introEnd
        val morphActive = morphStart >= 0 && now - morphStart < 520
        val clearT = if (solvedFired) (now - solvedAt) / 1000f else -1f
        val clearActive = clearT in 0f..1.6f
        if (introActive || morphActive || clearActive) animating = true

        // Finish animations that are over (before deciding what is static).
        for (a in 0 until n) {
            when (kind[a]) {
                1 -> if (exitOffset(a, now) > exitEdge[a] + 2.2f * cell) { kind[a] = 0; touched(a) }
                2 -> if (bumpDone(a, now)) { kind[a] = 0; touched(a) }
            }
            if (flashStart[a] >= 0 && now - flashStart[a] > 460) { flashStart[a] = -1L; touched(a) }
        }
        val pressAmt = pressAmount(now)
        if (pressArrow >= 0 && pressUp >= 0 && pressAmt <= 0f) { val p = pressArrow; pressArrow = -1; touched(p) }

        // Visible part of the world (for culling).
        val inv = 1f / zoom
        layer.computeVisible(-camera.tx * inv, -camera.ty * inv, (width - camera.tx) * inv, (height - camera.ty) * inv)

        // While zooming a big board with lots on screen, draw the pre-rendered texture.
        val useSnap = zooming && !introActive && !morphActive && layer.visibleCount > 20 &&
            layer.snapshotReady(staticVersion)
        if (usedSnapLastFrame && !useSnap) snapFadeStart = now
        usedSnapLastFrame = useSnap

        canvas.save()
        canvas.translate(camera.tx, camera.ty)
        canvas.scale(zoom, zoom)

        // Breath on clear: the board swells by ~1% once.
        if (clearActive && !reduce && clearT < 0.9f) {
            val s = 1f + 0.012f * sin(PI.toFloat() * clearT / 0.9f)
            canvas.scale(s, s, ox + l.w * cell / 2f, oy + l.h * cell / 2f)
        }

        // ---- dots
        if (morphActive) drawMorphDots(canvas, now, dotR)
        else if (!useSnap) {
            var mul: FloatArray? = null
            if (introActive && !reduce && morphStart < 0 && introT < 700f) {
                for (i in 0 until layer.chunkCount) chunkMulA[i] = ((introT - layer.chunkDist[i] * 260f) / 220f).coerceIn(0f, 1f)
                mul = chunkMulA
            }
            layer.drawDots(canvas, dotPaint, dotR, mul)
        }
        if (clearActive) drawClear(canvas, clearT, dotR, reduce)
        if (!reduce) drawDust(canvas, now, dotR)

        // ---- resting arrows
        if (useSnap) {
            layer.drawSnapshot(canvas, 255)
        } else if (introActive && !bigIntro) {
            drawIntroArrows(canvas, b, introT, lineW, headOpt, reduce)
        } else {
            var alpha: FloatArray? = null
            var scale: FloatArray? = null
            if (introActive && bigIntro) {
                val start = if (morphStart >= 0) 360f else 140f
                for (i in 0 until layer.chunkCount) {
                    val k = ((introT - start - layer.chunkDist[i] * 520f) / 360f).coerceIn(0f, 1f)
                    chunkMulB[i] = k
                    chunkScale[i] = if (reduce) 1f else 0.94f + 0.06f * easeOutCubic(k)
                }
                alpha = chunkMulB
                scale = chunkScale
            }
            layer.drawArrows(canvas, linePaint, headPaint, lineW, headOpt, staticTest, alpha, scale)
            // Fade the zoom texture out over the crisp vectors after a gesture.
            if (snapFadeStart >= 0) {
                val f = 1f - (now - snapFadeStart) / 160f
                if (f > 0f) { layer.drawSnapshot(canvas, (f * 255).toInt()); animating = true } else snapFadeStart = -1L
            }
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

        // ---- light overlays: cascade shimmer, idle breath, hint
        if (drawShimmers(canvas, b, now, lineW, reduce)) animating = true
        if (drawBreath(canvas, b, now, lineW, reduce)) animating = true
        if (hintArrow >= 0 && b.alive[hintArrow] && kind[hintArrow] == 0) {
            val ht = (now - hintStart) / 1000f
            if (ht < 3.4f) {
                drawHint(canvas, hintArrow, ht, lineW, reduce)
                animating = true
            } else hintArrow = -1
        }

        if (drawParticles(canvas, now, lineW)) animating = true
        canvas.restore()

        // ---- screen-space overlays
        drawPointers(canvas, b)
        if (debugOverlay) { drawDebug(canvas); animating = true }

        if (b.remaining == 0 && allSettled() && !solvedFired) {
            solvedFired = true
            solvedAt = now
            animating = true
            if (demoLevels == null) {
                haptics?.clear(this)
                sfx?.solved(bumps == 0, clearStyle)
            }
            postDelayed({ if (level === l) listener?.onSolved(bumps) }, 700)
        }

        // Keep the zoom texture fresh once things have settled (big boards only).
        if (n > 150 && !introActive && !layer.snapshotReady(staticVersion) && now - staticChangedAt > 250) {
            requestSnapshot(lineW, headOpt, dotR)
        }

        if (animating || flashActive() || camera.isMoving) {
            requestHighRate(true)
            postInvalidateOnAnimation()
        } else requestHighRate(false)
    }

    private fun requestSnapshot(lineW: Float, headOpt: Float, dotR: Float) {
        val flags = BooleanArray(n)
        for (a in 0 until n) flags[a] = isStatic(a)
        layer.requestSnapshot(staticVersion, flags, lineW, headOpt, dotR)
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

    // ---- intro (small boards: each arrow draws itself on)

    private fun drawIntroArrows(c: Canvas, b: Board, introT: Float, lineW: Float, headOpt: Float, reduce: Boolean) {
        for (a in 0 until n) {
            if (!isStatic(a)) continue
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
        }
    }

    // ---- dot overlays (morph, clear finishes, settling dust), batched by brightness

    private fun drawMorphDots(c: Canvas, now: Long, dotR: Float) {
        val l = level!!
        val k = easeInOutCubic(((now - morphStart) / 520f).coerceIn(0f, 1f))
        val pts = buckets[0]
        var m = 0
        for (i in dotX.indices) {
            val u = (dotX[i] - ox) / (l.w * cell)
            val v = (dotY[i] - oy) / (l.h * cell)
            val fx = morphFrom.left + u * morphFrom.width()
            val fy = morphFrom.top + v * morphFrom.height()
            pts[m++] = fx + (dotX[i] - fx) * k
            pts[m++] = fy + (dotY[i] - fy) * k
        }
        dotPaint.strokeWidth = dotR * 2f
        dotPaint.alpha = 32
        c.drawPoints(pts, 0, m, dotPaint)
    }

    /** The board-clear finish: radial ripple, spiral sweep, directional wave or outline trace. */
    private fun drawClear(c: Canvas, t: Float, dotR: Float, reduce: Boolean) {
        val l = level!!
        bucketN.fill(0)
        val fade = (1f - t / 1.4f).coerceIn(0f, 1f)
        if (fade <= 0f) return
        val style = if (reduce) 0 else clearStyle
        val speed = max(15f, max(l.w, l.h) * 1.1f) * cell
        val ripR = t * speed
        for (i in dotX.indices) {
            val boost = when (style) {
                1 -> { // spiral: a bright arm winding outwards
                    val d = t * 1.5f - dotR01[i] * 0.8f - dotAng01[i] * 0.55f
                    exp(-(d * 7f) * (d * 7f))
                }
                2 -> { // wave sweeping in the direction the last arrow left
                    val proj = when (clearDir) {
                        0 -> 1f - (dotY[i] - oy) / (l.h * cell)
                        1 -> (dotX[i] - ox) / (l.w * cell)
                        2 -> (dotY[i] - oy) / (l.h * cell)
                        else -> 1f - (dotX[i] - ox) / (l.w * cell)
                    }
                    val d = (proj - (t * 1.3f - 0.1f)) * 7f
                    exp(-d * d)
                }
                3 -> { // outline: a comet runs around the shape, the board glows softly
                    val o = dotOutline[i]
                    val headPos = t / 0.95f
                    val trail = if (o in 0f..headPos) exp(-(headPos - o) * 5f) else 0f
                    max(trail, 0.22f * sin(PI.toFloat() * min(1f, t / 1.2f)))
                }
                else -> { // radial ripple from the last arrow
                    val d = (hypot(dotX[i] - rippleX, dotY[i] - rippleY) - ripR) / (cell * 1.4f)
                    exp(-d * d)
                }
            } * fade
            if (boost < 0.06f) continue
            val bk = when {
                boost > 0.75f -> 3
                boost > 0.5f -> 2
                boost > 0.28f -> 1
                else -> 0
            }
            val arr = buckets[bk]
            arr[bucketN[bk]++] = dotX[i]
            arr[bucketN[bk]++] = dotY[i]
        }
        for (bk in 0 until 4) {
            if (bucketN[bk] == 0) continue
            val level01 = (bk + 0.5f) / 4f
            dotPaint.alpha = ((0.12f + 0.75f * level01) * 255).toInt().coerceIn(0, 255)
            dotPaint.strokeWidth = (dotR + cell * 0.05f * level01) * 2f
            c.drawPoints(buckets[bk], 0, bucketN[bk], dotPaint)
        }
    }

    /** A chunk that has just emptied lets its dots pulse once ("that area's done"). */
    private fun drawDust(c: Canvas, now: Long, dotR: Float): Boolean {
        var any = false
        for (k in 0 until layer.visibleCount) {
            val i = layer.visible[k]
            val st = chunkPulse[i]
            if (st < 0) continue
            val t = (now - st) / 700f
            if (t < 0f) { any = true; continue }
            if (t >= 1f) { chunkPulse[i] = -1L; continue }
            dotPaint.alpha = (0.35f * sin(PI.toFloat() * t) * 255).toInt()
            dotPaint.strokeWidth = dotR * 2.4f
            c.drawPoints(layer.dots[i], dotPaint)
            any = true
        }
        return any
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
        BoardLayer.buildHead(head, pt2[0], pt2[1], pt2[2], pt2[3], cell, headOpt * pop, sq)
        headPaint.color = color
        headPaint.alpha = alpha
        headPaint.strokeWidth = cell * 0.035f * headOpt
        c.drawPath(head, headPaint)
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
                spawn(1, pt2[0], pt2[1], 0f, 0f, cell * if (exitSlow[a]) 1.1f else 0.62f, now)
                val base = atan2(s.dy, s.dx)
                val count = if (exitSlow[a]) 7 else 3
                for (i in 0 until count) {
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

        // light-streak trail behind the tail, longer at speed (and in a flow run)
        if (!reduce) {
            val trail = min(2.4f * cell * exitTrail[a], exitSpeed(a, now) * 0.03f * exitTrail[a])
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
            BoardLayer.buildHead(head, pt2[0], pt2[1], pt2[2], pt2[3], cell, headOpt, 0f)
            headPaint.color = Color.WHITE
            headPaint.alpha = (ha * 255).toInt()
            headPaint.strokeWidth = cell * 0.035f * headOpt
            c.drawPath(head, headPaint)
        }
    }

    private fun edgeFade(s: Float, edge: Float, fade: Float) = (1f - (s - edge) / fade).coerceIn(0f, 1f)

    // ---- light overlays

    /** A short bright segment of light running along part of an arrow. */
    private fun drawLight(c: Canvas, s: ArrowShape, pos: Float, len: Float, alpha: Float, lineW: Float) {
        if (alpha <= 0f) return
        for (layerIdx in 0 until 3) {
            path.rewind(); s.appendTo(path, max(0f, pos - len), pos, pt)
            fxPaint.color = Color.WHITE
            fxPaint.alpha = (alpha * (0.10f + layerIdx * 0.12f) * 255).toInt().coerceIn(0, 255)
            fxPaint.strokeWidth = lineW * (3.4f - layerIdx * 1.1f)
            c.drawPath(path, fxPaint)
        }
    }

    /** Arrows freed by the last escape glint once: a light sweeps tail to head. */
    private fun drawShimmers(c: Canvas, b: Board, now: Long, lineW: Float, reduce: Boolean): Boolean {
        var any = false
        for (a in 0 until n) {
            val st = shimmerStart[a]
            if (st < 0) continue
            if (!b.alive[a] || kind[a] != 0) { shimmerStart[a] = -1L; continue }
            any = true
            val t = (now - st) / 380f
            if (t < 0f) continue
            if (t >= 1f) { shimmerStart[a] = -1L; continue }
            val s = shapes[a]!!
            if (!camera.isVisible(s.headX, s.headY, -s.length * camera.zoom)) continue
            if (reduce) {
                path.rewind(); s.appendTo(path, 0f, s.length, pt)
                fxPaint.color = Color.WHITE
                fxPaint.alpha = (sin(PI.toFloat() * t) * 40).toInt()
                fxPaint.strokeWidth = lineW * 2.6f
                c.drawPath(path, fxPaint)
            } else {
                drawLight(c, s, easeInOut(t) * (s.length + cell * 0.6f), cell * 0.7f, 0.6f * sin(PI.toFloat() * t), lineW)
            }
        }
        return any
    }

    /** After a quiet spell, the free arrows breathe once, very faintly. */
    private fun drawBreath(c: Canvas, b: Board, now: Long, lineW: Float, reduce: Boolean): Boolean {
        if (reduce || solvedFired || demoLevels != null) return false
        if (breathStart < 0) {
            if (!breathDone && now - lastInputAt >= 6000 && allSettled()) { breathStart = now; breathDone = true } else return false
        }
        val t = (now - breathStart) / 1800f
        if (t >= 1f) { breathStart = -1L; return false }
        val amt = sin(PI.toFloat() * t)
        fxPaint.color = Color.WHITE
        fxPaint.strokeWidth = lineW * 3f
        fxPaint.alpha = (amt * 26).toInt()
        for (a in 0 until n) {
            if (!b.canExit(a) || kind[a] != 0 || !layer.isChunkVisible(layer.arrowChunk[a])) continue
            val s = shapes[a]!!
            path.rewind(); s.appendTo(path, 0f, s.length, pt)
            c.drawPath(path, fxPaint)
        }
        return true
    }

    private fun drawHint(c: Canvas, a: Int, ht: Float, lineW: Float, reduce: Boolean) {
        val s = shapes[a]!!
        val far = farEdge(a)
        val fadeOut = (1f - (ht - 2.9f) / 0.5f).coerceIn(0f, 1f)
        path.rewind(); s.appendTo(path, 0f, s.length, pt)
        fxPaint.color = Color.WHITE
        fxPaint.alpha = (fadeOut * min(1f, ht / 0.2f) * 28).toInt()
        fxPaint.strokeWidth = lineW * 3.2f
        c.drawPath(path, fxPaint)
        if (reduce) {
            drawGuide(c, s, s.length + 0.5f * cell, far, 0.45f * fadeOut, lineW)
            return
        }
        val cycle = 1.45f
        val ph = (ht % cycle) / cycle
        val pos = easeInOut(min(1f, ph / 0.85f)) * far
        val lightA = fadeOut * (if (ht > cycle * 2) 0f else 1f) * (1f - max(0f, (ph - 0.85f) / 0.15f))
        drawLight(c, s, pos, 0.9f * cell, lightA, lineW)
        val reveal = if (ht > cycle) far else pos
        drawGuide(c, s, s.length + 0.5f * cell, min(reveal, far), 0.5f * fadeOut, lineW)
    }

    /** Dots along an arrow's escape line between arc lengths [from] and [to]. */
    private fun drawGuide(c: Canvas, s: ArrowShape, from: Float, to: Float, alpha: Float, lineW: Float) {
        if (alpha <= 0f) return
        var at = from
        val gap = 0.5f * cell
        fillPaint.alpha = (alpha * 255).toInt()
        while (at <= to + 0.01f) {
            s.sample(at, pt2)
            c.drawCircle(pt2[0], pt2[1], lineW * 0.42f, fillPaint)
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
                fillPaint.alpha = ((1 - k) * 200).toInt()
                c.drawCircle(pX[i] + pVx[i] * travel, pY[i] + pVy[i] * travel, pSize[i] * (1 - k * 0.6f), fillPaint)
            }
            any = true
        }
        return any
    }

    // ---- screen-space overlays

    /**
     * When only a few arrows remain and some are off screen, small chevrons at the
     * edges point at them (free ones brighter).
     */
    private fun drawPointers(c: Canvas, b: Board) {
        if (b.remaining == 0 || b.remaining > 12 || camera.zoom <= 1.01f) return
        val inset = 18 * density
        val size = 7 * density
        val w = width.toFloat()
        val h = height.toFloat()
        fxPaint.color = Color.WHITE
        fxPaint.strokeWidth = 1.8f * density
        for (a in 0 until n) {
            if (!b.alive[a]) continue
            val s = shapes[a]!!
            val sx = s.headX * camera.zoom + camera.tx
            val sy = s.headY * camera.zoom + camera.ty
            if (sx in 0f..w && sy in 0f..h) continue
            val dx = sx - w / 2f
            val dy = sy - h / 2f
            val len = max(1f, hypot(dx, dy))
            val ux = dx / len
            val uy = dy / len
            // where the ray from the centre meets the inset frame
            val tx = if (abs(ux) > 1e-4f) (w / 2f - inset) / abs(ux) else Float.MAX_VALUE
            val ty = if (abs(uy) > 1e-4f) (h / 2f - inset) / abs(uy) else Float.MAX_VALUE
            val k = min(tx, ty)
            val px = w / 2f + ux * k
            val py = h / 2f + uy * k
            fxPaint.alpha = if (b.canExit(a)) 230 else 90
            path.rewind()
            path.moveTo(px - ux * size - uy * size, py - uy * size + ux * size)
            path.lineTo(px, py)
            path.lineTo(px - ux * size + uy * size, py - uy * size - ux * size)
            c.drawPath(path, fxPaint)
        }
    }

    private fun drawDebug(c: Canvas) {
        val count = min(frameCount, frameMs.size)
        if (count == 0) return
        System.arraycopy(frameMs, 0, frameSorted, 0, count)
        java.util.Arrays.sort(frameSorted, 0, count)
        val p50 = frameSorted[count / 2]
        val p95 = frameSorted[min(count - 1, (count * 0.95f).toInt())]
        var drops = 0
        for (i in 0 until count) if (frameSorted[i] > 25f) drops++
        debugText.setLength(0)
        debugText.append("p50 ").append(p50.toInt()).append("ms  p95 ").append(p95.toInt())
            .append("ms  slow ").append(drops).append("/").append(count)
            .append("  chunks ").append(layer.visibleCount).append("/").append(layer.chunkCount)
        fillPaint.color = Color.BLACK
        fillPaint.alpha = 170
        c.drawRect(0f, 0f, width.toFloat(), debugPaint.textSize * 1.8f, fillPaint)
        fillPaint.color = Color.WHITE
        c.drawText(debugText, 0, debugText.length, 8 * density, debugPaint.textSize * 1.25f, debugPaint)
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
