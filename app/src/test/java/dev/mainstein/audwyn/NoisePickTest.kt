package dev.mainstein.audwyn

import dev.mainstein.audwyn.bt.BrandState
import dev.mainstein.audwyn.bt.HuaweiBuds
import dev.mainstein.audwyn.bt.NoiseMode
import dev.mainstein.audwyn.bt.NoisePick
import dev.mainstein.audwyn.bt.SamsungBuds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What the screen shows between a tap on a noise mode and the headset's answer. */
class NoisePickTest {
    private val modes = listOf(NoiseMode.OFF, NoiseMode.TRANSPARENCY, NoiseMode.ANC)
    private val off = BrandState(noise = NoiseMode.OFF, noiseModes = modes)
    private val asks = HuaweiBuds()
    private val mute = SamsungBuds(SamsungBuds.NEWER)

    private fun picked(mode: NoiseMode = NoiseMode.ANC, from: BrandState = off) = NoisePick().apply {
        assertEquals(from.copy(noise = mode, noiseKept = false), start(mode, from, 1_000))
    }

    @Test fun thePickStaysWhileTheHeadsetSwitches() {
        val pick = picked()
        // The old mode once more, then a battery level, then the new mode.
        assertEquals(NoiseMode.ANC, pick.after(off, 1_100).noise)
        val state = off.copy(noise = NoiseMode.ANC)
        assertEquals(NoiseMode.ANC, pick.after(pick.before(state).copy(left = 50), 1_200).noise)
        assertEquals(NoiseMode.ANC, pick.after(state, 1_300).noise)
        // Confirmed: nothing is asked, and what the wearer changes on the headset shows at once.
        assertEquals(0, pick.settle(9_000, asks, state).first.size)
        assertEquals(off, pick.after(off, 1_400))
    }

    @Test fun aRefusedPickIsAskedAbout() {
        val pick = picked()
        val state = off.copy(noise = NoiseMode.ANC)
        pick.after(off, 1_100)
        // Something else the headset says is no confirmation.
        pick.after(pick.before(state).copy(left = 50), 1_200)
        assertEquals(0, pick.settle(3_499, asks, state).first.size)
        assertEquals(1, pick.settle(3_500, asks, state).first.size)
        // Asked once, and the answer is taken as it is, with a word about it.
        assertEquals(0, pick.settle(4_500, asks, state).first.size)
        assertEquals(off.copy(noiseKept = true), pick.after(off, 3_600))
    }

    @Test fun theAnswerCanStillConfirmThePick() {
        val pick = picked()
        val state = off.copy(noise = NoiseMode.ANC)
        pick.after(off, 1_100)
        pick.settle(3_500, asks, state)
        assertEquals(state, pick.after(pick.before(state).copy(noise = NoiseMode.ANC), 3_600))
        assertEquals(off, pick.after(off, 3_700))
    }

    @Test fun oneThatNeverAnswersKeepsNobodyWaiting() {
        val pick = picked()
        val state = off.copy(noise = NoiseMode.ANC)
        pick.settle(3_500, asks, state)
        // Only the battery is reported from here on; the pick is all there is to show.
        assertEquals(state.copy(left = 50), pick.after(pick.before(state).copy(left = 50), 3_600))
        // A minute later the wearer switches it off on the headset. That is no refusal.
        assertEquals(off, pick.after(off, 60_000))
    }

    @Test fun aHeadsetThatSaysNoIsBelievedAtOnce() {
        val pick = picked()
        val state = off.copy(noise = NoiseMode.ANC)
        // "No" alone: back to what was on before.
        val kept = pick.after(pick.before(state).copy(noiseKept = true), 1_050)
        assertEquals(off.copy(noiseKept = true), kept)
        // Its battery changes nothing about that, the mode does, whoever changed it.
        assertEquals(kept.copy(left = 40), pick.after(pick.before(kept).copy(left = 40), 1_100))
        assertEquals(state, pick.after(pick.before(kept).copy(noise = NoiseMode.ANC), 9_000))
        // And the next pick starts with a clean slate.
        assertEquals(state, pick.start(NoiseMode.ANC, kept, 9_500))
    }

    @Test fun aQuickSecondPickGoesBackToWhatWasOnBeforeTheFirst() {
        val pick = picked()
        val second = pick.start(NoiseMode.TRANSPARENCY, off.copy(noise = NoiseMode.ANC), 1_200)
        assertEquals(NoiseMode.OFF, pick.after(pick.before(second).copy(noiseKept = true), 1_300).noise)
    }

    @Test fun oneThatCantBeAskedShowsWhatItReported() {
        val state = off.copy(noise = NoiseMode.ANC)
        val refused = picked()
        refused.after(off, 1_100)
        assertEquals(off.copy(noiseKept = true), refused.settle(3_500, mute, state).second)
        assertNull(refused.settle(4_500, mute, state).second)
        // One that says nothing at all is believed to have switched.
        assertNull(picked().settle(3_500, mute, state).second)
    }

    @Test fun aLateAnswerOrALostModeEndsTheWait() {
        assertEquals(off.copy(noiseKept = true), picked().after(off, 3_600))
        assertEquals(NoiseMode.OFF, picked().after(off.copy(noiseModes = listOf(NoiseMode.OFF, NoiseMode.TRANSPARENCY)), 1_100).noise)
        // A new connection starts over.
        assertEquals(off, picked().apply { clear() }.after(off, 1_100))
    }
}
