package com.theprobyte.arrowgame.game

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * The fixed campaign: every level is generated deterministically from its number.
 *
 * Difficulty climbs fast: tiny tutorial boards for levels 1–5, ~13×18 by level 10,
 * ~26×36 by level 100, ~43×56 by level 500 and a 56×78 finale with ~880 arrows.
 * Within every ten levels the size swells towards a bigger "milestone" level, and every
 * 25th level is a large showcase shape.
 */
object LevelCatalog {
    const val COUNT = 1000

    private val SIMPLE_SHAPES = Shape.entries.filter { it != Shape.RECT && !it.detailed }
    private val ALL_SHAPES = Shape.entries.filter { it != Shape.RECT }
    private val SHOWCASE = Shape.entries.filter { it.detailed }

    fun spec(level: Int): LevelSpec {
        val seed = level * 104_729L + 2_024L
        when (level) {
            1 -> return LevelSpec(seed, 3, 3, maxLen = 3, turnChance = 0.2f, layering = 0.9f)
            2 -> return LevelSpec(seed, 4, 4, maxLen = 3, turnChance = 0.25f, layering = 0.6f)
            3 -> return LevelSpec(seed, 5, 5, maxLen = 4, turnChance = 0.3f, layering = 0.5f)
            4 -> return LevelSpec(seed, 5, 7, maxLen = 4, turnChance = 0.3f, layering = 0.5f)
            5 -> return LevelSpec(seed, 6, 8, maxLen = 4, turnChance = 0.35f, layering = 0.55f)
            // The finale: the biggest board in the game, packed with short arrows.
            COUNT -> return LevelSpec(seed, 56, 78, Shape.WINDOWS, minLen = 2, maxLen = 9, turnChance = 0.6f,
                layering = 0.98f, longAim = 0.95f)
        }
        val rnd = Random(seed)
        // 0 at level 6, 1 at the last level.
        val t = ((level - 6) / (COUNT - 6f)).coerceIn(0f, 1f)

        // Width climbs steeply early, then keeps growing (before the swell below):
        // ~8 at L6, ~11 at L10, ~18 at L50, ~23 at L100, ~37 at L500, ~48 at L999.
        val base = 7.5f + 40.5f * t.pow(0.42f)
        val phase = level % 10
        val swell = if (phase == 0) 1.14f else 0.86f + 0.026f * phase
        val w = (base * swell).roundToInt().coerceIn(7, 54)
        val aspect = 1.3f + rnd.nextFloat() * 0.16f
        val h = (w * aspect).roundToInt().coerceAtMost(76)

        val showcase = level % 25 == 0
        val shape = when {
            showcase -> SHOWCASE[(level / 25 + rnd.nextInt(3)) % SHOWCASE.size]
            level < 8 -> Shape.RECT
            rnd.nextFloat() < 0.28f + 0.3f * t -> {
                val pool = if (w >= 14) ALL_SHAPES else SIMPLE_SHAPES
                pool[rnd.nextInt(pool.size)]
            }
            else -> Shape.RECT
        }

        var maxLen = (3.5f + 8f * t.pow(0.6f)).roundToInt()
        if (level % 7 == 0) maxLen += 4 // "long snake" levels for variety
        maxLen = min(maxLen, max(4, (w + h) / 2)).coerceAtMost(16)
        val turn = 0.3f + 0.3f * t + rnd.nextFloat() * 0.1f
        val layering = (0.4f + 0.58f * t.pow(0.35f) + (rnd.nextFloat() - 0.5f) * 0.12f).coerceIn(0f, 1f)
        val longAim = (0.3f + 0.65f * t.pow(0.5f)).coerceIn(0f, 1f)
        return LevelSpec(seed, w, h, shape, 2, maxLen, turn, layering = layering, longAim = longAim)
    }

    fun level(level: Int): Level = LevelGenerator.generate(spec(level))

    enum class RandomSize(val label: String, val w: Int, val h: Int, val maxLen: Int) {
        SMALL("Small", 9, 13, 5),
        MEDIUM("Medium", 15, 21, 7),
        LARGE("Large", 23, 32, 9),
        HUGE("Huge", 32, 45, 11),
        GIANT("Giant", 44, 62, 13),
    }

    fun random(size: RandomSize, seed: Long): Level {
        val rnd = Random(seed)
        val pool = if (size.w >= 14) ALL_SHAPES else SIMPLE_SHAPES
        val shapeChance = if (size.w >= 23) 0.55f else 0.4f
        val shape = if (rnd.nextFloat() < shapeChance) pool[rnd.nextInt(pool.size)] else Shape.RECT
        val spec = LevelSpec(
            seed = seed,
            w = size.w,
            h = size.h,
            shape = shape,
            minLen = 2,
            maxLen = size.maxLen,
            turnChance = 0.35f + rnd.nextFloat() * 0.3f,
            layering = 0.7f + rnd.nextFloat() * 0.28f,
            longAim = 0.5f + rnd.nextFloat() * 0.45f,
        )
        return LevelGenerator.generate(spec)
    }
}
