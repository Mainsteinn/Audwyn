package dev.mainstein.audwyn.service

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Turns the music down while the wearer talks, for headsets that notice (see BrandState.talking). It borrows the audio
 * focus the way a navigation voice does: Android or the player itself steps back, and returns once the focus is given
 * back. The volume setting isn't touched, so nothing has to be restored if Audwyn is stopped meanwhile.
 */
class SpeechDuck(context: Context, private val playing: () -> Boolean = { EarPause.isPlaying(context) }) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
        )
        .setOnAudioFocusChangeListener { }
        .build()

    /** Follows [talking] until cancelled. */
    suspend fun follow(talking: Flow<Boolean>) = talking.distinctUntilChanged().collectLatest { on ->
        if (!on || !playing()) return@collectLatest
        try {
            audio?.requestAudioFocus(request)
            // The end of a talk is always announced. Should that get lost, the music doesn't stay quiet for good.
            delay(LONGEST_MS)
        } finally {
            audio?.abandonAudioFocusRequest(request)
        }
    }

    companion object { const val LONGEST_MS = 120_000L }
}
