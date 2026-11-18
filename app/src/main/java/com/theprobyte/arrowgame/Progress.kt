package com.theprobyte.arrowgame

import android.content.Context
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
