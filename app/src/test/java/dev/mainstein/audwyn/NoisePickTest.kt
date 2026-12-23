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

    @Test fun thePickStaysWhileTheHeadsetSwitches() {
        val pick = NoisePick().apply { start(NoiseMode.ANC, 1_000) }
        // The old mode once more, then a battery level, then the new mode.
        assertEquals(NoiseMode.ANC, pick.after(off, 1_100).noise)
        val state = off.copy(noise = NoiseMode.ANC)
        assertEquals(NoiseMode.ANC, pick.after(pick.before(state).copy(left = 50), 1_200).noise)
        assertEquals(NoiseMode.ANC, pick.after(state, 1_300).noise)
        // Confirmed: nothing is asked, and what the wearer changes on the headset shows at once.
        assertEquals(0, pick.settle(9_000, asks).first.size)
        assertEquals(NoiseMode.OFF, pick.after(off, 1_400).noise)
    }

    @Test fun aRefusedPickIsAskedAbout() {
        val pick = NoisePick().apply { start(NoiseMode.ANC, 1_000) }
        pick.after(off, 1_100)
        // Something else the headset says is no confirmation.
        pick.after(pick.before(off.copy(noise = NoiseMode.ANC)).copy(left = 50), 1_200)
        assertEquals(0, pick.settle(3_499, asks).first.size)
        assertEquals(1, pick.settle(3_500, asks).first.size)
        // Asked once, and the answer is taken as it is.
        assertEquals(0, pick.settle(4_500, asks).first.size)
        assertEquals(NoiseMode.OFF, pick.after(off, 3_600).noise)
    }

    @Test fun oneThatCantBeAskedShowsWhatItReported() {
        val refused = NoisePick().apply { start(NoiseMode.ANC, 1_000) }
        refused.after(off, 1_100)
        assertEquals(NoiseMode.OFF, refused.settle(3_500, mute).second)
        assertNull(refused.settle(4_500, mute).second)
        // One that says nothing at all is believed to have switched.
        val silent = NoisePick().apply { start(NoiseMode.ANC, 1_000) }
        assertNull(silent.settle(3_500, mute).second)
    }

    @Test fun aLateAnswerOrALostModeEndsTheWait() {
        val late = NoisePick().apply { start(NoiseMode.ANC, 1_000) }
        assertEquals(NoiseMode.OFF, late.after(off, 3_600).noise)
        val gone = NoisePick().apply { start(NoiseMode.ANC, 1_000) }
        assertEquals(NoiseMode.OFF, gone.after(off.copy(noiseModes = listOf(NoiseMode.OFF, NoiseMode.TRANSPARENCY)), 1_100).noise)
    }
}
