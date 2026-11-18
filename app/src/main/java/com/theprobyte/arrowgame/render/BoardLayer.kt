package com.theprobyte.arrowgame.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import com.theprobyte.arrowgame.game.Level
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * The board's resting content (dots and idle arrows), organised for speed:
 *
 * - The board is split into chunks of [CHUNK]×[CHUNK] cells. Each chunk keeps one merged
 *   path for its idle arrow bodies and one for their heads, rebuilt only when one of
 *   its arrows changes, so a frame costs two path draws and one point draw per chunk.
 * - Only chunks that intersect the viewport are drawn.
 * - While zooming a big board, a pre-rendered texture of the whole board (built on a
 *   background thread) is drawn instead: one textured quad, whatever the board size.
 */
class BoardLayer {

    /** Whether an arrow is part of the resting layer (not moving, pressed or flashing). */
    fun interface StaticTest {
        fun isStatic(a: Int): Boolean
    }

    var chunkCount = 0; private set
    var arrowChunk = IntArray(0); private set
    private var chunkArrows = arrayOf<IntArray>()
    private var bounds = arrayOf<RectF>()
    private var bodies = arrayOf<Path>()
    private var heads = arrayOf<Path>()
    private var dirty = BooleanArray(0)
    private var chunkHeadOpt = FloatArray(0)
    /** Dot centres per chunk, as x,y pairs in world coordinates. */
    var dots = arrayOf<FloatArray>(); private set
    /** Resting dot alpha per chunk (fades slightly towards the board's edge). */
    var dotAlpha = FloatArray(0); private set
    /** Chunk centre distance from the board centre, 0..1. */
    var chunkDist = FloatArray(0); private set
    val visible = IntArray(4096)
    var visibleCount = 0; private set
    private var visibleFlag = BooleanArray(0)

    fun isChunkVisible(i: Int) = visibleFlag[i]

    private var shapes = arrayOf<ArrowShape?>()
    private var bodyPaths = arrayOf<Path?>()
    private var cell = 0f
    private val boardRect = RectF()

    fun build(level: Level, shapes: Array<ArrowShape?>, bodyPaths: Array<Path?>, cxs: FloatArray, cys: FloatArray, cell: Float, board: RectF) {
        this.shapes = shapes
        this.bodyPaths = bodyPaths
        this.cell = cell
        boardRect.set(board)
        val w = level.w
        val h = level.h
        val cw = ceil(w / CHUNK.toFloat()).toInt()
        val ch = ceil(h / CHUNK.toFloat()).toInt()
        chunkCount = cw * ch
        val lists = Array(chunkCount) { ArrayList<Int>() }
        arrowChunk = IntArray(level.arrows.size)
        bounds = Array(chunkCount) { i ->
            val x0 = (i % cw) * CHUNK
            val y0 = (i / cw) * CHUNK
            RectF(board.left + x0 * cell, board.top + y0 * cell, board.left + min(w, x0 + CHUNK) * cell, board.top + min(h, y0 + CHUNK) * cell)
        }
        level.arrows.forEachIndexed { a, arrow ->
            val mid = arrow.cells[arrow.length / 2]
            val k = ((mid / w) / CHUNK) * cw + (mid % w) / CHUNK
            arrowChunk[a] = k
            lists[k].add(a)
            // grow the chunk's bounds to cover the whole arrow (plus its head)
            val r = bounds[k]
            for (c in arrow.cells) {
                r.union(cxs[c] - cell * 0.6f, cys[c] - cell * 0.6f, cxs[c] + cell * 0.6f, cys[c] + cell * 0.6f)
            }
        }
        chunkArrows = Array(chunkCount) { lists[it].toIntArray() }
        bodies = Array(chunkCount) { Path() }
        heads = Array(chunkCount) { Path() }
        dirty = BooleanArray(chunkCount) { true }
        chunkHeadOpt = FloatArray(chunkCount)
        visibleFlag = BooleanArray(chunkCount)

        val dotLists = Array(chunkCount) { ArrayList<Float>() }
        for (c in level.mask.indices) {
            if (!level.mask[c]) continue
            val k = ((c / w) / CHUNK) * cw + (c % w) / CHUNK
            dotLists[k].add(cxs[c]); dotLists[k].add(cys[c])
        }
        dots = Array(chunkCount) { dotLists[it].toFloatArray() }
        val bcx = board.centerX()
        val bcy = board.centerY()
        val maxR = max(1f, hypot(board.width() / 2f, board.height() / 2f))
        chunkDist = FloatArray(chunkCount)
        dotAlpha = FloatArray(chunkCount) { i ->
            val x0 = (i % cw) * CHUNK + CHUNK / 2f
            val y0 = (i / cw) * CHUNK + CHUNK / 2f
            val d = hypot(board.left + x0 * cell - bcx, board.top + y0 * cell - bcy) / maxR
            chunkDist[i] = d.coerceIn(0f, 1f)
            0.16f - 0.08f * d.coerceIn(0f, 1f)
        }
        snapshot = null
        snapshotVersion = -1
        requestedVersion = -1
    }

