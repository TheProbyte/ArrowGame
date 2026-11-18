package com.theprobyte.arrowgame.render

import android.graphics.Path
import android.graphics.RectF
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * An arrow's centre line in world pixels: straight runs joined by rounded bends,
 * parameterised by arc length `s` (0 = tail, [length] = head). Past the head it
 * continues straight along (dx, dy) forever (the escape line); before the tail it
 * extends straight backwards, which lets the exit "anticipation" pull back slightly.
 *
 * Built once per level layout; sampling and path building never allocate.
 */
class ArrowShape(xs: FloatArray, ys: FloatArray, radius: Float, val dx: Float, val dy: Float) {

    private var count = 0
    private val isArc: BooleanArray
    private val segStart: FloatArray
    private val segLen: FloatArray
    // Line: (ax, ay) -> (bx, by). Arc: centre (ax, ay), start angle a0, signed sweep.
    private val ax: FloatArray
    private val ay: FloatArray
    private val bx: FloatArray
    private val by: FloatArray
    private val a0: FloatArray
    private val sweep: FloatArray
    private val r = radius

    /** Arc length from tail to head. */
    val length: Float
    val tailX = xs[0]
    val tailY = ys[0]
    val headX = xs[xs.size - 1]
    val headY = ys[ys.size - 1]
    private val tailDx: Float
    private val tailDy: Float

    private val oval = RectF()

    init {
        val m = xs.size
        val cap = 2 * m
        isArc = BooleanArray(cap); segStart = FloatArray(cap); segLen = FloatArray(cap)
        ax = FloatArray(cap); ay = FloatArray(cap); bx = FloatArray(cap); by = FloatArray(cap)
        a0 = FloatArray(cap); sweep = FloatArray(cap)

        var curX = xs[0]
        var curY = ys[0]
        var s = 0f
        for (i in 1 until m) {
            val ux = sign(xs[i] - xs[i - 1])
            val uy = sign(ys[i] - ys[i - 1])
            val corner = i < m - 1 && run {
                val vx = sign(xs[i + 1] - xs[i])
                val vy = sign(ys[i + 1] - ys[i])
                vx != ux || vy != uy
            }
            if (!corner) {
                if (i == m - 1) s = addLine(curX, curY, xs[i], ys[i], s)
                continue // collinear: keep extending the same straight run
            }
            val vx = sign(xs[i + 1] - xs[i])
            val vy = sign(ys[i + 1] - ys[i])
            val sx = xs[i] - ux * r
            val sy = ys[i] - uy * r
            s = addLine(curX, curY, sx, sy, s)
            val cx = sx + vx * r
            val cy = sy + vy * r
            val start = atan2(sy - cy, sx - cx)
            val ex = xs[i] + vx * r
            val ey = ys[i] + vy * r
            var sw = atan2(ey - cy, ex - cx) - start
            while (sw > PI) sw -= (2 * PI).toFloat()
            while (sw < -PI) sw += (2 * PI).toFloat()
            isArc[count] = true; segStart[count] = s; segLen[count] = r * kotlin.math.abs(sw)
            ax[count] = cx; ay[count] = cy; a0[count] = start; sweep[count] = sw
            s += segLen[count]; count++
            curX = ex; curY = ey
        }
        length = s
        tailDx = sign(xs[1] - xs[0])
        tailDy = sign(ys[1] - ys[0])
    }

    private fun addLine(x0: Float, y0: Float, x1: Float, y1: Float, s: Float): Float {
        val l = hypot(x1 - x0, y1 - y0)
        if (l < 1e-4f) return s
        isArc[count] = false; segStart[count] = s; segLen[count] = l
        ax[count] = x0; ay[count] = y0; bx[count] = x1; by[count] = y1
        count++
        return s + l
    }

    private fun sign(v: Float) = if (v > 1e-3f) 1f else if (v < -1e-3f) -1f else 0f

    /** Writes position (out[0], out[1]) and unit tangent (out[2], out[3]) at arc length [s]. */
    fun sample(s: Float, out: FloatArray) {
        if (s <= 0f) {
            out[0] = tailX + tailDx * s; out[1] = tailY + tailDy * s
            out[2] = tailDx; out[3] = tailDy
            return
        }
        if (s >= length) {
            val e = s - length
            out[0] = headX + dx * e; out[1] = headY + dy * e
            out[2] = dx; out[3] = dy
            return
        }
        val k = find(s)
        val t = s - segStart[k]
        if (!isArc[k]) {
            val f = t / segLen[k]
            out[0] = ax[k] + (bx[k] - ax[k]) * f
            out[1] = ay[k] + (by[k] - ay[k]) * f
            out[2] = (bx[k] - ax[k]) / segLen[k]
            out[3] = (by[k] - ay[k]) / segLen[k]
        } else {
            val ang = a0[k] + sweep[k] * (t / segLen[k])
            val c = cos(ang)
            val sn = sin(ang)
            out[0] = ax[k] + r * c
            out[1] = ay[k] + r * sn
            val dir = if (sweep[k] > 0) 1f else -1f
            out[2] = -sn * dir
            out[3] = c * dir
        }
    }

    private fun find(s: Float): Int {
        var k = 0
        while (k < count - 1 && segStart[k + 1] <= s) k++
        return k
    }

    /**
     * Appends the part of the line between arc lengths [from] and [to] to [path]
     * (starting a new contour). [scratch] needs 4 floats.
     */
    fun appendTo(path: Path, from: Float, to: Float, scratch: FloatArray) {
        if (to <= from) return
        sample(from, scratch)
        path.moveTo(scratch[0], scratch[1])
        if (from < 0f) {
            val end = minOf(to, 0f)
            sample(end, scratch); path.lineTo(scratch[0], scratch[1])
        }
        val lo = maxOf(from, 0f)
        val hi = minOf(to, length)
        if (hi > lo) {
            var k = find(lo)
            while (k < count && segStart[k] < hi) {
                val a = maxOf(lo, segStart[k])
                val b = minOf(hi, segStart[k] + segLen[k])
                if (b > a) {
                    if (!isArc[k]) {
                        val f = (b - segStart[k]) / segLen[k]
                        path.lineTo(ax[k] + (bx[k] - ax[k]) * f, ay[k] + (by[k] - ay[k]) * f)
                    } else {
                        val angA = a0[k] + sweep[k] * ((a - segStart[k]) / segLen[k])
                        val angB = a0[k] + sweep[k] * ((b - segStart[k]) / segLen[k])
                        oval.set(ax[k] - r, ay[k] - r, ax[k] + r, ay[k] + r)
                        path.arcTo(oval, deg(angA), deg(angB - angA), false)
                    }
                }
                k++
            }
        }
        if (to > length) {
            sample(to, scratch)
            path.lineTo(scratch[0], scratch[1])
        }
    }

    private fun deg(rad: Float) = (rad * 180.0 / PI).toFloat()
}
