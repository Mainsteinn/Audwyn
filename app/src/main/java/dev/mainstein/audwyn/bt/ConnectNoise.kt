package dev.mainstein.audwyn.bt

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** Sets the noise mode a user chose for "when it connects", as soon as the headset's controls answer. */
object ConnectNoise {
    /** How long to wait for the control link before giving up on this connection. */
    const val WAIT_MS = 20_000L

    fun ready(h: Headset?, key: String, mode: NoiseMode): Boolean {
        val b = h?.takeIf { it.address == key }?.brand ?: return false
        return b.noiseSettable && mode in b.noiseModes
    }

    /** Waits until [key] can take [mode], then calls [set] once. True when it did. */
    suspend fun apply(key: String, mode: NoiseMode, headset: Flow<Headset?>, waitMs: Long = WAIT_MS, set: (NoiseMode) -> Unit): Boolean {
        withTimeoutOrNull(waitMs) { headset.first { ready(it, key, mode) } } ?: return false
        set(mode)
        return true
    }
}
