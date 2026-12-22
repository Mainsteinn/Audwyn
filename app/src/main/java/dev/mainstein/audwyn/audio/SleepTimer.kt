package dev.mainstein.audwyn.audio

import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import dev.mainstein.audwyn.service.EarPause
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Pauses the music after a while: fades it out over the last seconds, pauses, then puts the volume back so the phone
 * isn't silent in the morning. It keeps the time to stop at rather than counting seconds, so a phone that dozes off in
 * between can't stretch it. Main thread only.
 */
class SleepTimer(private val scope: CoroutineScope, private val player: Player, private val now: () -> Long = SystemClock::elapsedRealtime) {
    /** What the timer needs from the phone. */
    interface Player {
        /** The media volume, in the phone's own steps. */
        var volume: Int
        val playing: Boolean
        fun pause()
    }

    class Phone(private val context: Context) : Player {
        private val audio = context.getSystemService(AudioManager::class.java)
        override var volume: Int
            get() = runCatching { audio?.getStreamVolume(AudioManager.STREAM_MUSIC) }.getOrNull() ?: 0
            set(v) { runCatching { audio?.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0) } }
        override val playing get() = EarPause.isPlaying(context)
        override fun pause() = EarPause.send(context, EarPause.Action.PAUSE)
    }

    private val _remainingSec = MutableStateFlow<Int?>(null)
    /** Seconds left, null while no timer runs. */
    val remainingSec: StateFlow<Int?> = _remainingSec.asStateFlow()
    /** The same in minutes, begun ones counted whole. Changes once a minute, for what shouldn't be redrawn every second. */
    val remainingMin: Flow<Int?> = _remainingSec.map(::minutes).distinctUntilChanged()
    private val _fading = MutableStateFlow(false)
    val fading: StateFlow<Boolean> = _fading.asStateFlow()

    /** Length of the running timer in seconds, with what was added. */
    var totalSec = 0
        private set

    /** The clock time the music stops at, for showing only: the timer itself doesn't follow the clock. 0 while none runs. */
    var endsAtWallMs = 0L
        private set

    private var job: Job? = null
    private var endsAt = 0L
    /** The volume before the fade, and the last one the fade set. A different one means the user took over. */
    private var before: Int? = null
    private var set = 0

    fun start(minutes: Int) {
        cancel()
        if (minutes !in 1..MAX_MINUTES) return
        totalSec = minutes * 60
        endsAt = now() + totalSec * 1000L
        endsAtWallMs = System.currentTimeMillis() + totalSec * 1000L
        _remainingSec.value = totalSec
        job = scope.launch { run() }
    }

    /** Gives a running timer [minutes] more, up to [MAX_MINUTES] in all. During the fade the music comes back. */
    fun add(minutes: Int) {
        if (_remainingSec.value == null || minutes !in 1..MAX_MINUTES) return
        val left = endsAt - now()
        val more = minOf(minutes * 60_000L, MAX_MINUTES * 60_000L - left)
        if (more <= 0) return
        restore()
        endsAt += more
        endsAtWallMs = System.currentTimeMillis() + (endsAt - now())
        totalSec += (more / 1000).toInt()
        _remainingSec.value = secondsLeft()
        job?.cancel()
        job = scope.launch { run() }
    }

    fun cancel() {
        job?.cancel()
        job = null
        restore()
        end()
    }

    private suspend fun run() {
        while (true) {
            val left = endsAt - now()
            _remainingSec.value = secondsLeft()
            if (left <= FADE_MS) break
            // To the next full second, or to the start of the fade.
            delay(minOf((left - 1) % 1000 + 1, left - FADE_MS))
        }
        // Overslept with the phone: whatever plays by now was started later and isn't ours to stop.
        if (now() - endsAt > LATE_MS) { job = null; end(); return }
        fade()
        _remainingSec.value = 0
        player.pause()
        // The player stops with a small delay: louder before that would be heard.
        delay(SETTLE_MS)
        restore()
        job = null
        end()
    }

    private suspend fun fade() {
        _fading.value = true
        val start = player.volume
        if (player.playing && start > 0) { before = start; set = start }
        while (true) {
            val left = endsAt - now()
            if (left <= 0) break
            step(start, left)
            _remainingSec.value = secondsLeft()
            delay(minOf(STEP_MS, left))
        }
        step(start, 0)
    }

    private fun step(start: Int, left: Long) {
        if (before == null) return
        if (player.volume != set) { before = null; return }
        val target = ((start * left + FADE_MS - 1) / FADE_MS).toInt().coerceIn(0, start)
        if (target == set) return
        player.volume = target
        // Phones may round it, or not allow silence.
        set = player.volume
    }

    /** Puts the volume back, unless the user changed it during the fade. */
    private fun restore() {
        _fading.value = false
        val old = before ?: return
        before = null
        if (player.volume == set) player.volume = old
    }

    private fun end() {
        endsAtWallMs = 0L
        _remainingSec.value = null
    }

    private fun secondsLeft() = ((endsAt - now() + 999) / 1000).toInt().coerceAtLeast(0)

    companion object {
        const val MAX_MINUTES = 240
        /** Whole minutes for [seconds] left, null once there are none. */
        fun minutes(seconds: Int?): Int? = seconds?.takeIf { it > 0 }?.let { (it + 59) / 60 }
        const val FADE_MS = 5_000L
        private const val LATE_MS = 60_000L
        private const val STEP_MS = 100L
        private const val SETTLE_MS = 500L
    }
}
