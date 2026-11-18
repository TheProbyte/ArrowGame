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

    fun levelStarted(seed: Long, arrows: Int) {
        music.start(seed, arrows)
        applyAmbience()
    }

    /** An arrow escaped. [pan] -1..1, [height] 0 bottom .. 1 top. */
    fun escape(pan: Float, height: Float, dir: Int, length: Int) {
        val note = music.escapeNote(height, dir, length)
        val bright = (0.85f - length * 0.05f).coerceIn(0.35f, 0.85f)
        if (fxOn) engine.post { it.mallet(Synth.midiToHz(note.toFloat()), 0.85f, pan * 0.7f, bright) }
        if (ambienceVolume > 0f) applyAmbience() // follow chord changes
    }

    /** A sliding arrow hit its blocker after travelling [travelled] cells. */
    fun bump(pan: Float, travelled: Float) {
        if (!fxOn) return
        val base = Synth.midiToHz(music.bumpNote().toFloat())
        val f = base * (1f + 0.035f * travelled.coerceIn(0f, 6f))
        val sym = Synth.midiToHz((music.bumpNote() + 24).toFloat())
        engine.post {
            it.tok(f, 0.9f, pan * 0.6f)
            it.mallet(sym, 0.16f, -pan * 0.3f, 0.2f, delayMs = 35f) // the blocker answers, very softly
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

    fun solved(perfect: Boolean) {
        if (!fxOn) return
        val notes = music.cadence()
        val root = music.root
        engine.post { s ->
            s.glass(Synth.midiToHz((root - 12).toFloat()), 0.5f, 0f)
            notes.forEachIndexed { i, m ->
                val pan = -0.6f + 1.2f * i / (notes.size - 1)
                s.mallet(Synth.midiToHz(m.toFloat()), 0.75f - i * 0.05f, pan, 0.55f, delayMs = 90f + i * 95f)
            }
            if (perfect) s.glass(Synth.midiToHz((root + 36).toFloat()), 0.35f, 0.3f, delayMs = 90f + notes.size * 95f + 160f)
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
