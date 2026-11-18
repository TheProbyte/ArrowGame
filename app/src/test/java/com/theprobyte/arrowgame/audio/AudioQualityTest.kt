package com.theprobyte.arrowgame.audio

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Renders the synthesizer offline and checks it stays clean and calm: no clipping,
 * no clicks, no DC offset, sensible loudness, and every melody note in the level's key.
 * Pass -Paudio=<dir> to also export WAV previews.
 */
class AudioQualityTest {

    private val sr = 48_000
    private val exportDir: File? = System.getProperty("arrowgame.audio")?.let { File(it).apply { mkdirs() } }

    private class Event(val at: Double, val run: (Synth) -> Unit)

    private fun render(seconds: Double, synth: Synth, events: List<Event>): FloatArray {
        val frames = (seconds * sr).toInt()
        val out = FloatArray(frames * 2)
        val block = 256
        val buf = FloatArray(block * 2)
        val sorted = events.sortedBy { it.at }
        var next = 0
        var f = 0
        while (f < frames) {
            val now = f.toDouble() / sr
            while (next < sorted.size && sorted[next].at <= now) { sorted[next].run(synth); next++ }
            val n = minOf(block, frames - f)
            synth.render(buf, n)
            System.arraycopy(buf, 0, out, f * 2, n * 2)
            f += n
        }
        return out
    }

    private fun check(name: String, x: FloatArray, minRms: Float, maxRms: Float) {
        var peak = 0f
        var sum = 0.0
        var sq = 0.0
        var maxStep = 0f
        for (i in x.indices) {
            val v = x[i]
            assertTrue("$name: non-finite sample", v.isFinite())
            peak = max(peak, abs(v))
            sum += v
            sq += v * v
            if (i >= 2) maxStep = max(maxStep, abs(v - x[i - 2])) // same channel
        }
        val mean = sum / x.size
        val rms = sqrt(sq / x.size).toFloat()
        println("$name: peak=${"%.3f".format(peak)} rms=${"%.4f".format(rms)} dc=${"%.5f".format(mean)} maxStep=${"%.3f".format(maxStep)}")
        assertTrue("$name clips: $peak", peak < 0.97f)
        assertTrue("$name DC offset: $mean", abs(mean) < 0.005)
        assertTrue("$name has clicks: $maxStep", maxStep < 0.25f)
        assertTrue("$name loudness $rms outside [$minRms, $maxRms]", rms in minRms..maxRms)
        exportDir?.let { writeWav(File(it, "$name.wav"), x) }
    }

    @Test
    fun playSessionIsCleanCalmAndInKey() {
        val synth = Synth(sr)
        val music = Music()
        music.start(424242L, 40)
        val rnd = Random(7)
        val events = ArrayList<Event>()
        val notes = ArrayList<Int>()
        var t = 0.4
        var count = 0
        while (t < 24.0) {
            val h = rnd.nextFloat()
            val dir = rnd.nextInt(4)
            val len = 2 + rnd.nextInt(8)
            val note = music.escapeNote(h, dir, len)
            notes += note
            val pan = rnd.nextFloat() * 1.4f - 0.7f
            events += Event(t) { it.mallet(Synth.midiToHz(note.toFloat()), 0.85f, pan, 0.6f) }
            if (++count % 9 == 0) {
                val bump = Synth.midiToHz(music.bumpNote().toFloat())
                events += Event(t + 0.2) { it.tok(bump * 1.05f, 0.9f, -pan); it.mallet(bump * 4f, 0.16f, pan, 0.2f, 35f) }
            }
            // a burst of fast escapes around 18 s (stress the mix)
            t += if (t in 18.0..19.0) 0.07 else 0.25 + rnd.nextDouble() * 0.45
        }
        val hint = music.hintNotes()
        events += Event(9.0) { it.glass(Synth.midiToHz(hint[0].toFloat()), 0.55f, 0.2f); it.glass(Synth.midiToHz(hint[1].toFloat()), 0.45f, 0.2f, 140f) }
        val chord = FloatArray(4)
        music.padChord(chord)
        events += Event(12.0) { it.ambienceGain = 0.7f; it.pad.chord(chord) }
        val cadence = music.cadence()
        events += Event(25.0) { s ->
            s.glass(Synth.midiToHz((music.root - 12).toFloat()), 0.5f, 0f)
            cadence.forEachIndexed { i, m -> s.mallet(Synth.midiToHz(m.toFloat()), 0.75f - i * 0.05f, -0.6f + 1.2f * i / 5, 0.55f, 90f + i * 95f) }
        }
        events += Event(3.0) { it.click(0.8f) }
        events += Event(5.0) { it.air(0.5f) }

        val audio = render(30.0, synth, events)
        check("session", audio, 0.005f, 0.2f)

        // every melody note belongs to the level's major key
        for (m in notes) {
            val deg = ((m - music.root) % 12 + 12) % 12
            assertTrue("note $m out of key (root ${music.root})", deg in music.scale)
        }
        // consecutive escape notes never repeat exactly
        for (i in 1 until notes.size) assertTrue("repeated note", notes[i] != notes[i - 1])
    }

