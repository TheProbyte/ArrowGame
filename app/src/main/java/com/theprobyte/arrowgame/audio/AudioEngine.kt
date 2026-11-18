package com.theprobyte.arrowgame.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Process
import android.os.SystemClock
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Streams [Synth] to a low-latency float AudioTrack on its own thread. Events are
 * queued from the UI thread and applied at the start of the next audio block. After
 * a couple of seconds of silence the stream pauses, so the engine costs nothing at rest.
 */
class AudioEngine(context: Context) {

    private val sampleRate: Int = run {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        am?.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull()?.takeIf { it in 8000..192000 } ?: 48000
    }
    private val burst: Int = run {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        am?.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)?.toIntOrNull()?.takeIf { it in 32..4096 } ?: 256
    }

    val synth = Synth(sampleRate)
    private val queue = ConcurrentLinkedQueue<(Synth) -> Unit>()
    private val lock = Object()
    @Volatile private var running = true
    @Volatile private var paused = false // app in background
    private var track: AudioTrack? = null

    private val thread = Thread({ loop() }, "arrow-audio").apply {
        isDaemon = true
        start()
    }

    /** Runs [cmd] on the audio thread before the next block. */
    fun post(cmd: (Synth) -> Unit) {
        queue.add(cmd)
        synchronized(lock) { lock.notifyAll() }
    }

    fun onPause() { paused = true }

    fun onResume() {
        paused = false
        synchronized(lock) { lock.notifyAll() }
    }

    fun release() {
        running = false
        synchronized(lock) { lock.notifyAll() }
    }

    private fun createTrack(): AudioTrack? = try {
        val minBytes = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT)
        val bytes = maxOf(minBytes, burst * 2 * 4 * 4)
        AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(sampleRate)
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build(),
            )
            .setBufferSizeInBytes(bytes)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build()
    } catch (e: Exception) {
        null
    }

    private fun loop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        val frames = burst.coerceIn(128, 512)
        val buf = FloatArray(frames * 2)
        // Keep at most ~120 ms of audio ahead of real time (protects against tracks
        // whose write() does not block, e.g. in tests).
        var aheadStart = 0L
        var written = 0L
        while (running) {
            var cmd = queue.poll()
            while (cmd != null) { cmd(synth); cmd = queue.poll() }

            if (paused || synth.isIdle) {
                track?.pause()
                synchronized(lock) {
                    if (running && (paused || (synth.isIdle && queue.isEmpty()))) {
                        try { lock.wait(if (paused) 0L else 2000L) } catch (_: InterruptedException) {}
                    }
                }
                aheadStart = 0L
                continue
            }
            val t = track ?: createTrack().also { track = it } ?: run {
                // No audio output available: drain silently.
                synth.render(buf, frames)
                SystemClock.sleep((frames * 1000L / sampleRate).coerceAtLeast(1))
                null
            } ?: continue
            if (t.playState != AudioTrack.PLAYSTATE_PLAYING) t.play()
            synth.render(buf, frames)
            if (aheadStart == 0L) { aheadStart = SystemClock.uptimeMillis(); written = 0L }
            t.write(buf, 0, buf.size, AudioTrack.WRITE_BLOCKING)
            written += frames
            val audioMs = written * 1000L / sampleRate
            val wallMs = SystemClock.uptimeMillis() - aheadStart
            if (audioMs - wallMs > 120) SystemClock.sleep(audioMs - wallMs - 100)
        }
        track?.release()
        track = null
    }
}
