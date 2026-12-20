package dev.mainstein.tunelace.audio

import android.content.Context
import android.database.ContentObserver
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The media volume as a fraction 0..1, updated when the user changes it. Used by dynamic loudness. */
class VolumeWatch(context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val _level = MutableStateFlow(read())
    val level: StateFlow<Float> = _level.asStateFlow()

    private fun read(): Float {
        val a = audio ?: return 1f
        return runCatching {
            val max = a.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val min = a.getStreamMinVolume(AudioManager.STREAM_MUSIC)
            ((a.getStreamVolume(AudioManager.STREAM_MUSIC) - min).toFloat() / (max - min).coerceAtLeast(1)).coerceIn(0f, 1f)
        }.getOrDefault(1f)
    }

    init {
        // Volume changes are written to system settings; there is no public broadcast for them.
        runCatching {
            context.contentResolver.registerContentObserver(Settings.System.CONTENT_URI, true, object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) { _level.value = read() }
            })
        }
    }
}

/**
 * Dynamic loudness: our ears lose bass (and some treble) faster than mids as playback gets quieter
 * (ISO 226 equal-loudness contours). Below [FULL] volume a low and a high shelf grow back smoothly.
 */
object Loudness {
    /** At or above this volume fraction nothing is added. */
    const val FULL = 0.6f
    const val MAX_BASS = 6f
    const val MAX_TREBLE = 2.5f

    /** Bass and treble shelf gains in dB for a volume fraction, rounded to 0.5 dB so small steps don't rebuild the EQ. */
    fun gains(volume: Float): Pair<Float, Float> {
        val v = if (volume.isFinite()) volume.coerceIn(0f, 1f) else 1f
        val depth = ((FULL - v) / FULL).coerceIn(0f, 1f)
        fun half(x: Float) = Math.round(x * 2) / 2f
        return half(MAX_BASS * depth) to half(MAX_TREBLE * depth)
    }

    fun apply(curve: EqCurve, volume: Float): EqCurve {
        val (b, t) = gains(volume)
        if (b == 0f && t == 0f) return curve
        val extra = listOfNotNull(
            EqFilter(FilterType.LOW_SHELF, 90f, b, 0.71f).takeIf { b != 0f },
            EqFilter(FilterType.HIGH_SHELF, 10000f, t, 0.71f).takeIf { t != 0f },
        )
        return EqCurve(curve.preamp, curve.filters + extra)
    }
}
