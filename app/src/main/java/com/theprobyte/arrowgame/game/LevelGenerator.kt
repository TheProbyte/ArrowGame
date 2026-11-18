package com.theprobyte.arrowgame.game

import kotlin.math.PI
import kotlin.math.abs
import kotlin.random.Random

enum class Shape {
    RECT, DIAMOND, CIRCLE, SQUIRCLE, HEART, CROSS, HOURGLASS, RING, ARCH,
    // Shapes that need a big board to read well.
    STAR, HEXAGON, FRAME, WINDOWS, BEADS, ARROW, WAVE;

    /** True for shapes that only look right with plenty of cells. */
    val detailed get() = ordinal >= STAR.ordinal || this == HEART
}

data class LevelSpec(
    val seed: Long,
    val w: Int,
    val h: Int,
    val shape: Shape = Shape.RECT,
    val minLen: Int = 2,
    val maxLen: Int = 4,
    /** Chance an arrow's body turns at each step while it grows. */
    val turnChance: Float = 0.35f,
    val targetFill: Float = 0.97f,
    /**
     * 0 = arrows placed in random order (easy, shallow), 1 = placed from the
     * center outwards so outer arrows trap inner ones (deep, harder).
     */
    val layering: Float = 0.5f,
    /** Chance an arrow prefers to face the long way across the board (more crossings). */
    val longAim: Float = 0.5f,
)

object Shapes {
    fun mask(shape: Shape, w: Int, h: Int): BooleanArray {
        val m = BooleanArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val nx = (x + 0.5) / w * 2 - 1
            val ny = (y + 0.5) / h * 2 - 1
            val r2 = nx * nx + ny * ny
            m[y * w + x] = when (shape) {
                Shape.RECT -> true
                Shape.DIAMOND -> abs(nx) + abs(ny) <= 1.12
                Shape.CIRCLE -> r2 <= 1.1
                Shape.SQUIRCLE -> nx * nx * nx * nx + ny * ny * ny * ny <= 0.85
                Shape.HEART -> {
                    val hx = nx * 1.2
                    val hy = -ny * 1.25 + 0.1
                    val q = hx * hx + hy * hy - 1
                    q * q * q - hx * hx * hy * hy * hy <= 0
                }
                Shape.CROSS -> abs(nx) <= 0.45 || abs(ny) <= 0.45
                Shape.HOURGLASS -> abs(nx) <= abs(ny) * 0.85 + 0.32
                Shape.RING -> r2 <= 1.1 && r2 >= 0.2
                Shape.ARCH -> !(ny > 0.1 && abs(nx) < 0.36)
                Shape.STAR -> {
                    // five points, one straight up
                    val phi = kotlin.math.atan2(ny, nx) + PI / 2
                    kotlin.math.sqrt(r2) <= 0.74 + 0.30 * kotlin.math.cos(5 * phi)
                }
                Shape.HEXAGON -> abs(nx) <= 0.95 && abs(ny) + abs(nx) * 0.55 <= 1.02
                Shape.FRAME -> maxOf(abs(nx), abs(ny)) >= 0.42
                Shape.WINDOWS -> {
                    // a board with four square windows cut out
                    val wx = abs(abs(nx) - 0.48)
                    val wy = abs(abs(ny) - 0.48)
                    !(wx < 0.2 && wy < 0.17)
                }
                Shape.BEADS -> {
                    // three overlapping discs stacked vertically
                    var inside = false
                    for (cy in doubleArrayOf(-0.62, 0.0, 0.62)) {
                        val dy = (ny - cy) * 1.55
                        if (nx * nx + dy * dy <= 0.8) inside = true
                    }
                    inside
                }
                Shape.ARROW -> if (ny < -0.05) abs(nx) <= (ny + 1.05) * 1.0 else abs(nx) <= 0.4
                Shape.WAVE -> abs(nx - 0.42 * kotlin.math.sin(ny * PI * 1.6)) <= 0.52
            }
        }
        if (m.count { it } < w * h * 0.3) m.fill(true) // degenerate (tiny board): use the full rectangle
        return m
    }
}

/**
 * Builds puzzles that are always solvable.
 *
 * Arrows are added one at a time; each new arrow's head must have a clear
 * straight line to the edge of the grid *at the moment it is added*. Playing
 * the arrows in reverse insertion order therefore always works: when an arrow
 * is removed, only arrows that were inserted before it remain, and none of
 * those were in its way.
 */
object LevelGenerator {

    fun generate(spec: LevelSpec): Level {
        val mask = Shapes.mask(spec.shape, spec.w, spec.h)
        val cellCount = mask.count { it }
        // Try a few layouts; keep the deepest (hardest) one that is well filled.
        var best: Level? = null
        var bestScore = Float.NEGATIVE_INFINITY
        for (attempt in 0 until 6) {
            val lvl = attempt(spec, mask, Random(spec.seed * 1_000_003L + attempt * 7919L))
            val fill = lvl.arrows.sumOf { it.length }.toFloat() / cellCount
            val depth = Board(lvl).depth()
            val score = depth + (if (fill >= spec.targetFill - 0.05f) 100f else 0f) + fill
            if (score > bestScore) {
                best = lvl
                bestScore = score
            }
        }
        return best!!
    }

