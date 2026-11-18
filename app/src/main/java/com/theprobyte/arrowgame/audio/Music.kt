package com.theprobyte.arrowgame.audio

import kotlin.math.abs
import kotlin.random.Random

/**
 * Turns play into music. Each level gets a key, an instrument and a slow chord
 * progression from its seed; the chord colours deepen as the campaign goes on.
 * Every escape picks a chord tone whose register follows where the arrow was (higher
 * on screen and pointing up sounds higher); quick runs of escapes walk up the chord.
 * The chord advances every few escapes, so fast clearing naturally plays arpeggios.
 *
 * Pure Kotlin; all notes are MIDI numbers in the level's major key.
 */
class Music {
    /** MIDI note of the key's tonic (around C4). */
    var root = 60; private set
    /** The melody instrument for this level. */
    var timbre = Synth.Timbre.KALIMBA; private set
    private var progression = EARLY[0]
    private var chord = 0
    private var inChord = 0
    private var perChord = 3
    private var last = -1
    private var rnd = Random(0)

    /** Scale degrees (semitones from the tonic) of the major key. */
    val scale = intArrayOf(0, 2, 4, 5, 7, 9, 11)

    fun start(seed: Long, arrows: Int, progress: Float = 0f, showcase: Boolean = false) {
        rnd = Random(seed xor 0x5DEECE66DL)
        root = if (showcase) 57 + 4 else 57 + KEYS[rnd.nextInt(KEYS.size)]
        val pool = when {
            showcase -> SHOWCASE
            progress < 0.25f -> EARLY
            progress < 0.65f -> MIDDLE
            else -> LATE
        }
        progression = pool[rnd.nextInt(pool.size)]
        timbre = when {
            showcase -> if (rnd.nextBoolean()) Synth.Timbre.BELL else Synth.Timbre.MUSIC_BOX
            progress < 0.01f -> Synth.Timbre.KALIMBA
            else -> TIMBRES[rnd.nextInt(TIMBRES.size)]
        }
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

    private fun isChordTone(m: Int): Boolean {
        val deg = ((m - root) % 12 + 12) % 12
        return deg in currentChord()
    }

    /**
     * Note for an escaping arrow. [height] 0 (bottom) .. 1 (top) of the board,
     * [dir] 0 up, 1 right, 2 down, 3 left; long arrows sit a little lower. During a
     * [flow] run (quick successive escapes) notes walk up the chord instead.
     */
    fun escapeNote(height: Float, dir: Int, length: Int, flow: Int = 0): Int {
        val note = if (flow > 0 && last >= 0) {
            var m = last + 1
            while (m <= HIGH + root && !isChordTone(m)) m++
            if (m > HIGH + root) nearestChordTone(root + 14f, avoid = last) else m
        } else {
            val lift = when (dir) { 0 -> 3f; 1 -> 1.5f; 2 -> -3f; else -> -1f }
            val target = root + 12 + height.coerceIn(0f, 1f) * 15f + lift - (if (length >= 7) 4f else 0f)
            nearestChordTone(target, avoid = last)
        }
        last = note
        if (++inChord >= perChord) {
            inChord = 0
            chord = (chord + 1) % progression.size
        }
        return note
    }

    private fun nearestChordTone(target: Float, avoid: Int): Int {
        var best = -1
        var bestD = Float.MAX_VALUE
        for (m in root + LOW..root + HIGH) {
            if (!isChordTone(m) || m == avoid) continue
            val d = abs(m - target) + rnd.nextFloat() * 1.2f // a little variety between near ties
            if (d < bestD) { bestD = d; best = m }
        }
        return best
    }

    /** Low, soft note for a bump (the chord's lowest tone, an octave down). */
    fun bumpNote(): Int = root - 12 + currentChord()[0]

    /** Two airy notes for a hint. */
    fun hintNotes(): IntArray {
        val c = currentChord()
        return intArrayOf(root + 12 + c[2 % c.size], root + 24 + c[0])
    }

    /** A quiet, high chord tone for the [i]-th arrow freed by a cascade. */
    fun glintNote(i: Int): Int {
        val c = currentChord()
        return root + 24 + c[(i + 1) % c.size]
    }

    /**
     * The board-clear flourish for each finish style, resolving to the home chord.
     * Returns the notes; [cadenceSpacing] gives the time between them.
     */
    fun cadence(style: Int = 0): IntArray = when (style) {
        1 -> intArrayOf(root + 12, root + 16, root + 19, root + 23, root + 26, root + 31, root + 28, root + 24) // spiral: up and back
        2 -> intArrayOf(root + 7, root + 12, root + 16, root + 19, root + 24, root + 28)                     // wave: a quick strum
        3 -> intArrayOf(root + 12, root + 19, root + 24, root + 28, root + 31, root + 36)                    // outline: wide bells
        else -> intArrayOf(root, root + 12, root + 16, root + 19, root + 26, root + 28)                     // ripple
    }

    fun cadenceSpacing(style: Int = 0): Float = when (style) {
        1 -> 80f
        2 -> 55f
        3 -> 140f
        else -> 95f
    }

    companion object {
        private const val LOW = 7
        private const val HIGH = 31

        /** Key offsets from A3: A, B♭, C, D, E♭, F (all comfortable registers). */
        private val KEYS = intArrayOf(3, 5, 0, 1, 6, 8)
        private val TIMBRES = arrayOf(
            Synth.Timbre.KALIMBA, Synth.Timbre.KALIMBA, Synth.Timbre.MARIMBA,
            Synth.Timbre.MUSIC_BOX, Synth.Timbre.BELL, Synth.Timbre.FELT, Synth.Timbre.FELT,
        )

        // Chords as scale-relative semitones (all diatonic to the major key).
        private val I_MAJ7 = intArrayOf(0, 4, 7, 11)
        private val I_ADD9 = intArrayOf(0, 4, 7, 2)
        private val I_6 = intArrayOf(0, 4, 7, 9)
        private val iii7 = intArrayOf(4, 7, 11, 2)
        private val IV_MAJ7 = intArrayOf(5, 9, 0, 4)
        private val IV_ADD9 = intArrayOf(5, 9, 0, 7)
        private val V_SUS = intArrayOf(7, 0, 2, 5)
        private val V6_SUS = intArrayOf(7, 0, 2, 4)
        private val vi7 = intArrayOf(9, 0, 4, 7)
        private val vi9 = intArrayOf(9, 0, 4, 11)
        private val ii7 = intArrayOf(2, 5, 9, 0)
        private val ii9 = intArrayOf(2, 5, 9, 4)

        // Bright and simple early on; richer, more suspended colours later.
        private val EARLY = arrayOf(
            arrayOf(I_ADD9, IV_ADD9, I_6, V6_SUS),
            arrayOf(I_MAJ7, vi7, IV_MAJ7, V_SUS),
            arrayOf(I_6, IV_MAJ7, I_ADD9, V6_SUS),
        )
        private val MIDDLE = arrayOf(
            arrayOf(I_ADD9, iii7, vi7, IV_MAJ7),
            arrayOf(vi7, IV_MAJ7, I_ADD9, V6_SUS),
            arrayOf(I_MAJ7, IV_MAJ7, ii7, V_SUS),
        )
        private val LATE = arrayOf(
            arrayOf(vi9, IV_MAJ7, ii9, V_SUS),
            arrayOf(IV_MAJ7, iii7, vi9, ii9),
            arrayOf(I_MAJ7, vi9, ii9, V6_SUS),
            arrayOf(IV_ADD9, I_ADD9, vi9, V_SUS),
        )
        private val SHOWCASE = arrayOf(
            arrayOf(I_MAJ7, IV_ADD9, vi9, V6_SUS),
            arrayOf(IV_MAJ7, I_ADD9, ii9, I_6),
        )

        /** For tests: every progression in every pool. */
        val PROGRESSIONS = EARLY + MIDDLE + LATE + SHOWCASE
    }
}
