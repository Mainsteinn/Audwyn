package dev.mainstein.audwyn.bt

/**
 * The noise mode the user just picked, until the headset says what it made of it. Many report the old mode once more
 * before they switch, so the pick stays on screen for a moment whatever comes in. Some refuse, for example while they
 * aren't worn: one that didn't confirm the pick is asked for its mode, so the screen never shows a mode that isn't on.
 * When the headset stayed with another mode, the state says so in [BrandState.noiseKept].
 */
internal class NoisePick {
    private var mode: NoiseMode? = null
    private var at = 0L
    /** The mode before the pick, for a headset that turns it down without another word. */
    private var was: NoiseMode? = null
    /** What the headset last reported instead of the pick, if anything. */
    private var other: NoiseMode? = null
    /** When the headset was asked what it made of the pick, 0 before that. */
    private var askedAt = 0L
    /** The mode on screen before the message that is being read. */
    private var shown: NoiseMode? = null

    /** The state to show for a pick of [mode] while [state] is on screen. */
    fun start(mode: NoiseMode, state: BrandState, now: Long): BrandState {
        // A second pick while the first one waits: what was on before the first still is.
        if (this.mode == null) was = state.noise
        this.mode = mode; at = now; other = null; askedAt = 0L
        return state.copy(noise = mode, noiseKept = false)
    }

    /** A new connection: whatever was waiting is over. */
    fun clear() { mode = null }

    /** The state to hand to the protocol: without a mode while the pick waits, so only a report of it brings one. */
    fun before(state: BrandState): BrandState {
        shown = state.noise
        return if (mode == null) state else state.copy(noise = null, noiseKept = false)
    }

    /** The state to show for [next], what the protocol made of the one from [before]. */
    fun after(next: BrandState, now: Long): BrandState {
        // Once the mode changes, whoever changed it, an old refusal is no news any more.
        val pick = mode ?: return if (next.noiseKept && next.noise != shown) next.copy(noiseKept = false) else next
        val said = next.noise
        return when {
            // It said no in so many words.
            next.noiseKept -> { mode = null; next.copy(noise = said ?: was) }
            said == pick || pick !in next.noiseModes -> { mode = null; next }
            said == null -> if (askedAt != 0L && now - askedAt >= HOLD_MS) { mode = null; next.copy(noise = other ?: pick, noiseKept = other != null) } else next.copy(noise = pick)
            // Long after it was asked, this is the wearer switching on the headset, not its answer.
            now - at >= HOLD_MS -> { mode = null; next.copy(noiseKept = askedAt == 0L || now - askedAt < HOLD_MS) }
            else -> { other = said; next.copy(noise = pick) }
        }
    }

    /**
     * Called about once a second. When the headset had its time and didn't confirm the pick, returns the frames that
     * ask for its mode or, for one that can't be asked, the state to show instead of [state].
     */
    fun settle(now: Long, protocol: BrandProtocol, state: BrandState): Pair<List<ByteArray>, BrandState?> {
        if (mode == null || askedAt != 0L || now - at < HOLD_MS) return NOTHING
        val ask = protocol.readNoise()
        if (ask != null) { askedAt = now; return ask to null }
        mode = null
        return emptyList<ByteArray>() to other?.let { state.copy(noise = it, noiseKept = true) }
    }

    companion object {
        const val HOLD_MS = 2_500L
        private val NOTHING = emptyList<ByteArray>() to null
    }
}
