package dev.mainstein.audwyn.audio

import dev.mainstein.audwyn.bt.NoiseMode

/**
 * Switches the noise mode while an app with a rule plays, and puts back what was on before once the last such app
 * stops. The newest app wins while several play. Driven by the players' audio session broadcasts; a rule that comes
 * before the headset's noise control is up waits for it.
 */
class AppNoise(
    private val apply: (NoiseMode) -> Unit,
    private val current: () -> NoiseMode?,
    /** The mode the user set for an app on this headset, if any. */
    private val rule: (pkg: String) -> NoiseMode?,
    /** What the headset can be switched to now, or null while it can't be told. */
    private val modes: () -> List<NoiseMode>?,
) {
    /** The open audio sessions and their apps, the newest last. */
    private val sessions = LinkedHashMap<Int, String>()
    /** Those that started with a rule on this headset, or went on playing on it with one. */
    private val counted = HashSet<Int>()
    /** The mode a rule switched to, and the one that was on before it. */
    private var ruled: NoiseMode? = null
    private var before: NoiseMode? = null

    fun opened(session: Int, pkg: String) {
        sessions.remove(session)
        // Players don't always announce that a session closed: keep only the newest ones.
        while (sessions.size >= MAX) sessions.keys.first().let { sessions.remove(it); counted.remove(it) }
        sessions[session] = pkg
        if (rule(pkg) != null) counted += session
        settle()
    }

    /** Takes effect with the next [settle]: between two tracks a player may close its session and open another at once. */
    fun closed(session: Int) {
        sessions.remove(session)
        counted.remove(session)
    }

    /**
     * The headset's noise control came up, or a rule changed. While something is [playing], the app that opened its
     * session last counts as if it had only just started.
     */
    fun update(playing: Boolean) {
        if (playing) sessions.entries.lastOrNull()?.let { (s, pkg) -> if (rule(pkg) != null) counted += s }
        settle()
    }

    /** A different headset: nothing to put back on it. */
    fun reset() { counted.clear(); ruled = null; before = null }

    /** Brings the headset in line with the apps that play now. */
    fun settle() {
        val can = modes() ?: return
        val want = sessions.entries.reversed().firstNotNullOfOrNull { (s, pkg) -> if (s in counted) rule(pkg)?.takeIf { it in can } else null }
        if (want == ruled) return
        val now = current()
        if (ruled == null) before = now
        // Another mode than the rule's by now is the user's choice, so there is nothing to put back.
        val next = want ?: before.takeIf { now == null || now == ruled }
        ruled = want
        if (next != null && next != now) apply(next)
    }

    companion object { const val MAX = 32 }
}
