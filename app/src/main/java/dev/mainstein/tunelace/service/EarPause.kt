package dev.mainstein.tunelace.service

import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import android.view.KeyEvent

/**
 * Pause when the earbuds come out, play again when one goes back in. Only resumes what it paused itself, and only
 * within [RESUME_WINDOW_MS], so it never starts music the user stopped on purpose. Pure, so it can be tested.
 */
class EarPause {
    enum class Action { NONE, PAUSE, PLAY }

    private var address: String? = null
    private var wasIn: Boolean? = null
    private var pausedAt = -1L

    fun update(address: String?, inEar: Boolean?, enabled: Boolean, playing: Boolean, now: Long): Action {
        if (address != this.address) { this.address = address; wasIn = null; pausedAt = -1L }
        if (!enabled || address == null || inEar == null) { wasIn = inEar; if (!enabled) pausedAt = -1L; return Action.NONE }
        val before = wasIn
        wasIn = inEar
        return when {
            before == true && !inEar && playing -> { pausedAt = now; Action.PAUSE }
            before == false && inEar && pausedAt >= 0 -> {
                val recent = now - pausedAt <= RESUME_WINDOW_MS
                pausedAt = -1L
                if (recent && !playing) Action.PLAY else Action.NONE
            }
            else -> Action.NONE
        }
    }

    companion object {
        const val RESUME_WINDOW_MS = 10 * 60_000L

        /** Sends a media key to whichever app holds the media session, like a headset button would. */
        fun send(context: Context, action: Action) {
            val code = when (action) { Action.PAUSE -> KeyEvent.KEYCODE_MEDIA_PAUSE; Action.PLAY -> KeyEvent.KEYCODE_MEDIA_PLAY; Action.NONE -> return }
            val am = context.getSystemService(AudioManager::class.java) ?: return
            val t = SystemClock.uptimeMillis()
            runCatching {
                am.dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
                am.dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0))
            }
        }

        fun isPlaying(context: Context) = context.getSystemService(AudioManager::class.java)?.isMusicActive == true
    }
}