    fun markDirty(a: Int) {
        if (a in arrowChunk.indices) dirty[arrowChunk[a]] = true
    }

    fun markAllDirty() = dirty.fill(true)

    /** Chunks whose content intersects the given world-space rectangle. */
    fun computeVisible(l: Float, t: Float, r: Float, b: Float) {
        var n = 0
        for (i in 0 until chunkCount) {
            val rc = bounds[i]
            val v = rc.right >= l && rc.left <= r && rc.bottom >= t && rc.top <= b && n < visible.size
            visibleFlag[i] = v
            if (v) visible[n++] = i
        }
        visibleCount = n
    }

    fun chunkBounds(i: Int): RectF = bounds[i]

    // ------------------------------------------------------------- vector drawing

    /**
     * Dots of the visible chunks. [mul] (optional, per chunk) scales their alpha, e.g.
     * for the intro's outward fade.
     */
    fun drawDots(c: Canvas, paint: Paint, radius: Float, mul: FloatArray?) {
        paint.strokeWidth = radius * 2f
        for (k in 0 until visibleCount) {
            val i = visible[k]
            val d = dots[i]
            if (d.isEmpty()) continue
            val a = dotAlpha[i] * (mul?.get(i) ?: 1f)
            if (a <= 0.003f) continue
            paint.alpha = (a * 255).toInt().coerceIn(0, 255)
            c.drawPoints(d, paint)
        }
    }

    /**
     * Idle arrows of the visible chunks. [alpha] and [scale] (optional, per chunk) let the
     * intro reveal big boards chunk by chunk.
     */
    fun drawArrows(
        c: Canvas, line: Paint, head: Paint, lineW: Float, headOpt: Float, test: StaticTest,
        alpha: FloatArray?, scale: FloatArray?,
    ) {
        line.strokeWidth = lineW
        head.strokeWidth = cell * 0.035f * headOpt
        for (k in 0 until visibleCount) {
            val i = visible[k]
            if (chunkArrows[i].isEmpty()) continue
            if (dirty[i]) rebuildBodies(i, test)
            if (dirty[i] || abs(chunkHeadOpt[i] - headOpt) > headOpt * 0.03f) rebuildHeads(i, test, headOpt)
            dirty[i] = false
            val al = alpha?.get(i) ?: 1f
            if (al <= 0.003f) continue
            val sc = scale?.get(i) ?: 1f
            if (sc != 1f) {
                c.save()
                val rc = bounds[i]
                c.scale(sc, sc, rc.centerX(), rc.centerY())
            }
            val ia = (al * 255).toInt().coerceIn(0, 255)
            line.alpha = ia
            head.alpha = ia
            c.drawPath(bodies[i], line)
            c.drawPath(heads[i], head)
            if (sc != 1f) c.restore()
        }
    }

