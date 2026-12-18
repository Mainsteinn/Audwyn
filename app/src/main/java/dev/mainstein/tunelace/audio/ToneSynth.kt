package dev.mainstein.tunelace.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

/**
 * Plays a steady sine tone in one ear for the hearing test. Level and frequency can change while it plays; changes
 * are smoothed over a few milliseconds so they never click.
 */
class ToneSynth {
    @Volatile var freq = 1000.0
    @Volatile var levelDb = -90.0
    @Volatile var leftEar = true
    @Volatile private var running = false
    private var thread: Thread? = null

    fun start() {
        if (running) return
        running = true
        thread = Thread(::loop, "tone").apply { priority = Thread.MAX_PRIORITY; start() }
    }

    fun stop() {
        running = false
        thread?.join(500)
        thread = null
    }

    private fun loop() {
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
        var left = leftEar
        try {
            track.play()
            while (running) {
                val target = if (levelDb <= -90) 0.0 else 10.0.pow(levelDb / 20)
                val step = 2 * PI * freq / RATE
                for (i in 0 until chunk) {
                    // Fade out before switching ears so the other side never gets a burst.
                    val goal = if (left != leftEar) 0.0 else target
                    amp += (goal - amp) * 0.002
                    if (left != leftEar && amp < 1e-5) left = leftEar
                    val v = (sin(phase) * amp).toFloat()
                    phase += step
                    if (phase > 2 * PI) phase -= 2 * PI
                    buf[2 * i] = if (left) v else 0f
                    buf[2 * i + 1] = if (left) 0f else v
                }
                track.write(buf, 0, buf.size, AudioTrack.WRITE_BLOCKING)
            }
            // Ramp down before stopping.
            for (r in 0 until 5) {
                for (i in 0 until chunk) {
                    amp *= 0.995
                    val v = (sin(phase) * amp).toFloat(); phase += 2 * PI * freq / RATE
                    buf[2 * i] = if (left) v else 0f; buf[2 * i + 1] = if (left) 0f else v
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
    }
}
