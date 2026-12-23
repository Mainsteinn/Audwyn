package dev.mainstein.audwyn.bt

/**
 * The noise mode the user just picked, until the headset says what it made of it. Many report the old mode once more
 * before they switch, so the pick stays on screen for a moment whatever comes in. Some refuse, for example while they
 * aren't worn: one that didn't confirm the pick is asked for its mode, so the screen never shows a mode that isn't on.
 */
internal class NoisePick {
    private var mode: NoiseMode? = null
    private var at = 0L
    /** What the headset last reported instead of the pick, if anything. */
    private var other: NoiseMode? = null

    fun start(mode: NoiseMode, now: Long) { this.mode = mode; at = now; other = null }

    /** The state to hand to the protocol: without a mode while the pick waits, so only a report of it brings one. */
    fun before(state: BrandState) = if (mode == null) state else state.copy(noise = null)

    /** The state to show for [next], what the protocol made of the one from [before]. */
    fun after(next: BrandState, now: Long): BrandState {
        val pick = mode ?: return next
        val said = next.noise ?: return next.copy(noise = pick)
        if (said == pick || pick !in next.noiseModes || now - at >= HOLD_MS) { mode = null; return next }
        other = said
        return next.copy(noise = pick)
    }

    /**
     * Called about once a second. When the headset had its time and didn't confirm the pick, returns the frames that
     * ask for its mode or, for one that can't be asked, the mode it reported instead.
     */
    fun settle(now: Long, protocol: BrandProtocol): Pair<List<ByteArray>, NoiseMode?> {
        if (mode == null || now - at < HOLD_MS) return emptyList<ByteArray>() to null
        mode = null
        val ask = protocol.readNoise() ?: return emptyList<ByteArray>() to other
        return ask to null
    }

    companion object {
        const val HOLD_MS = 2_500L
    }
}
