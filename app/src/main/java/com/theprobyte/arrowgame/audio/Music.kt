package com.theprobyte.arrowgame.audio

import kotlin.math.abs
import kotlin.random.Random

/**
 * Turns play into music. Each level gets a key and a slow chord progression from its
 * seed; every escape picks a chord tone whose register follows where the arrow was
 * (higher on screen and pointing up sounds higher). The chord advances every few
 * escapes, so quick clearing naturally plays arpeggios.
 *
 * Pure Kotlin; all notes are MIDI numbers in the level's major key.
 */
class Music {
    /** MIDI note of the key's tonic (around C4). */
    var root = 60; private set
    private var progression = PROGRESSIONS[0]
    private var chord = 0
    private var inChord = 0
    private var perChord = 3
    private var last = -1
    private var rnd = Random(0)

    /** Scale degrees (semitones from the tonic) of the major key. */
    val scale = intArrayOf(0, 2, 4, 5, 7, 9, 11)

    fun start(seed: Long, arrows: Int) {
        rnd = Random(seed xor 0x5DEECE66DL)
        root = 57 + KEYS[rnd.nextInt(KEYS.size)]
        progression = PROGRESSIONS[rnd.nextInt(PROGRESSIONS.size)]
        chord = 0
        inChord = 0
        perChord = (arrows / 8).coerceIn(2, 5)
        last = -1
    }

    /** The current chord's tones, as semitones above the tonic. */
    fun currentChord(): IntArray = progression[chord]

    /** Pad voicing of the current chord, in Hz, low register. */
    fun padChord(out: FloatArray) {
        val c = currentChord()
        for (i in out.indices) {
            val semi = c[i % c.size] + if (i >= c.size) 12 else 0
            out[i] = Synth.midiToHz((root - 12 + semi).toFloat())
        }
    }

    /**
     * Note for an escaping arrow. [height] 0 (bottom) .. 1 (top) of the board,
     * [dir] 0 up, 1 right, 2 down, 3 left; long arrows sit a little lower.
     */
    fun escapeNote(height: Float, dir: Int, length: Int): Int {
        val lift = when (dir) { 0 -> 3f; 1 -> 1.5f; 2 -> -3f; else -> -1f }
        val target = root + 12 + height.coerceIn(0f, 1f) * 15f + lift - (if (length >= 7) 4f else 0f)
        val note = nearestChordTone(target, avoid = last)
        last = note
        if (++inChord >= perChord) {
            inChord = 0
            chord = (chord + 1) % progression.size
        }
        return note
    }

    private fun nearestChordTone(target: Float, avoid: Int): Int {
        val c = currentChord()
        var best = -1
        var bestD = Float.MAX_VALUE
        for (m in root + 7..root + 31) {
            val deg = ((m - root) % 12 + 12) % 12
            if (deg !in c || m == avoid) continue
            val d = abs(m - target) + rnd.nextFloat() * 1.2f // a little variety between near ties
            if (d < bestD) { bestD = d; best = m }
        }
        return best
    }

    /** Low, soft note for a bump (the chord's lowest tone, an octave down). */
    fun bumpNote(): Int {
        val c = currentChord()
        return root - 12 + c[0]
    }

    /** Two airy notes for a hint. */
    fun hintNotes(): IntArray {
        val c = currentChord()
        return intArrayOf(root + 12 + c[2 % c.size], root + 24 + c[0])
    }

    /** A rising arpeggio that resolves to the home chord (I add9). */
    fun cadence(): IntArray = intArrayOf(root, root + 12, root + 16, root + 19, root + 26, root + 28)

    companion object {
        /** Key offsets from A3: A, B♭, C, D, E♭, F (all comfortable registers). */
        private val KEYS = intArrayOf(3, 5, 0, 1, 6, 8)

        // Chords as scale-relative semitones (all diatonic to the major key).
        private val I_MAJ7 = intArrayOf(0, 4, 7, 11)
        private val I_ADD9 = intArrayOf(0, 4, 7, 2)
        private val iii7 = intArrayOf(4, 7, 11, 2)
        private val IV_MAJ7 = intArrayOf(5, 9, 0, 4)
        private val V_SUS = intArrayOf(7, 0, 2, 5)
        private val V6_SUS = intArrayOf(7, 0, 2, 4)
        private val vi7 = intArrayOf(9, 0, 4, 7)
        private val ii7 = intArrayOf(2, 5, 9, 0)

        val PROGRESSIONS = arrayOf(
            arrayOf(I_MAJ7, vi7, IV_MAJ7, V_SUS),
            arrayOf(I_ADD9, iii7, vi7, IV_MAJ7),
            arrayOf(vi7, IV_MAJ7, I_ADD9, V6_SUS),
            arrayOf(I_MAJ7, IV_MAJ7, ii7, V_SUS),
            arrayOf(IV_MAJ7, I_ADD9, vi7, V6_SUS),
        )
    }
}
