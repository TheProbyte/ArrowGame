package com.theprobyte.arrowgame.render

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/**
 * Zoom + pan with physical feel: rubber-banding past the limits, momentum flings that
 * bounce softly off the edges, and critically damped springs for every settle.
 *
 * screen = world * zoom + (tx, ty). The board occupies [boardX, boardX + boardW] ×
 * [boardY, boardY + boardH] in world space and fits the view at zoom 1.
 */
class Camera {
    var zoom = 1f; private set
    var tx = 0f; private set
    var ty = 0f; private set

    // Layout
    private var viewW = 1f
    private var viewH = 1f
    private var boardX = 0f
    private var boardY = 0f
    private var boardW = 1f
    private var boardH = 1f
    private var pad = 0f
    var maxZoom = 1f; private set

    // Motion
    private enum class Mode { IDLE, DRAG, PINCH, FLING, SETTLE }
    private var mode = Mode.IDLE
    private var vx = 0f
    private var vy = 0f
    private var rawZoom = 1f
    private var focusX = 0f
    private var focusY = 0f
    private val target = FloatArray(3)
    private var vz = 0f
    private var vtx = 0f
    private var vty = 0f
    /** Spring stiffness for settles; lower values feel softer. */
    var settleOmega = 17f

    fun layout(viewW: Float, viewH: Float, boardX: Float, boardY: Float, boardW: Float, boardH: Float, pad: Float, maxZoom: Float) {
        this.viewW = viewW; this.viewH = viewH
        this.boardX = boardX; this.boardY = boardY; this.boardW = boardW; this.boardH = boardH
        this.pad = pad; this.maxZoom = maxZoom
        zoom = 1f; rawZoom = 1f; tx = 0f; ty = 0f
        mode = Mode.IDLE
    }

    val isMoving get() = mode == Mode.FLING || mode == Mode.SETTLE

    // ------------------------------------------------------------- limits

    /** Allowed range for the board's leading edge on screen along one axis. */
    private fun range(view: Float, board: Float, z: Float, out: FloatArray, i: Int) {
        val ramp = ((z - 1f) / 0.6f).coerceIn(0f, 1f)
        val margin = pad + view * 0.34f * ramp
        val sized = board * z
        val centred = (view - sized) / 2f
        out[i] = min(view - margin - sized, centred)
        out[i + 1] = max(margin, centred)
    }

    private val lim = FloatArray(4)

    private fun limits(z: Float) {
        range(viewW, boardW, z, lim, 0)
        range(viewH, boardH, z, lim, 2)
    }

    private fun clampPan(z: Float, x: Float, y: Float, out: FloatArray) {
        limits(z)
        out[1] = (x + boardX * z).coerceIn(lim[0], lim[1]) - boardX * z
        out[2] = (y + boardY * z).coerceIn(lim[2], lim[3]) - boardY * z
    }

    // ------------------------------------------------------------- gestures

    fun beginDrag() {
        mode = Mode.DRAG
        vx = 0f; vy = 0f
    }

    /** Pans by a finger delta; resists progressively past the limits. */
    fun dragBy(dx: Float, dy: Float) {
        limits(zoom)
        tx += resist(dx, tx + boardX * zoom, lim[0], lim[1], viewW)
        ty += resist(dy, ty + boardY * zoom, lim[2], lim[3], viewH)
    }

    private fun resist(delta: Float, edge: Float, lo: Float, hi: Float, view: Float): Float {
        val over = when {
            edge > hi && delta > 0 -> edge - hi
            edge < lo && delta < 0 -> lo - edge
            else -> return delta
        }
        return delta * 0.5f / (1f + over / (view * 0.1f))
    }

    /** Finger lifted with velocity (px/s). */
    fun fling(velX: Float, velY: Float) {
        vx = velX; vy = velY
        mode = Mode.FLING
    }

    fun beginPinch(fx: Float, fy: Float) {
        mode = Mode.PINCH
        rawZoom = zoom
        focusX = fx; focusY = fy
    }

    /** Applies a pinch step; zoom stretches with resistance past [1, maxZoom]. */
    fun pinchBy(scale: Float, fx: Float, fy: Float) {
        rawZoom *= scale
        val z = rubberZoom(rawZoom)
        // keep the content under the fingers' midpoint, and follow the midpoint as it moves
        tx = fx - (focusX - tx) * (z / zoom)
        ty = fy - (focusY - ty) * (z / zoom)
        zoom = z
        focusX = fx; focusY = fy
    }

    private fun rubberZoom(raw: Float): Float = when {
        raw > maxZoom -> maxZoom * (1f + ln(raw / maxZoom) * 0.22f)
        raw < 1f -> 1f - (1f - raw) * 0.28f
        else -> raw
    }

    /** Ends a pinch: springs back inside the zoom and pan limits. */
    fun endPinch() = settleTo(zoom.coerceIn(1f, maxZoom), focusX, focusY)

