package dev.mainstein.audwyn.audio

import android.media.audiofx.DynamicsProcessing
import android.os.Handler
import android.os.HandlerThread
import android.util.Log

/** The gains to apply for one audio session: per-band dB for each ear, plus the preamp. */
class EqOutput(val enabled: Boolean, val preamp: Float, val left: FloatArray, val right: FloatArray) {
    companion object { val OFF = EqOutput(false, 0f, FloatArray(Bands.COUNT), FloatArray(Bands.COUNT)) }
}

/**
 * Applies the EQ to audio sessions with DynamicsProcessing: a 40-band pre-EQ per channel followed by a limiter that
 * catches any clipping the boosts would cause. Music players announce their sessions with the standard audio
 * effect broadcasts; "global" mode additionally attaches to the output mix (session 0), which most devices still
 * honour. All effect calls run on one background thread.
 */
class EqEngine {
    private class Attached(val pkg: String?, val dp: DynamicsProcessing)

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
        if (sessions.size >= MAX_SESSIONS) sessions.keys.firstOrNull { it != 0 }?.let(::release)
        try {
            val dp = DynamicsProcessing(PRIORITY, session, config())
            sessions[session] = Attached(pkg, dp)
            apply(dp, resolver(pkg))
            publish()
        } catch (e: Exception) {
            // Thrown when the session is already gone or the device doesn't allow effects on it.
            Log.i(TAG, "Can't attach to session $session: ${e.message}")
        }
    }

    fun close(session: Int) = handler.post { release(session) }

    private val refreshTask = Runnable {
        val dead = ArrayList<Int>()
        for ((id, a) in sessions) if (!apply(a.dp, resolver(a.pkg))) dead += id
        dead.forEach(::release)
    }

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
    }

    private fun apply(dp: DynamicsProcessing, out: EqOutput): Boolean = try {
        if (out.enabled) {
            dp.setInputGainAllChannelsTo(out.preamp.coerceIn(-24f, 0f))
            dp.setPreEqByChannelIndex(0, eq(out.left))
            dp.setPreEqByChannelIndex(1, eq(out.right))
        }
        if (dp.enabled != out.enabled) dp.enabled = out.enabled
        true
    } catch (e: Exception) {
        Log.i(TAG, "Effect lost: ${e.message}")
        false
    }

    private fun eq(gains: FloatArray) = DynamicsProcessing.Eq(true, true, Bands.COUNT).apply {
        for (i in 0 until Bands.COUNT) setBand(i, DynamicsProcessing.EqBand(true, Bands.cutoffs[i], gains[i]))
    }

    private fun config() = DynamicsProcessing.Config.Builder(
        DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2,
        true, Bands.COUNT, false, 0, false, 0, true,
    ).setPreferredFrameDuration(10f)
        .setLimiterAllChannelsTo(DynamicsProcessing.Limiter(true, true, 0, 1f, 60f, 10f, -0.5f, 0f))
        .build()

    private companion object {
        const val TAG = "EqEngine"
        const val PRIORITY = Int.MAX_VALUE
        const val MAX_SESSIONS = 32
    }
}
