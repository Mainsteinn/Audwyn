package dev.mainstein.tunelace.audio

import dev.mainstein.tunelace.bt.NoiseMode

/**
 * Switches the noise mode while an app with a rule plays, and puts back what was on before once the last such app
 * stops. The newest app wins while several play. Driven by the players' audio session broadcasts.
 */
class AppNoise(private val apply: (NoiseMode) -> Unit, private val current: () -> NoiseMode?) {
    private val active = LinkedHashMap<Int, NoiseMode>()
    private var restore: NoiseMode? = null

    fun opened(session: Int, mode: NoiseMode?) {
        if (mode == null || active.containsKey(session)) return
        if (active.isEmpty()) restore = current()
        // Players don't always announce that a session closed: keep only the newest ones.
        while (active.size >= MAX) active.remove(active.keys.first())
        active[session] = mode
        if (current() != mode) apply(mode)
    }

    fun closed(session: Int) {
        if (active.remove(session) == null) return
        val next = if (active.isEmpty()) restore.also { restore = null } else active.values.last()
        if (next != null && current() != next) apply(next)
    }

    /** A different headset: nothing to restore on it. */
    fun reset() { active.clear(); restore = null }

    companion object { const val MAX = 32 }
}