    /** Springs to [z] keeping the point under (fx, fy) in place where possible. */
    fun settleTo(z: Float, fx: Float, fy: Float) {
        val nz = z.coerceIn(1f, maxZoom)
        target[0] = nz
        clampPan(nz, fx - (fx - tx) * (nz / zoom), fy - (fy - ty) * (nz / zoom), target)
        vz = 0f; vtx = 0f; vty = 0f
        mode = Mode.SETTLE
    }

    fun reset() = settleTo(1f, viewW / 2f, viewH / 2f)

    /** Springs so that world point (wx, wy) sits in the middle of the view at zoom [z]. */
    fun settleToCenter(z: Float, wx: Float, wy: Float) {
        val nz = z.coerceIn(1f, maxZoom)
        target[0] = nz
        clampPan(nz, viewW / 2f - wx * nz, viewH / 2f - wy * nz, target)
        vz = 0f; vtx = 0f; vty = 0f
        mode = Mode.SETTLE
    }

    /** Zoom that fits a world rectangle (with [margin]) into the view. */
    fun zoomToFit(w: Float, h: Float, margin: Float): Float =
        min(viewW / (w + 2 * margin), viewH / (h + 2 * margin)).coerceIn(1f, maxZoom)

    /** True if world point (wx, wy) is on screen, at least [inset] px from the edges. */
    fun isVisible(wx: Float, wy: Float, inset: Float): Boolean {
        val sx = wx * zoom + tx
        val sy = wy * zoom + ty
        return sx >= inset && sx <= viewW - inset && sy >= inset && sy <= viewH - inset
    }

    /** Immediately zooms around a point (clamped, no animation). */
    fun zoomAroundNow(z: Float, fx: Float, fy: Float) {
        val nz = z.coerceIn(1f, maxZoom)
        tx = fx - (fx - tx) * (nz / zoom)
        ty = fy - (fy - ty) * (nz / zoom)
        zoom = nz
        val out = FloatArray(3)
        clampPan(zoom, tx, ty, out)
        tx = out[1]; ty = out[2]
        mode = Mode.IDLE
    }

    /** True when the content is outside its resting limits (e.g. right after a drag). */
    private fun outOfBounds(): Boolean {
        if (zoom < 1f || zoom > maxZoom) return true
        limits(zoom)
        val ex = tx + boardX * zoom
        val ey = ty + boardY * zoom
        return ex < lim[0] - 0.5f || ex > lim[1] + 0.5f || ey < lim[2] - 0.5f || ey > lim[3] + 0.5f
    }

    // ------------------------------------------------------------- simulation

    /** Advances the simulation by [dt] seconds. Returns true while still moving. */
    fun step(dt: Float): Boolean {
        var remaining = dt.coerceIn(0f, 0.05f)
        while (remaining > 0f) {
            val h = min(remaining, 0.008f)
            remaining -= h
            when (mode) {
                Mode.FLING -> stepFling(h)
                Mode.SETTLE -> stepSettle(h)
                else -> return false
            }
        }
        return isMoving
    }

    private fun stepFling(h: Float) {
        limits(zoom)
        val bx = boardX * zoom
        val by = boardY * zoom
        vx = axisFling(tx + bx, vx, lim[0], lim[1], h)
        vy = axisFling(ty + by, vy, lim[2], lim[3], h)
        tx += vx * h
        ty += vy * h
        if (abs(vx) < 8f && abs(vy) < 8f) {
            if (outOfBounds()) settleTo(zoom, viewW / 2f, viewH / 2f) else mode = Mode.IDLE
        }
    }

    /** Friction inside the limits; a stiff, damped spring pulls back from outside. */
    private fun axisFling(edge: Float, v: Float, lo: Float, hi: Float, h: Float): Float {
        val over = when {
            edge < lo -> edge - lo
            edge > hi -> edge - hi
            else -> 0f
        }
        return if (over == 0f) v * exp(-3.2f * h)
        else {
            val w = 18f
            v + (-w * w * over - 2f * w * v) * h
        }
    }

    private fun stepSettle(h: Float) {
        val w = settleOmega
        vz += (-w * w * (zoom - target[0]) - 2 * w * vz) * h
        vtx += (-w * w * (tx - target[1]) - 2 * w * vtx) * h
        vty += (-w * w * (ty - target[2]) - 2 * w * vty) * h
        zoom += vz * h
        tx += vtx * h
        ty += vty * h
        if (abs(zoom - target[0]) < 0.0005f && abs(tx - target[1]) < 0.3f && abs(ty - target[2]) < 0.3f &&
            abs(vtx) < 5f && abs(vty) < 5f
        ) {
            zoom = target[0]; tx = target[1]; ty = target[2]
            mode = Mode.IDLE
        }
    }

    /** Called when a drag ends without momentum. */
    fun release() {
        mode = Mode.IDLE
        if (outOfBounds()) settleTo(zoom, viewW / 2f, viewH / 2f)
    }
}
