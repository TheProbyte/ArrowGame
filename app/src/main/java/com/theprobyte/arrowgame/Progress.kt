package com.theprobyte.arrowgame

import android.content.Context
import com.theprobyte.arrowgame.game.Level
import com.theprobyte.arrowgame.game.LevelCatalog

/** Per-level state: '0' = unsolved, '1' = solved, '2' = solved with no bumps. */
class Progress(context: Context) {
    private val prefs = context.getSharedPreferences("progress", Context.MODE_PRIVATE)
    private val states: CharArray =
        (prefs.getString("states", "") ?: "").padEnd(LevelCatalog.COUNT, '0').take(LevelCatalog.COUNT).toCharArray()

    fun state(level: Int): Char = states[level - 1]
    fun isSolved(level: Int) = state(level) != '0'
    fun isUnlocked(level: Int) = level == 1 || isSolved(level - 1) || isSolved(level)

    fun complete(level: Int, perfect: Boolean) {
        val now = if (perfect) '2' else '1'
        if (now > states[level - 1]) states[level - 1] = now
        prefs.edit().putString("states", String(states)).apply()
    }

    /** First unsolved level (the one "Play" continues from). */
    fun currentLevel(): Int {
        val i = states.indexOf('0')
        return if (i < 0) LevelCatalog.COUNT else i + 1
    }

    // ------------------------------------------------------- mid-level progress

    /**
     * A level left part-way: which arrows were already cleared and the bumps so far.
     * [fingerprint] guards against a saved board no longer matching the level's layout.
     */
    class Partial(val fingerprint: Int, val total: Int, val bumps: Int, val removed: IntArray) {
        val fraction get() = if (total == 0) 0f else removed.size / total.toFloat()

        fun encode() = "$fingerprint|$total|$bumps|" + removed.joinToString(",")

        fun matches(level: Level) = fingerprint == fingerprint(level) && total == level.arrows.size

        companion object {
            fun decode(s: String?): Partial? {
                if (s.isNullOrEmpty()) return null
                val parts = s.split('|')
                if (parts.size != 4) return null
                val removed = if (parts[3].isEmpty()) IntArray(0)
                else parts[3].split(',').mapNotNull { it.toIntOrNull() }.toIntArray()
                return Partial(parts[0].toIntOrNull() ?: return null, parts[1].toIntOrNull() ?: return null,
                    parts[2].toIntOrNull() ?: 0, removed)
            }

            /** A cheap signature of a board's layout. */
            fun fingerprint(level: Level): Int {
                var h = level.w * 31 + level.h
                for (a in level.arrows) h = h * 31 + a.head * 7 + a.dir * 3 + a.length
                return h
            }
        }
    }

    fun partial(level: Int): Partial? = Partial.decode(prefs.getString("partial_$level", null))

    fun savePartial(level: Int, p: Partial) = prefs.edit().putString("partial_$level", p.encode()).apply()

    fun clearPartial(level: Int) = prefs.edit().remove("partial_$level").apply()

    /** A random puzzle left part-way: its size, seed and progress. */
    fun randomPartial(): Triple<Int, Long, Partial>? {
        val s = prefs.getString("partial_random", null) ?: return null
        val head = s.split('#')
        if (head.size != 3) return null
        val size = head[0].toIntOrNull() ?: return null
        val seed = head[1].toLongOrNull() ?: return null
        val p = Partial.decode(head[2]) ?: return null
        return Triple(size, seed, p)
    }

    fun saveRandomPartial(size: Int, seed: Long, p: Partial) =
        prefs.edit().putString("partial_random", "$size#$seed#${p.encode()}").apply()

    fun clearRandomPartial() = prefs.edit().remove("partial_random").apply()

    /** The game that was on screen when the app was left ("level:N" or "random"), to reopen it. */
    var resume: String?
        get() = prefs.getString("resume", null)
        set(v) = prefs.edit().apply { if (v == null) remove("resume") else putString("resume", v) }.apply()

    fun solvedCount() = states.count { it != '0' }
    fun perfectCount() = states.count { it == '2' }

    var haptics: Boolean
        get() = prefs.getBoolean("haptics", true)
        set(v) = prefs.edit().putBoolean("haptics", v).apply()

    /** Sound effects volume 0..1 (players who had sound switched off keep it off). */
    var effectsVolume: Float
        get() = prefs.getFloat("effectsVolume", if (prefs.getBoolean("sound", true)) 0.8f else 0f)
        set(v) = prefs.edit().putFloat("effectsVolume", v).apply()

    /** Ambient pad volume 0..1; off by default. */
    var ambienceVolume: Float
        get() = prefs.getFloat("ambienceVolume", 0f)
        set(v) = prefs.edit().putFloat("ambienceVolume", v).apply()

    var debugOverlay: Boolean
        get() = prefs.getBoolean("debugOverlay", false)
        set(v) = prefs.edit().putBoolean("debugOverlay", v).apply()

    var reduceMotion: Boolean
        get() = prefs.getBoolean("reduceMotion", false)
        set(v) = prefs.edit().putBoolean("reduceMotion", v).apply()

    var randomSolved: Int
        get() = prefs.getInt("randomSolved", 0)
        set(v) = prefs.edit().putInt("randomSolved", v).apply()
}
