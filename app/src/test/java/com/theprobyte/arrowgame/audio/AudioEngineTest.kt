package com.theprobyte.arrowgame.audio

import android.media.AudioFormat
import android.media.AudioTrack
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioTrack
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * End to end through the Android engine: after the engine has gone idle, a new note
 * must wake it and real (non-silent) audio must reach the AudioTrack.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AudioEngineTest {
    @Volatile private var loudest = 0f
    @Volatile private var writes = 0

    @Test
    fun soundsPlayAfterTheEngineHasGoneIdle() {
        val listener = ShadowAudioTrack.OnAudioDataWrittenListener { _: AudioTrack, bytes: ByteArray, format: AudioFormat ->
            val data = ByteBuffer.wrap(bytes)
            writes++
            val b = data.duplicate().order(ByteOrder.nativeOrder())
            var peak = 0f
            if (format.encoding == AudioFormat.ENCODING_PCM_FLOAT) {
                while (b.remaining() >= 4) peak = maxOf(peak, abs(b.float))
            } else {
                while (b.remaining() >= 2) peak = maxOf(peak, abs(b.short / 32768f))
            }
            if (peak > loudest) loudest = peak
        }
        ShadowAudioTrack.addAudioDataListener(listener)
        try {
            val engine = AudioEngine(RuntimeEnvironment.getApplication())
            Thread.sleep(3200) // longer than the 2 s idle timeout
            loudest = 0f
            engine.post { it.mallet(523f, 0.9f, 0f) }
            val deadline = System.currentTimeMillis() + 3000
            while (loudest < 0.02f && System.currentTimeMillis() < deadline) Thread.sleep(20)
            engine.release()
            println("writes=$writes loudest=$loudest")
            assertTrue("no audible output after waking (loudest=$loudest, writes=$writes)", loudest > 0.02f)
        } finally {
            ShadowAudioTrack.removeAudioDataListener(listener)
        }
    }
}
