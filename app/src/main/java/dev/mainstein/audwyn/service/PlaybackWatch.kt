package dev.mainstein.audwyn.service

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Handler
import android.os.Looper
import dev.mainstein.audwyn.Core
import dev.mainstein.audwyn.data.ListeningMath
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Turns "this app plays on this headset now" into durations. Times are in milliseconds and never go back. */
class ListeningCounter(private val record: (pkg: String, headset: String, ms: Long) -> Unit) {
    private var running: Pair<String, String>? = null
    private var since = 0L

    /** Writes what has played since the last call, then goes on with [pkg] on [headset]; null for either stops. */
    fun update(pkg: String?, headset: String?, now: Long) {
        running?.let { (p, h) -> if (now > since) record(p, h, now - since) }
        since = now
        running = if (pkg != null && headset != null) pkg to headset else null
    }
}

/**
 * Listening time without any permission: Android tells every app whether media is playing, though not which app plays
 * it. The name comes from the players that announce their audio session; the rest count as "other apps".
 */
class PlaybackWatch(context: Context, private val core: Core) {
    private val am = context.getSystemService(AudioManager::class.java)
    private val playing = kotlinx.coroutines.flow.MutableStateFlow(false)
    /** Announced audio sessions and their apps, oldest first. */
    private val sessions = LinkedHashMap<Int, String>()
    private val app = kotlinx.coroutines.flow.MutableStateFlow(ListeningMath.OTHER)
    private val counter = ListeningCounter { pkg, headset, ms -> core.listening.add(pkg, headset, ms / 1000) }

    private val callback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>) { playing.value = isMedia(configs) }
    }

    /** Main thread. */
    fun onSession(session: Int, pkg: String?, opened: Boolean) {
        sessions.remove(session)
        if (opened && pkg != null) {
            // Players don't always announce that a session closed: keep only the newest ones.
            while (sessions.size >= MAX_SESSIONS) sessions.remove(sessions.keys.first())
            sessions[session] = pkg
        }
        app.value = sessions.values.lastOrNull() ?: ListeningMath.OTHER
    }

    fun start(): Job = core.scope.launch {
        launch {
            // Nothing is watched while the setting is off.
            core.store.state.map { it.listeningTime }.distinctUntilChanged().collect { on ->
                runCatching { am?.unregisterAudioPlaybackCallback(callback) }
                playing.value = false
                if (on) runCatching {
                    am?.registerAudioPlaybackCallback(callback, Handler(Looper.getMainLooper()))
                    playing.value = isMedia(am?.activePlaybackConfigurations.orEmpty())
                }
            }
        }
        // Audwyn's own test tones aren't listening.
        combine(playing, core.hearingTest, core.soundCheck, app, core.target.map { it?.key }) { on, testing, checking, pkg, t -> Triple(on && !testing && !checking, pkg, t) }
            .distinctUntilChanged().collectLatest { (on, pkg, t) ->
                step(on, pkg, t)
                // Saved once a minute while something plays, so a killed process loses at most that.
                while (on && t != null) { delay(FLUSH_MS); step(on, pkg, t) }
            }
    }

    private fun step(on: Boolean, pkg: String, target: String?) =
        counter.update(pkg.takeIf { on }, target, android.os.SystemClock.elapsedRealtime())

    companion object {
        private const val FLUSH_MS = 60_000L
        private const val MAX_SESSIONS = 32

        /** Only running players are listed; calls, alarms, navigation and notification sounds don't count. */
        internal fun isMedia(configs: List<AudioPlaybackConfiguration>) = configs.any { it.audioAttributes.usage == AudioAttributes.USAGE_MEDIA }
    }
}
