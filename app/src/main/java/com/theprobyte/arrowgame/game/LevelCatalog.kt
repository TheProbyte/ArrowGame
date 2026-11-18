package com.theprobyte.arrowgame.game

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.random.Random

/** The fixed campaign: every level is generated deterministically from its number. */
object LevelCatalog {
    const val COUNT = 1000

    private val SHAPES = Shape.entries.filter { it != Shape.RECT }

    fun spec(level: Int): LevelSpec {
        val seed = level * 104_729L + 2_024L
        when (level) {
            1 -> return LevelSpec(seed, 3, 3, maxLen = 3, turnChance = 0.2f, layering = 0.9f)
            2 -> return LevelSpec(seed, 4, 4, maxLen = 3, turnChance = 0.25f, layering = 0.5f)
            3 -> return LevelSpec(seed, 4, 5, maxLen = 4, turnChance = 0.3f, layering = 0.4f)
            4 -> return LevelSpec(seed, 5, 5, maxLen = 4, turnChance = 0.3f, layering = 0.4f)
            5 -> return LevelSpec(seed, 5, 6, maxLen = 4, turnChance = 0.35f, layering = 0.5f)
        }
        val rnd = Random(seed)
        // 0 at the start of the campaign, 1 at the end.
        val t = ((level - 5) / (COUNT - 5f)).coerceIn(0f, 1f)
        val g = sqrt((level - 5).toDouble())
        var w = (5 + g * 0.24).roundToInt() - rnd.nextInt(2)
        if (level % 10 == 0) w += 1 // every tenth level is a bigger one
        w = w.coerceIn(5, 12)
        val aspect = 1.2 + rnd.nextDouble() * 0.35
        val h = (w * aspect).roundToInt().coerceIn(w, 18)

        val shape = if (level >= 12 && w >= 6 && rnd.nextFloat() < 0.35f) {
            SHAPES[rnd.nextInt(SHAPES.size)]
        } else Shape.RECT

        var maxLen = 3 + (level / 60).coerceAtMost(5)
        if (level % 7 == 0) maxLen += 4 // "long snake" levels for variety
        maxLen = min(maxLen, max(4, (w + h) / 2)).coerceAtMost(12)
        val turn = 0.3f + 0.3f * t + rnd.nextFloat() * 0.1f
        val layering = (0.35f + 0.6f * sqrt(t.toDouble()).toFloat() + (rnd.nextFloat() - 0.5f) * 0.15f).coerceIn(0f, 1f)
        val longAim = (0.25f + 0.7f * t).coerceIn(0f, 1f)
        return LevelSpec(seed, w, h, shape, 2, maxLen, turn, layering = layering, longAim = longAim)
    }

    fun level(level: Int): Level = LevelGenerator.generate(spec(level))

    enum class RandomSize(val label: String, val w: Int, val h: Int, val maxLen: Int) {
        SMALL("Small", 6, 8, 5),
        MEDIUM("Medium", 8, 11, 7),
        LARGE("Large", 10, 14, 9),
        HUGE("Huge", 12, 18, 12),
    }

    fun random(size: RandomSize, seed: Long): Level {
        val rnd = Random(seed)
        val shape = if (rnd.nextFloat() < 0.4f) SHAPES[rnd.nextInt(SHAPES.size)] else Shape.RECT
        val spec = LevelSpec(
            seed = seed,
            w = size.w,
            h = size.h,
            shape = shape,
            minLen = 2,
            maxLen = size.maxLen,
            turnChance = 0.35f + rnd.nextFloat() * 0.3f,
            layering = 0.6f + rnd.nextFloat() * 0.35f,
            longAim = 0.4f + rnd.nextFloat() * 0.5f,
        )
        return LevelGenerator.generate(spec)
    }
}