    @Test
    fun eachVoiceIsClean() {
        val voices = mapOf<String, (Synth) -> Unit>(
            "mallet" to { it.mallet(Synth.midiToHz(72f), 0.9f, 0f, 0.6f) },
            "tok" to { it.tok(Synth.midiToHz(48f), 0.9f, 0f) },
            "glass" to { it.glass(Synth.midiToHz(79f), 0.6f, 0f) },
            "click" to { it.click(0.8f) },
            "air" to { it.air(0.5f) },
        )
        for ((name, play) in voices) {
            val s = Synth(sr)
            val audio = render(2.5, s, listOf(Event(0.05, play)))
            check("voice-$name", audio, 0.0003f, 0.12f)
        }
    }

    @Test
    fun everyTimbreAndFlourishIsClean() {
        for (t in Synth.Timbre.entries) {
            val s = Synth(sr)
            val audio = render(3.0, s, listOf(
                Event(0.05) { it.mallet(Synth.midiToHz(72f), 0.95f, 0f, 0.9f, timbre = t) },
                Event(0.6) { it.mallet(Synth.midiToHz(84f), 0.95f, 0.4f, 0.9f, timbre = t, sustain = 1.9f, send = 0.65f) },
            ))
            check("timbre-${t.name.lowercase()}", audio, 0.003f, 0.15f)
        }
        val music = Music()
        for (style in 0..3) {
            music.start(99L + style, 60, progress = style / 3f, showcase = style == 3)
            val notes = music.cadence(style)
            val gap = music.cadenceSpacing(style)
            val timbre = music.timbre
            val s = Synth(sr)
            val audio = render(4.0, s, listOf(Event(0.0) { syn ->
                notes.forEachIndexed { i, m -> syn.mallet(Synth.midiToHz(m.toFloat()), 0.75f, 0f, 0.55f, 90f + i * gap, timbre) }
                syn.glass(Synth.midiToHz((music.root + 36).toFloat()), 0.32f, 0.35f, 900f)
            }))
            check("flourish-$style", audio, 0.003f, 0.2f)
            for (m in notes) assertTrue("flourish note out of key", ((m - music.root) % 12 + 12) % 12 in music.scale)
        }
    }

    @Test
    fun flowRunsWalkUpTheChordAndStayInKey() {
        val music = Music()
        for (seed in 0L until 30L) {
            music.start(seed, 80, progress = (seed % 4) / 3f, showcase = seed % 7 == 0L)
            var prev = music.escapeNote(0.5f, 1, 3, 0)
            var rises = 0
            for (i in 1..20) {
                val m = music.escapeNote(0.5f, 1, 3, flow = i)
                assertTrue("out of key", ((m - music.root) % 12 + 12) % 12 in music.scale)
                assertTrue("repeated note in a run", m != prev)
                if (m > prev) rises++
                prev = m
            }
            assertTrue("a flow run should mostly climb ($rises/20)", rises >= 12)
        }
    }

    @Test
    fun engineGoesIdleAfterSilence() {
        val s = Synth(sr)
        render(12.0, s, listOf(Event(0.0) { it.mallet(440f, 0.9f, 0f) }))
        assertTrue("synth should be idle after the tail dies away", s.isIdle)
    }

    @Test
    fun aNewNoteWakesAnIdleSynth() {
        val s = Synth(sr)
        render(4.0, s, emptyList())
        assertTrue("silent synth should go idle", s.isIdle)
        s.mallet(523f, 0.9f, 0f)
        assertTrue("a new note must wake the synth immediately", !s.isIdle)
        val out = render(0.3, s, emptyList())
        assertTrue("the note must actually sound", out.maxOf { abs(it) } > 0.02f)
        s.ambienceGain = 0.5f
        render(4.0, s, emptyList())
        assertTrue("ambience keeps the engine running", !s.isIdle)
    }

    private fun writeWav(file: File, x: FloatArray) {
        val data = ByteBuffer.allocate(x.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (v in x) data.putShort((v.coerceIn(-1f, 1f) * 32767).toInt().toShort())
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + x.size * 2); put("WAVE".toByteArray())
            put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(2)
            putInt(sr); putInt(sr * 4); putShort(4); putShort(16)
            put("data".toByteArray()); putInt(x.size * 2)
        }
        FileOutputStream(file).use { it.write(header.array()); it.write(data.array()) }
    }
}
