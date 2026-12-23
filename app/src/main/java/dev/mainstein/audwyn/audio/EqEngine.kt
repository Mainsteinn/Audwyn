package dev.mainstein.audwyn.audio

import android.media.audiofx.DynamicsProcessing
import android.os.Handler
import android.os.HandlerThread
import android.util.Log

/** What to apply for one audio session: per-band dB for each ear, the preamp, and how peaks and quiet parts are handled. */
class EqOutput(
    val enabled: Boolean, val preamp: Float, val left: FloatArray, val right: FloatArray,
    val nightMode: Boolean = false, val limiter: Boolean = true, val limiterThreshold: Float = -0.5f,
) {
    /** The limiter that really runs. Night mode always needs one: its make-up gain lets the start of a loud sound overshoot. */
    val limiting: Boolean get() = limiter || nightMode
    /** The limiter's threshold in its safe range. */
    val threshold: Float get() = if (limiterThreshold.isFinite()) limiterThreshold.coerceIn(-6f, 0f) else -0.5f

    /**
     * What an app's own session still has to add while the system-wide mix plays [mix] on everything, this app included:
     * nothing for the headset's preset, only the difference for an app with its own. Played as it is, the EQ would count twice.
     */
    fun over(mix: EqOutput, mixGoesOn: Boolean = true): EqOutput = when {
        !enabled || !mix.enabled -> this
        preamp == mix.preamp && left.contentEquals(mix.left) && right.contentEquals(mix.right) -> OFF
        !mixGoesOn -> this
        // The mix has the compressor and the limiter, after both.
        else -> EqOutput(true, preamp - mix.preamp, minus(left, mix.left), minus(right, mix.right), nightMode = false, limiter = false)
    }

    private fun minus(a: FloatArray, b: FloatArray) = FloatArray(a.size) { a[it] - b[it] }

    companion object { val OFF = EqOutput(false, 0f, FloatArray(Bands.COUNT), FloatArray(Bands.COUNT)) }
}

/**
 * Applies the EQ to audio sessions with DynamicsProcessing: a 40-band pre-EQ per channel, a compressor for night mode
 * and a limiter that catches any clipping the boosts would cause. Music players announce their sessions with the standard audio
 * effect broadcasts; "global" mode additionally attaches to the output mix (session 0), which most devices still
 * honour and which the sessions run through too (see EqOutput.over). All effect calls run on one background thread.
 */
class EqEngine {
    private class Attached(val pkg: String?, val dp: DynamicsProcessing) {
        /** Night mode, limiter and threshold as last sent, so moving an EQ slider doesn't restart them. */
        var dynamics: Triple<Boolean, Boolean, Float>? = null
        /** It took settings at least once. */
        var worked = false
    }

    private val thread = HandlerThread("eq-engine").apply { start() }
    private val handler = Handler(thread.looper)
    /** Oldest first, so the limit drops the session that has been open longest. */
    private val sessions = LinkedHashMap<Int, Attached>()
    @Volatile var resolver: (String?) -> EqOutput = { EqOutput.OFF }

    private val _attached = kotlinx.coroutines.flow.MutableStateFlow<List<String?>>(emptyList())
    /** Who the EQ is attached to right now: app package names, null for the system-wide mix. */
    val attached: kotlinx.coroutines.flow.StateFlow<List<String?>> = _attached

    private fun publish() { _attached.value = sessions.values.map { it.pkg }.distinct() }

    fun open(session: Int, pkg: String?) = handler.post {
        if (session < 0 || sessions.containsKey(session)) return@post
        if (sessions.size >= MAX_SESSIONS) sessions.keys.firstOrNull { it != MIX }?.let(::release)
        try {
            val dp = DynamicsProcessing(PRIORITY, session, config())
            val a = Attached(pkg, dp)
            sessions[session] = a
            // The mix changes what every other session has left to do.
            if (session == MIX) refreshTask.run() else apply(a, resolver(pkg).let { own -> mix()?.let { own.over(it, MIX_GOES_ON) } ?: own })
            publish()
        } catch (e: Exception) {
            // Thrown when the session is already gone or the device doesn't allow effects on it.
            Log.i(TAG, "Can't attach to session $session: ${e.message}")
        }
    }