    private fun rebuildBodies(i: Int, test: StaticTest) {
        val p = bodies[i]
        p.rewind()
        for (a in chunkArrows[i]) if (test.isStatic(a)) p.addPath(bodyPaths[a]!!)
    }

    private fun rebuildHeads(i: Int, test: StaticTest, headOpt: Float) {
        val p = heads[i]
        p.rewind()
        for (a in chunkArrows[i]) if (test.isStatic(a)) {
            val s = shapes[a]!!
            buildHead(p, s.headX, s.headY, s.dx, s.dy, cell, headOpt, 0f)
        }
        chunkHeadOpt[i] = headOpt
    }

    // ------------------------------------------------------------- zoom snapshot

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var snapshot: Bitmap? = null
    @Volatile var snapshotVersion = -1; private set
    private var requestedVersion = -1
    private val snapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { color = Color.WHITE }
    private val snapSrc = android.graphics.Rect()

    fun snapshotReady(version: Int) = snapshot != null && snapshotVersion == version

    /**
     * Renders the resting board into an alpha-only texture on a background thread.
     * [flags] is a copy of which arrows are static at [version].
     */
    fun requestSnapshot(version: Int, flags: BooleanArray, lineW: Float, headOpt: Float, dotR: Float) {
        if (requestedVersion == version) return
        requestedVersion = version
        val board = RectF(boardRect)
        val shapesRef = shapes
        val paths = bodyPaths
        val dotsRef = dots
        val alphas = dotAlpha
        val cellSize = cell
        // ~2× the fitted size, capped so the texture stays modest (alpha-only: 1 byte/px).
        val s = min(2f, MAX_TEXTURE / max(board.width(), board.height()))
        executor.execute {
            val bw = max(1, (board.width() * s).toInt())
            val bh = max(1, (board.height() * s).toInt())
            val bmp = try { Bitmap.createBitmap(bw, bh, Bitmap.Config.ALPHA_8) } catch (_: OutOfMemoryError) { null }
                ?: return@execute
            val c = Canvas(bmp)
            c.scale(s, s)
            c.translate(-board.left, -board.top)
            val dp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeWidth = dotR * 2f
            }
            for (i in dotsRef.indices) {
                dp.alpha = (alphas[i] * 255).toInt()
                c.drawPoints(dotsRef[i], dp)
            }
            val lp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
                strokeWidth = lineW
            }
            val hp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE; style = Paint.Style.FILL_AND_STROKE; strokeJoin = Paint.Join.ROUND
                strokeWidth = cellSize * 0.035f * headOpt
            }
            val head = Path()
            for (a in flags.indices) {
                if (!flags[a]) continue
                c.drawPath(paths[a]!!, lp)
                val sh = shapesRef[a]!!
                head.rewind()
                buildHead(head, sh.headX, sh.headY, sh.dx, sh.dy, cellSize, headOpt, 0f)
                c.drawPath(head, hp)
            }
            main.post {
                if (requestedVersion == version && boardRect == board) {
                    snapshot = bmp
                    snapshotVersion = version
                }
            }
        }
    }

    /** Draws the snapshot over the board (canvas already in world coordinates). */
    fun drawSnapshot(c: Canvas, alpha: Int) {
        val bmp = snapshot ?: return
        snapSrc.set(0, 0, bmp.width, bmp.height)
        snapPaint.alpha = alpha
        c.drawBitmap(bmp, snapSrc, boardRect, snapPaint)
    }

    companion object {
        const val CHUNK = 8
        private const val MAX_TEXTURE = 3072f
        private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "board-snapshot").apply { isDaemon = true } }

        /** A sleek chevron head with a slightly concave back, tip on the line's centre. */
        fun buildHead(p: Path, x: Float, y: Float, dx: Float, dy: Float, cell: Float, scale: Float, sq: Float) {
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
    }
}