    private fun attempt(spec: LevelSpec, mask: BooleanArray, rng: Random): Level {
        val w = spec.w
        val h = spec.h
        val n = w * h
        val occ = IntArray(n) { -1 }
        // Highest insertion index of any arrow whose escape line crosses this cell.
        val rayMax = IntArray(n) { -1 }
        val paths = ArrayList<MutableList<Int>>() // head first
        val dirs = ArrayList<Int>()

        fun step(c: Int, d: Int): Int {
            val x = c % w + Dir.DX[d]
            val y = c / w + Dir.DY[d]
            return if (x in 0 until w && y in 0 until h) y * w + x else -1
        }

        fun rayClear(c: Int, d: Int): Boolean {
            var k = step(c, d)
            while (k >= 0) {
                if (occ[k] >= 0) return false
                k = step(k, d)
            }
            return true
        }

        val cellsInShape = (0 until n).filter { mask[it] }
        val cxm = (w - 1) / 2f
        val cym = (h - 1) / 2f
        val maxD = kotlin.math.sqrt(cxm * cxm + cym * cym).coerceAtLeast(1f)
        val dirOrder = intArrayOf(0, 1, 2, 3)
        var added = true
        while (added) {
            added = false
            val keys = HashMap<Int, Float>(cellsInShape.size * 2)
            for (c in cellsInShape) {
                val dx = c % w - cxm
                val dy = c / w - cym
                val dist = kotlin.math.sqrt(dx * dx + dy * dy) / maxD
                keys[c] = dist * spec.layering + rng.nextFloat() * (1f - spec.layering)
            }
            val order = cellsInShape.sortedBy { keys[it] }
            for (c in order) {
                if (occ[c] >= 0) continue
                dirOrder.shuffle(rng)
                if (rng.nextFloat() < spec.longAim) {
                    val x = c % w
                    val y = c / w
                    val reach = intArrayOf(y, w - 1 - x, h - 1 - y, x)
                    dirOrder.sortedByDescending { reach[it] }.forEachIndexed { i, d -> dirOrder[i] = d }
                }
                for (d in dirOrder) {
                    if (!rayClear(c, d)) continue
                    val back = Dir.opposite(d)
                    val neck = step(c, back)
                    if (neck < 0 || !mask[neck] || occ[neck] >= 0) continue

                    val ray = HashSet<Int>()
                    var k = step(c, d)
                    while (k >= 0) {
                        ray.add(k); k = step(k, d)
                    }

                    val path = mutableListOf(c, neck)
                    val inPath = hashSetOf(c, neck)
                    val target = rng.nextInt(spec.minLen, spec.maxLen + 1)
                    var cur = neck
                    var curDir = back
                    val opts = IntArray(3)
                    while (path.size < target) {
                        var count = 0
                        var straightOk = false
                        for (nd in 0..3) {
                            if (nd == Dir.opposite(curDir)) continue
                            val q = step(cur, nd)
                            if (q < 0 || !mask[q] || occ[q] >= 0 || q in inPath || q in ray) continue
                            opts[count++] = nd
                            if (nd == curDir) straightOk = true
                        }
                        if (count == 0) break
                        val nd = if (straightOk && rng.nextFloat() >= spec.turnChance) curDir
                        else opts[rng.nextInt(count)]
                        cur = step(cur, nd)
                        curDir = nd
                        path.add(cur)
                        inPath.add(cur)
                    }

                    val idx = paths.size
                    for (p in path) occ[p] = idx
                    for (r in ray) rayMax[r] = idx
                    paths.add(path)
                    dirs.add(d)
                    added = true
                    break
                }
            }
        }

        // Fill leftover holes by growing tails into them, when that cannot block
        // any arrow that must leave before the grown one.
        var changed = true
        while (changed) {
            changed = false
            for (c in 0 until n) {
                if (!mask[c] || occ[c] >= 0) continue
                for (d in 0..3) {
                    val q = step(c, d)
                    if (q < 0) continue
                    val a = occ[q]
                    if (a < 0) continue
                    val p = paths[a]
                    if (p.last() != q) continue
                    if (rayMax[c] >= a) continue
                    if (p.size >= spec.maxLen + 3) continue
                    p.add(c)
                    occ[c] = a
                    changed = true
                    break
                }
            }
        }

        val arrows = paths.mapIndexed { i, p -> Arrow(p.asReversed().toIntArray(), dirs[i]) }
        return Level(w, h, mask, arrows, spec.seed)
    }
}