    fun close(session: Int) = handler.post { release(session) }

    private val refreshTask: Runnable = Runnable {
        val dead = ArrayList<Int>()
        val mix = mix()
        for ((id, a) in sessions) {
            val own = resolver(a.pkg)
            if (!apply(a, if (mix == null || id == MIX) own else own.over(mix, MIX_GOES_ON))) dead += id
        }
        // Lost with Android's audio service. Players announce themselves again after that, but nobody announces the mix.
        val again = sessions[MIX]?.worked == true && MIX in dead
        dead.forEach(::release)
        if (again) open(MIX, null)
    }

    /** What the output mix plays, or null when nothing is attached to it. */
    private fun mix(): EqOutput? = if (MIX in sessions) resolver(null) else null

    /** Re-reads the gains for every attached session. Calls that arrive faster than they apply are merged. */
    fun refresh() {
        handler.removeCallbacks(refreshTask)
        handler.post(refreshTask)
    }

    fun shutdown() = handler.post {
        sessions.keys.toList().forEach(::release)
        thread.quitSafely()
    }

    private fun release(session: Int) {
        sessions.remove(session)?.let { runCatching { it.dp.enabled = false; it.dp.release() } }
        publish()
        if (session == MIX && sessions.isNotEmpty()) refresh()
    }

    private fun apply(a: Attached, out: EqOutput): Boolean = try {
        val dp = a.dp
        if (out.enabled) {
            // Above 0 only for the difference to a mix that turns the same amount down again.
            dp.setInputGainAllChannelsTo(out.preamp.coerceIn(-24f, 24f))
            dp.setPreEqByChannelIndex(0, eq(out.left))
            dp.setPreEqByChannelIndex(1, eq(out.right))
            val dynamics = Triple(out.nightMode, out.limiting, out.threshold)
            if (a.dynamics != dynamics) {
                dp.setMbcAllChannelsTo(compressor(out.nightMode))
                dp.setLimiterAllChannelsTo(limiter(out.limiting, out.threshold))
                a.dynamics = dynamics
            }
        }
        if (dp.enabled != out.enabled) dp.enabled = out.enabled
        a.worked = true
        true
    } catch (e: Exception) {
        Log.i(TAG, "Effect lost: ${e.message}")
        false
    }

    private fun eq(gains: FloatArray) = DynamicsProcessing.Eq(true, true, Bands.COUNT).apply {
        for (i in 0 until Bands.COUNT) setBand(i, DynamicsProcessing.EqBand(true, Bands.cutoffs[i], gains[i]))
    }

    /** One gentle compressor over the whole range: quiet parts come up, loud ones down. Off, it leaves the sound alone. */
    private fun compressor(on: Boolean) = DynamicsProcessing.Mbc(true, on, 1).apply {
        setBand(0, DynamicsProcessing.MbcBand(on, 20_000f, 15f, 200f, 3f, -24f, 6f, -70f, 1f, 0f, if (on) 4f else 0f))
    }

    private fun limiter(on: Boolean, threshold: Float) = DynamicsProcessing.Limiter(true, on, 0, 1f, 60f, 10f, threshold, 0f)

    private fun config() = DynamicsProcessing.Config.Builder(
        DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2,
        true, Bands.COUNT, true, 1, false, 0, true,
    ).setPreferredFrameDuration(10f)
        .setMbcAllChannelsTo(compressor(false))
        .setLimiterAllChannelsTo(limiter(true, -0.5f))
        .build()

    private companion object {
        const val TAG = "EqEngine"
        const val PRIORITY = Int.MAX_VALUE
        const val MAX_SESSIONS = 32
        /** The output mix of all apps. */
        const val MIX = 0
        /** Android 9 silences effects on the mix while a session has one of its own, so there the session needs all of it. */
        val MIX_GOES_ON = android.os.Build.VERSION.SDK_INT >= 29
    }
}
