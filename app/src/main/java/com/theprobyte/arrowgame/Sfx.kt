package com.theprobyte.arrowgame

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * Soft, synthesized sound effects: no audio assets, everything is generated once
 * at startup and played through a SoundPool. Kept quiet and mellow on purpose.
 */
class Sfx(context: Context) {

    var enabled = true

    private val pool = SoundPool.Builder()
        .setMaxStreams(8)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build(),
        )
        .build()

    @Volatile private var pluck = 0
    @Volatile private var thud = 0
    @Volatile private var chime = 0
    @Volatile private var tick = 0
    @Volatile private var cleared = 0
    private var lastNote = -1

    init {
        val dir = File(context.cacheDir, "sfx").apply { mkdirs() }
        Thread {
            pluck = load(dir, "pluck", synthPluck())
            thud = load(dir, "thud", synthThud())
            chime = load(dir, "chime", synthChime())
            tick = load(dir, "tick", synthTick())
            cleared = load(dir, "cleared", synthCleared())
        }.start()
    }

    /** An arrow escaped. Notes climb a pentatonic scale as the board empties. */
    fun escape(fractionCleared: Float) {
        if (!enabled || pluck == 0) return
        var idx = (fractionCleared * (SCALE.size - 1) + Random.nextInt(-1, 2)).toInt().coerceIn(0, SCALE.size - 1)
        if (idx == lastNote) idx = (idx + if (idx < SCALE.size - 1) 1 else -1)
        lastNote = idx
        pool.play(pluck, 0.55f, 0.55f, 1, 0, rate(SCALE[idx]))
    }

    fun bump() {
        if (!enabled || thud == 0) return
        pool.play(thud, 0.6f, 0.6f, 1, 0, 0.92f + Random.nextFloat() * 0.16f)
    }

    fun hint() {
        if (enabled && chime != 0) pool.play(chime, 0.45f, 0.45f, 1, 0, 1f)
    }

    fun tap() {
        if (enabled && tick != 0) pool.play(tick, 0.35f, 0.35f, 0, 0, 1f)
    }

    fun solved() {
        lastNote = -1
        if (enabled && cleared != 0) pool.play(cleared, 0.6f, 0.6f, 2, 0, 1f)
    }

    fun release() = pool.release()

    // ----------------------------------------------------------- synthesis

    private fun load(dir: File, name: String, samples: FloatArray): Int {
        val f = File(dir, "$name.wav")
        writeWav(f, samples)
        return pool.load(f.path, 1)
    }

    private fun rate(semitones: Int) = 2.0.pow(semitones / 12.0).toFloat()

    private companion object {
        const val SR = 44_100

        /** Semitone offsets from C5: a major pentatonic scale over a bit more than an octave. */
        val SCALE = intArrayOf(-5, -3, 0, 2, 4, 7, 9, 12)

        fun samples(seconds: Float) = FloatArray((SR * seconds).toInt())

        fun tone(out: FloatArray, start: Float, freq: Double, amp: Float, attack: Float, decay: Float) {
            val s0 = (start * SR).toInt()
            for (i in s0 until out.size) {
                val t = (i - s0).toFloat() / SR
                val env = (1 - exp(-t / attack)) * exp(-t / decay)
                if (t > 0.05f && env < 0.0005f) break
                val w = 2 * PI * freq * t
                out[i] += amp * env * (
                    sin(w).toFloat() +
                        0.22f * exp(-t / (decay * 0.25f)) * sin(2 * w).toFloat() +
                        0.06f * exp(-t / (decay * 0.12f)) * sin(3 * w).toFloat()
                    )
            }
        }

        /** Mellow kalimba-like pluck on C5. */
        fun synthPluck(): FloatArray {
            val out = samples(1.1f)
            tone(out, 0f, 523.25, 0.32f, 0.004f, 0.30f)
            return normalize(out, 0.32f)
        }

        /** A soft, low "tum" with a little pitch drop. */
        fun synthThud(): FloatArray {
            val out = samples(0.3f)
            var phase = 0.0
            for (i in out.indices) {
                val t = i.toFloat() / SR
                val f = 85.0 + 120.0 * exp(-t / 0.05)
                phase += 2 * PI * f / SR
                val env = (1 - exp(-t / 0.003f)) * exp(-t / 0.07f)
                out[i] = env * (sin(phase).toFloat() + 0.15f * sin(2 * phase).toFloat())
            }
            return normalize(out, 0.42f)
        }

        /** Two gentle notes for a hint. */
        fun synthChime(): FloatArray {
            val out = samples(1.3f)
            tone(out, 0f, 783.99, 0.25f, 0.006f, 0.35f)   // G5
            tone(out, 0.11f, 1046.5, 0.22f, 0.006f, 0.45f) // C6
            return normalize(out, 0.26f)
        }

        /** A barely-there click for buttons. */
        fun synthTick(): FloatArray {
            val out = samples(0.06f)
            for (i in out.indices) {
                val t = i.toFloat() / SR
                out[i] = (1 - exp(-t / 0.001f)) * exp(-t / 0.012f) * sin(2 * PI * 1350 * t).toFloat()
            }
            return normalize(out, 0.14f)
        }

        /** A slow rising arpeggio over a soft pad when a board is cleared. */
        fun synthCleared(): FloatArray {
            val out = samples(2.6f)
            val notes = doubleArrayOf(523.25, 659.25, 783.99, 1046.5) // C5 E5 G5 C6
            notes.forEachIndexed { i, f -> tone(out, i * 0.11f, f, 0.22f, 0.005f, 0.55f + i * 0.1f) }
            // pad: C4 + G4 with a slow swell
            for (i in out.indices) {
                val t = i.toFloat() / SR
                val env = (1 - exp(-t / 0.35f)) * exp(-t / 0.9f)
                out[i] += 0.07f * env * (sin(2 * PI * 261.63 * t) + sin(2 * PI * 392.0 * t)).toFloat()
            }
            return normalize(out, 0.36f)
        }

        fun normalize(x: FloatArray, peak: Float): FloatArray {
            var m = 0f
            for (v in x) m = maxOf(m, abs(v))
            if (m > 0f) for (i in x.indices) x[i] = x[i] / m * peak
            // short fade-out so nothing clicks at the end
            val fade = minOf(x.size, SR / 100)
            for (k in 0 until fade) x[x.size - 1 - k] *= k.toFloat() / fade
            return x
        }

        fun writeWav(file: File, x: FloatArray) {
            val data = ByteBuffer.allocate(x.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            for (v in x) data.putShort((v.coerceIn(-1f, 1f) * 32767).toInt().toShort())
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray()); putInt(36 + x.size * 2); put("WAVE".toByteArray())
                put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(1)
                putInt(SR); putInt(SR * 2); putShort(2); putShort(16)
                put("data".toByteArray()); putInt(x.size * 2)
            }
            FileOutputStream(file).use { it.write(header.array()); it.write(data.array()) }
        }
    }
}
