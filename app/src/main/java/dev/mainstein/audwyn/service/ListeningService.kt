package dev.mainstein.audwyn.service

import android.content.ComponentName
import android.content.Context
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.util.Log
import dev.mainstein.audwyn.Core
import dev.mainstein.audwyn.data.ListeningLog
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Counts how long each app plays to headphones, for the optional listening-time page.
 *
 * Android lets an app see other apps' media sessions only through notification access, so this is a
 * notification listener. It never reads notifications: it only watches whether a player is playing, and stores
 * seconds per app and per headset. Nothing is recorded while the setting is off or no headphones are connected.
 */
class ListeningService : NotificationListenerService() {
    private val main = Handler(Looper.getMainLooper())
    private var sessions: MediaSessionManager? = null
    private val watched = mutableMapOf<MediaController, MediaController.Callback>()
    /** Package -> when it started playing (elapsed realtime, ms) and to which headset. */
    private val playing = mutableMapOf<String, Pair<Long, String>>()
    /** Sessions playing now. An app can have several, and one that ends doesn't stop the others. */
    private val active = mutableSetOf<android.media.session.MediaSession.Token>()
    private var job: kotlinx.coroutines.Job? = null

    private val changed = MediaSessionManager.OnActiveSessionsChangedListener { list -> watch(list.orEmpty()) }

    private var ticking = false
    private val tick = object : Runnable {
        override fun run() {
            ticking = false
            flush(stop = false)
        }
    }

    override fun onListenerConnected() {
        val m = getSystemService(MediaSessionManager::class.java) ?: return
        sessions = m
        val me = ComponentName(this, ListeningService::class.java)
        runCatching {
            m.addOnActiveSessionsChangedListener(changed, me, main)
            watch(m.getActiveSessions(me))
        }.onFailure { Log.w(TAG, "Media sessions unavailable", it) }
        val core = Core.get(this)
        // Another headset, none at all, or the setting turned off: close the running counts at once.
        job?.cancel()
        job = core.scope.launch {
            combine(core.target.map { it?.key }, core.store.state.map { it.listeningTime }) { t, on -> t to on }
                .distinctUntilChanged().collect { flush(stop = false) }
        }
    }

    override fun onListenerDisconnected() = stopAll()

    override fun onDestroy() {
        stopAll()
        super.onDestroy()
    }

    private fun stopAll() {
        flush(stop = true)
        job?.cancel()
        main.removeCallbacks(tick)
        ticking = false
        main.removeCallbacks(publish)
        runCatching { sessions?.removeOnActiveSessionsChangedListener(changed) }
        watched.forEach { (c, cb) -> runCatching { c.unregisterCallback(cb) } }
        watched.clear()
        active.clear()
        nowPlaying.value = null
    }

    private fun watch(list: List<MediaController>) {
        val tokens = list.map { it.sessionToken }.toSet()
        watched.keys.filter { it.sessionToken !in tokens }.forEach { c ->
            runCatching { c.unregisterCallback(watched.remove(c)!!) }
            update(c, false)
        }
        list.filter { c -> watched.keys.none { it.sessionToken == c.sessionToken } }.forEach { c ->
            val cb = object : MediaController.Callback() {
                override fun onPlaybackStateChanged(state: PlaybackState?) { update(c, state?.state == PlaybackState.STATE_PLAYING); publishSoon() }
                override fun onMetadataChanged(metadata: android.media.MediaMetadata?) = publishSoon()
                override fun onSessionDestroyed() { update(c, false); publishSoon() }
            }
            runCatching { c.registerCallback(cb, main); watched[c] = cb }
            update(c, c.playbackState?.state == PlaybackState.STATE_PLAYING)
        }
        publishSoon()
    }

    private fun update(c: MediaController, plays: Boolean) {
        val pkg = c.packageName
        if (plays) active += c.sessionToken else active -= c.sessionToken
        val isPlaying = plays || watched.keys.any { it.packageName == pkg && it.sessionToken in active }
        val core = Core.get(this)
        val on = core.store.state.value.listeningTime
        val target = core.target.value?.key
        val now = android.os.SystemClock.elapsedRealtime()
        val was = playing[pkg]
        if (was != null && (!isPlaying || !on || target != was.second)) {
            record(pkg, was.second, now - was.first)
            playing.remove(pkg)
        }
        if (isPlaying && on && target != null && playing[pkg] == null) playing[pkg] = now to target
        schedule()
    }

    /** Writes what has played so far, so a killed process loses at most a minute. */
    private fun flush(stop: Boolean) {
        val now = android.os.SystemClock.elapsedRealtime()
        val core = Core.get(this)
        val on = core.store.state.value.listeningTime
        val target = core.target.value?.key
        playing.toMap().forEach { (pkg, start) ->
            record(pkg, start.second, now - start.first)
            if (stop || !on || target != start.second) playing.remove(pkg) else playing[pkg] = now to start.second
        }
        // Headphones may have connected while something was already playing.
        if (!stop && on && target != null) watched.keys.forEach { c ->
            if (c.sessionToken in active && playing[c.packageName] == null) playing[c.packageName] = now to target
        }
        if (!stop) schedule()
    }

    /** The once-a-minute save runs only while something is being counted. */
    private fun schedule() {
        if (playing.isEmpty()) { main.removeCallbacks(tick); ticking = false }
        else if (!ticking) { ticking = true; main.postDelayed(tick, FLUSH_MS) }
    }

    private fun record(pkg: String, headset: String, ms: Long) {
        if (pkg == packageName) return
        ListeningLog.get(this).add(pkg, headset, ms / 1000)
    }

    /** What plays now, for the widget: kept in memory only, never stored. */
    data class NowPlaying(val pkg: String, val title: String?, val artist: String?)

    private val publish = Runnable { publishNowPlaying() }

    /** A track change arrives as several updates: the widget is drawn once for all of them. */
    private fun publishSoon() {
        main.removeCallbacks(publish)
        main.postDelayed(publish, 300)
    }

    private fun publishNowPlaying() {
        val c = watched.keys.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
        val next = c?.let {
            val m = runCatching { it.metadata }.getOrNull()
            NowPlaying(it.packageName, m?.getString(android.media.MediaMetadata.METADATA_KEY_TITLE)?.take(120),
                m?.getString(android.media.MediaMetadata.METADATA_KEY_ARTIST)?.take(120))
        }
        if (next != nowPlaying.value) {
            nowPlaying.value = next
            dev.mainstein.audwyn.Core.get(this).scope.launch { runCatching { dev.mainstein.audwyn.widget.AudwynWidget.update(this@ListeningService) } }
        }
    }

    companion object {
        val nowPlaying = kotlinx.coroutines.flow.MutableStateFlow<NowPlaying?>(null)
        private const val TAG = "ListeningService"
        private const val FLUSH_MS = 60_000L

        /** Whether the user has given Audwyn notification access, which the listening time needs. */
        fun granted(context: Context): Boolean {
            val me = ComponentName(context, ListeningService::class.java)
            return Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
                ?.split(':')?.any { ComponentName.unflattenFromString(it) == me } == true
        }

        /** The system page where the user turns notification access on for Audwyn. */
        fun accessIntent(context: Context): android.content.Intent =
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.content.Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                    .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, ComponentName(context, ListeningService::class.java).flattenToString())
            } else android.content.Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
    }
}
