package com.theprobyte.arrowgame

import android.content.Context
import android.media.AudioManager
import com.theprobyte.arrowgame.audio.AudioEngine
import com.theprobyte.arrowgame.audio.Music
import com.theprobyte.arrowgame.audio.Synth

/**
 * Game-facing sound: maps game events to musical notes ([Music]) and plays them on the
 * live synthesizer ([AudioEngine]). Calm by design: soft mallets, a little room reverb,
 * nothing sharp. Sound effects never request audio focus, so the player's own music
 * keeps playing alongside.
 */
class Sfx(context: Context) {

    private val engine = AudioEngine(context)
    private val music = Music()
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val chord = FloatArray(4)
    private var otherMusicPlaying = false

    /** Effects volume 0..1 (0 = off). */
    var effectsVolume = 0.8f
        set(v) {
            field = v.coerceIn(0f, 1f)
            val g = field
            engine.post { it.effectsGain = g }
        }

    /** Ambience volume 0..1 (0 = off). */
    var ambienceVolume = 0f
        set(v) {
            field = v.coerceIn(0f, 1f)
            applyAmbience()
        }

    init {
        engine.post { it.effectsGain = 0.8f }
    }

    private val fxOn get() = effectsVolume > 0.001f

    private fun applyAmbience() {
        val g = if (otherMusicPlaying) 0f else ambienceVolume
        music.padChord(chord)
        val hz = chord.copyOf()
        engine.post { it.ambienceGain = g; it.pad.chord(hz) }
    }

    fun onResume() {
        // Stay out of the way if the player is already listening to something.
        otherMusicPlaying = audio?.isMusicActive == true
        engine.onResume()
        applyAmbience()
    }

    fun onPause() = engine.onPause()

    fun release() = engine.release()

    fun levelStarted(seed: Long, arrows: Int, progress: Float = 0f, showcase: Boolean = false) {
        music.start(seed, arrows, progress, showcase)
        applyAmbience()
    }

    /**
     * An arrow escaped. [pan] -1..1, [height] 0 bottom .. 1 top. During a [flow] run the
     * notes walk up the chord and brighten; the [last] arrow rings out longer.
     */
    fun escape(pan: Float, height: Float, dir: Int, length: Int, flow: Int = 0, last: Boolean = false) {
        val note = music.escapeNote(height, dir, length, flow)
        val bright = ((0.85f - length * 0.05f) + flow * 0.03f).coerceIn(0.35f, 0.95f)
        val timbre = music.timbre
        val hz = Synth.midiToHz(note.toFloat())
        if (fxOn) engine.post {
            if (last) {
                it.mallet(hz, 0.95f, pan * 0.7f, bright, timbre = timbre, sustain = 1.9f, send = 0.65f)
                it.glass(hz * 2f, 0.22f, -pan * 0.4f, delayMs = 40f)
            } else {
                it.mallet(hz, 0.85f, pan * 0.7f, bright, timbre = timbre)
            }
        }
        if (ambienceVolume > 0f) applyAmbience() // follow chord changes
    }

    /** [count] arrows were just freed by an escape: a few very soft, high glints. */
    fun cascade(count: Int, pan: Float) {
        if (!fxOn || count <= 0) return
        val notes = IntArray(minOf(3, count)) { music.glintNote(it) }
        engine.post { s ->
            notes.forEachIndexed { i, m ->
                s.glass(Synth.midiToHz(m.toFloat()), 0.16f - i * 0.03f, pan * 0.5f + (i - 1) * 0.25f, delayMs = 110f + i * 70f)
            }
        }
    }

    /** A sliding arrow hit its blocker after travelling [travelled] cells. */
    fun bump(pan: Float, travelled: Float) {
        if (!fxOn) return
        val base = Synth.midiToHz(music.bumpNote().toFloat())
        val f = base * (1f + 0.035f * travelled.coerceIn(0f, 6f))
        val sym = Synth.midiToHz((music.bumpNote() + 24).toFloat())
        val timbre = music.timbre
        engine.post {
            it.tok(f, 0.9f, pan * 0.6f)
            it.mallet(sym, 0.16f, -pan * 0.3f, 0.2f, delayMs = 35f, timbre = timbre) // the blocker answers, very softly
        }
    }

    fun hint(pan: Float) {
        if (!fxOn) return
        val (a, b) = music.hintNotes().let { it[0] to it[1] }
        engine.post {
            it.glass(Synth.midiToHz(a.toFloat()), 0.55f, pan * 0.6f)
            it.glass(Synth.midiToHz(b.toFloat()), 0.45f, pan * 0.6f, delayMs = 140f)
        }
    }

    /**
     * The board is clear: a flourish matching the finish [style] (ripple, spiral, wave,
     * outline) that resolves to the home chord. A perfect clear adds a golden sparkle.
     */
    fun solved(perfect: Boolean, style: Int = 0) {
        if (!fxOn) return
        val notes = music.cadence(style)
        val gap = music.cadenceSpacing(style)
        val root = music.root
        val timbre = music.timbre
        engine.post { s ->
            s.glass(Synth.midiToHz((root - 12).toFloat()), 0.5f, 0f)
            notes.forEachIndexed { i, m ->
                val pan = when (style) {
                    1 -> kotlin.math.sin(i * 1.3f) * 0.7f           // spiral: circles around you
                    2 -> -0.8f + 1.6f * i / (notes.size - 1)        // wave: sweeps across
                    else -> -0.6f + 1.2f * i / (notes.size - 1)
                }
                val hz = Synth.midiToHz(m.toFloat())
                if (style == 3) s.glass(hz, 0.5f - i * 0.04f, pan, delayMs = 90f + i * gap)
                else s.mallet(hz, 0.75f - i * 0.04f, pan, 0.55f, delayMs = 90f + i * gap, timbre = timbre)
            }
            if (perfect) {
                val t = 90f + notes.size * gap + 160f
                s.glass(Synth.midiToHz((root + 36).toFloat()), 0.32f, 0.35f, delayMs = t)
                s.glass(Synth.midiToHz((root + 43).toFloat()), 0.2f, -0.35f, delayMs = t + 110f)
            }
        }
    }

    fun tap() {
        if (fxOn) engine.post { it.click(0.8f) }
    }

    /** A barely audible breath for screen transitions. */
    fun whoosh() {
        if (fxOn) engine.post { it.air(0.5f) }
    }
}
