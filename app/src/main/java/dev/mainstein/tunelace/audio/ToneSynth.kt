package dev.mainstein.tunelace.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

/**
 * Plays a sine tone in one ear (hearing test) or both (sound check). Level and frequency can change while it plays; changes
 * are smoothed over a few milliseconds so they never click.
 */
class ToneSynth {
    @Volatile var freq = 1000.0
    @Volatile var levelDb = -90.0
    @Volatile var leftEar = true
    /** Both ears at once (sound check); [inverted] flips the right side's polarity for the phase test. */
    @Volatile var both = false
    @Volatile var inverted = false
    /** Short beeps (250 ms on, 250 ms off) are easier to tell apart from tinnitus and less tiring than a steady tone. */
    @Volatile var pulsed = false
    // Each run owns its flag, so stop() never waits on the audio thread and a quick restart can't revive an old run.
    private var running: java.util.concurrent.atomic.AtomicBoolean? = null

    fun start() {
        if (running?.get() == true) return
        val flag = java.util.concurrent.atomic.AtomicBoolean(true)
        running = flag
        Thread({ loop(flag) }, "tone").apply { priority = Thread.MAX_PRIORITY; start() }
    }

    /** Returns at once; the tone fades out over a few milliseconds on its own thread. */
    fun stop() {
        running?.set(false)
        running = null
    }

    private fun loop(running: java.util.concurrent.atomic.AtomicBoolean) {
        val chunk = RATE / 100
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
            .setBufferSizeInBytes(chunk * 2 * 4 * 4)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        val buf = FloatArray(chunk * 2)
        var phase = 0.0
        var amp = 0.0
        fun route() = if (both) (if (inverted) 3 else 2) else (if (leftEar) 0 else 1)
        var routed = route()
        var n = 0L
        try {
            track.play()
            while (running.get()) {
                val target = if (levelDb <= -90) 0.0 else 10.0.pow(levelDb / 20)
                val step = 2 * PI * freq / RATE
                for (i in 0 until chunk) {
                    // Fade out before switching ears so the other side never gets a burst.
                    val gate = !pulsed || (n++ / (RATE / 4)) % 2 == 0L
                    val want = route()
                    val goal = if (routed != want || !gate) 0.0 else target
                    amp += (goal - amp) * 0.002
                    if (routed != want && amp < 1e-5) routed = want
                    val v = (sin(phase) * amp).toFloat()
                    phase += step
                    if (phase > 2 * PI) phase -= 2 * PI
                    buf[2 * i] = if (routed == 1) 0f else v
                    buf[2 * i + 1] = when (routed) { 0 -> 0f; 3 -> -v; else -> v }
                }
                track.write(buf, 0, buf.size, AudioTrack.WRITE_BLOCKING)
            }
            // Ramp down before stopping.
            for (r in 0 until 5) {
                for (i in 0 until chunk) {
                    amp *= 0.995
                    val v = (sin(phase) * amp).toFloat(); phase += 2 * PI * freq / RATE
                    buf[2 * i] = if (routed == 1) 0f else v
                    buf[2 * i + 1] = when (routed) { 0 -> 0f; 3 -> -v; else -> v }
                }
                track.write(buf, 0, buf.size, AudioTrack.WRITE_BLOCKING)
            }
        } finally {
            runCatching { track.stop() }
            track.release()
        }
    }

    companion object {
        const val RATE = 48000
        val TEST_FREQS = listOf(250f, 500f, 1000f, 2000f, 3000f, 4000f, 6000f, 8000f)

        /** Typical threshold of normal hearing relative to 1 kHz, in dB (ISO 226:2003 hearing threshold, interpolated). */
        private val NORMAL = mapOf(250f to 9.0f, 500f to 2.0f, 1000f to 0f, 2000f to -3.7f, 3000f to -8.0f, 4000f to -7.8f, 6000f to 1.9f, 8000f to 10.2f)

        fun normalThreshold(freq: Float): Float = NORMAL[freq] ?: 0f
    }
}
