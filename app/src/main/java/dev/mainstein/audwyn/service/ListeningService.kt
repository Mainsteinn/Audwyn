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

    private val changed = MediaSessionManager.OnActiveSessionsChangedListener { list -> watch(list.orEmpty()) }

    private val tick = object : Runnable {
        override fun run() {
            flush(stop = false)
            main.postDelayed(this, FLUSH_MS)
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
        main.postDelayed(tick, FLUSH_MS)
    }

    override fun onListenerDisconnected() = stopAll()

    override fun onDestroy() {
        stopAll()
        super.onDestroy()
    }

    private fun stopAll() {
        flush(stop = true)
        main.removeCallbacks(tick)
        runCatching { sessions?.removeOnActiveSessionsChangedListener(changed) }
        watched.forEach { (c, cb) -> runCatching { c.unregisterCallback(cb) } }
        watched.clear()
        nowPlaying.value = null
    }

    private fun watch(list: List<MediaController>) {
        val tokens = list.map { it.sessionToken }.toSet()
        watched.keys.filter { it.sessionToken !in tokens }.forEach { c ->
            runCatching { c.unregisterCallback(watched.remove(c)!!) }
            update(c.packageName, false)
        }
        list.filter { c -> watched.keys.none { it.sessionToken == c.sessionToken } }.forEach { c ->
            val cb = object : MediaController.Callback() {
                override fun onPlaybackStateChanged(state: PlaybackState?) { update(c.packageName, state?.state == PlaybackState.STATE_PLAYING); publishNowPlaying() }
                override fun onMetadataChanged(metadata: android.media.MediaMetadata?) = publishNowPlaying()
                override fun onSessionDestroyed() { update(c.packageName, false); publishNowPlaying() }
            }
            runCatching { c.registerCallback(cb, main); watched[c] = cb }
            update(c.packageName, c.playbackState?.state == PlaybackState.STATE_PLAYING)
        }
        publishNowPlaying()
    }

    private fun update(pkg: String, isPlaying: Boolean) {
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
            if (c.playbackState?.state == PlaybackState.STATE_PLAYING && playing[c.packageName] == null) playing[c.packageName] = now to target
        }
    }

    private fun record(pkg: String, headset: String, ms: Long) {
        if (pkg == packageName) return
        ListeningLog.get(this).add(pkg, headset, ms / 1000)
    }

    /** What plays now, for the widget: kept in memory only, never stored. */
    data class NowPlaying(val pkg: String, val title: String?, val artist: String?)

    private fun publishNowPlaying() {
        val c = watched.keys.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
        val next = c?.let {
            val m = runCatching { it.metadata }.getOrNull()
            NowPlaying(it.packageName, m?.getString(android.media.MediaMetadata.METADATA_KEY_TITLE)?.take(120),
                m?.getString(android.media.MediaMetadata.METADATA_KEY_ARTIST)?.take(120))
        }
        if (next != nowPlaying.value) {
            nowPlaying.value = next
            dev.mainstein.audwyn.Core.get(this).scope.launch { dev.mainstein.audwyn.widget.AudwynWidget.update(this@ListeningService) }
        }
    }

    companion object {
        val nowPlaying = kotlinx.coroutines.flow.MutableStateFlow<NowPlaying?>(null)
        private const val TAG = "ListeningService"
        private const val FLUSH_MS = 60_000L

        /** Whether the user has given Audwyn notification access, which the listening time needs. */
        fun granted(context: Context): Boolean {
            val me = ComponentName(context, ListeningService::class.java).flattenToString()
            return Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
                ?.split(':')?.any { it == me } == true
        }

        /** The system page where the user turns notification access on for Audwyn. */
        fun accessIntent(context: Context): android.content.Intent =
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.content.Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                    .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, ComponentName(context, ListeningService::class.java).flattenToString())
            } else android.content.Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
    }
}
