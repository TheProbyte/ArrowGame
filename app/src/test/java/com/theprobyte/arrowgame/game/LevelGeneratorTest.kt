package com.theprobyte.arrowgame.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LevelGeneratorTest {

    @Test
    fun everyCampaignLevelIsSolvableAndDense() {
        var minFill = 1f
        var totalDepth = 0
        for (n in 1..LevelCatalog.COUNT) {
            val level = LevelCatalog.level(n)
            val board = Board(level)
            assertTrue("level $n has no arrows", level.arrows.isNotEmpty())
            assertTrue("level $n is not solvable", board.isSolvable())
            val cells = level.mask.count { it }
            val fill = level.arrows.sumOf { it.length }.toFloat() / cells
            minFill = minOf(minFill, fill)
            totalDepth += board.depth()
            // Arrows never overlap and stay on the board shape.
            val seen = HashSet<Int>()
            for (a in level.arrows) for (c in a.cells) {
                assertTrue("overlap in level $n", seen.add(c))
                assertTrue("off-shape cell in level $n", level.mask[c])
            }
            if (n in listOf(1, 2, 3, 10, 50, 100, 250, 500, 750, 1000)) {
                println("level $n: ${level.w}x${level.h} arrows=${level.arrows.size} fill=${"%.2f".format(fill)} depth=${board.depth()}")
            }
        }
        println("min fill = $minFill, avg depth = ${totalDepth / LevelCatalog.COUNT.toFloat()}")
        assertTrue("boards are too sparse: $minFill", minFill > 0.75f)
    }

    @Test
    fun generationIsDeterministic() {
        for (n in listOf(1, 37, 420, 999)) {
            val a = LevelCatalog.level(n)
            val b = LevelCatalog.level(n)
            assertEquals(a.arrows.size, b.arrows.size)
            a.arrows.zip(b.arrows).forEach { (x, y) ->
                assertTrue(x.cells.contentEquals(y.cells))
                assertEquals(x.dir, y.dir)
            }
        }
    }

    @Test
    fun randomLevelsAreSolvable() {
        for (size in LevelCatalog.RandomSize.entries) for (seed in 0L until 50L) {
            assertTrue(Board(LevelCatalog.random(size, seed)).isSolvable())
        }
    }

    @Test
    fun everyShapeKeepsItsFormOnBigBoards() {
        for (shape in Shape.entries) {
            val m = Shapes.mask(shape, 40, 56)
            val frac = m.count { it } / m.size.toFloat()
            if (shape == Shape.RECT) assertEquals(1f, frac, 0f)
            else assertTrue("$shape fell back to a rectangle ($frac)", frac < 0.95f)
        }
    }

    @Test
    fun difficultyScalesFast() {
        val l10 = LevelCatalog.spec(10)
        val l1000 = LevelCatalog.level(1000)
        assertTrue("level 10 should already be decently big: ${l10.w}x${l10.h}", l10.w * l10.h >= 150)
        assertTrue("level 1000 should be enormous: ${l1000.w}x${l1000.h}", l1000.w * l1000.h >= 2500)
        assertTrue("level 1000 should have hundreds of arrows: ${l1000.arrows.size}", l1000.arrows.size >= 400)
        assertTrue(Board(l1000).depth() >= 30)
        // showcase levels are shaped
        for (n in listOf(25, 50, 75, 100, 500, 1000)) assertTrue("level $n should be a shape", LevelCatalog.spec(n).shape != Shape.RECT)
    }

    @Test
    fun incrementalFreeSetMatchesBruteForce() {
        for (n in listOf(1, 7, 40, 120, 333, 1000)) {
            val level = LevelCatalog.level(n)
            val b = Board(level)
            val rnd = kotlin.random.Random(n)
            while (b.remaining > 0) {
                for (a in level.arrows.indices) {
                    assertEquals("level $n arrow $a", b.alive[a] && b.blocker(a) == null, b.canExit(a))
                }
                val free = b.freeArrows()
                val pick = free[rnd.nextInt(free.size)]
                val before = level.arrows.indices.filter { b.canExit(it) }.toSet()
                b.remove(pick)
                val after = level.arrows.indices.filter { b.canExit(it) }.toSet()
                val freedNow = (0 until b.freedCount).map { b.freed[it] }.toSet()
                assertEquals("freed list on level $n", after - before, freedNow)
            }
        }
    }
}
