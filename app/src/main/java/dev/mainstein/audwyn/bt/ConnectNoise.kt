package dev.mainstein.audwyn.bt

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** Sets the noise mode a user chose for "when it connects", as soon as the headset's controls answer. */
object ConnectNoise {
    /** How long to wait for the control link before giving up on this connection. */
    const val WAIT_MS = 20_000L
    /** How long the headset has to turn the mode down. */
    const val ANSWER_MS = 8_000L
    /** How long earbuds may take from their case to the ears. */
    private const val WEAR_MS = 10 * 60_000L

    fun ready(h: Headset?, key: String, mode: NoiseMode): Boolean = h?.takeIf { it.address == key }?.switchable?.contains(mode) == true

    /**
     * Waits until [key] can take [mode], then calls [set]. True when it could. Earbuds connect as soon as their case
     * opens, and many only switch while they are worn: when they turn the mode down, it is set once more as they are put in.
     */
    suspend fun apply(key: String, mode: NoiseMode, headset: Flow<Headset?>, waitMs: Long = WAIT_MS, answerMs: Long = ANSWER_MS, set: (NoiseMode) -> Unit): Boolean {
        withTimeoutOrNull(waitMs) { headset.first { ready(it, key, mode) } } ?: return false
        set(mode)
        val refused = withTimeoutOrNull(answerMs) { headset.first { kept(it, key) || it?.address != key } }
        if (!kept(refused, key) || refused?.brand?.inEar == true) return true
        // Whoever switches it meanwhile, on the headset or in the app, has the last word.
        val worn = withTimeoutOrNull(WEAR_MS) { headset.first { !kept(it, key) || it?.brand?.inEar == true } }
        if (kept(worn, key) && ready(worn, key, mode)) set(mode)
        return true
    }

    private fun kept(h: Headset?, key: String) = h?.address == key && h.brand?.noiseKept == true
}
