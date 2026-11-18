package com.theprobyte.arrowgame.game

/** Directions: 0 = up, 1 = right, 2 = down, 3 = left. */
object Dir {
    val DX = intArrayOf(0, 1, 0, -1)
    val DY = intArrayOf(-1, 0, 1, 0)
    fun opposite(d: Int) = (d + 2) and 3
}

/**
 * A snake-like arrow. [cells] are grid indices (y * w + x) ordered tail -> head.
 * The arrowhead sits on the last cell and points in [dir].
 */
class Arrow(val cells: IntArray, val dir: Int) {
    val head: Int get() = cells[cells.size - 1]
    val length: Int get() = cells.size
}

class Level(
    val w: Int,
    val h: Int,
    /** Cells that belong to the board shape (dots are drawn there). */
    val mask: BooleanArray,
    val arrows: List<Arrow>,
    val seed: Long,
)

/**
 * Mutable play state for a level. An arrow can leave the board when the
 * straight line from its head to the edge of the grid is empty.
 */
class Board(val level: Level) {
    val w = level.w
    val h = level.h
    val occ = IntArray(w * h) { -1 }
    val alive = BooleanArray(level.arrows.size) { true }
    var remaining = level.arrows.size
        private set

    // For each cell, the arrows whose escape line crosses it (compressed rows), so a
    // removal only re-checks arrows it could have unblocked.
    private val rayStart: IntArray
    private val rayList: IntArray
    private val free = BooleanArray(level.arrows.size)

    /** Arrows that became free with the most recent [remove] (first [freedCount] entries). */
    val freed = IntArray(level.arrows.size)
    var freedCount = 0
        private set

    init {
        level.arrows.forEachIndexed { i, a -> a.cells.forEach { occ[it] = i } }
        val counts = IntArray(w * h + 1)
        for (a in level.arrows) {
            var c = step(a.head, a.dir)
            while (c >= 0) { counts[c + 1]++; c = step(c, a.dir) }
        }
        for (i in 1..w * h) counts[i] += counts[i - 1]
        rayStart = counts
        rayList = IntArray(counts[w * h])
        val fill = counts.copyOf()
        level.arrows.forEachIndexed { i, a ->
            var c = step(a.head, a.dir)
            while (c >= 0) { rayList[fill[c]++] = i; c = step(c, a.dir) }
        }
        for (i in level.arrows.indices) free[i] = blocker(i) == null
    }

    fun step(c: Int, d: Int): Int {
        val x = c % w + Dir.DX[d]
        val y = c / w + Dir.DY[d]
        return if (x in 0 until w && y in 0 until h) y * w + x else -1
    }

    /**
     * Returns null if arrow [a] can escape, otherwise a pair of
     * (blocking arrow index, distance in cells from the head to the blocker).
     */
    fun blocker(a: Int): Pair<Int, Int>? {
        val arrow = level.arrows[a]
        var c = step(arrow.head, arrow.dir)
        var dist = 1
        while (c >= 0) {
            val o = occ[c]
            if (o >= 0 && o != a) return o to dist
            c = step(c, arrow.dir)
            dist++
        }
        return null
    }

    private fun clearAhead(a: Int): Boolean {
        val arrow = level.arrows[a]
        var c = step(arrow.head, arrow.dir)
        while (c >= 0) {
            val o = occ[c]
            if (o >= 0 && o != a) return false
            c = step(c, arrow.dir)
        }
        return true
    }

    /** O(1): kept up to date incrementally. */
    fun canExit(a: Int) = alive[a] && free[a]

    fun remove(a: Int) {
        freedCount = 0
        if (!alive[a]) return
        alive[a] = false
        free[a] = false
        remaining--
        val cells = level.arrows[a].cells
        for (c in cells) if (occ[c] == a) occ[c] = -1
        for (c in cells) {
            for (k in rayStart[c] until rayStart[c + 1]) {
                val b = rayList[k]
                if (alive[b] && !free[b] && clearAhead(b)) {
                    free[b] = true
                    freed[freedCount++] = b
                }
            }
        }
    }

    fun freeArrows(): List<Int> = level.arrows.indices.filter { canExit(it) }

    /** Greedy solve. Removing arrows only ever frees space, so greedy is complete. */
    fun isSolvable(): Boolean {
        val copy = Board(level)
        for (i in alive.indices) if (!alive[i]) copy.remove(i)
        while (copy.remaining > 0) {
            val free = copy.freeArrows()
            if (free.isEmpty()) return false
            free.forEach { copy.remove(it) }
        }
        return true
    }

    /** Number of "waves" of simultaneous removals needed: a rough difficulty measure. */
    fun depth(): Int {
        val copy = Board(level)
        var waves = 0
        while (copy.remaining > 0) {
            val free = copy.freeArrows()
            if (free.isEmpty()) return -1
            free.forEach { copy.remove(it) }
            waves++
        }
        return waves
    }
}
