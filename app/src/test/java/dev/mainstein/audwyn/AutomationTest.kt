package dev.mainstein.audwyn

import dev.mainstein.audwyn.audio.AppNoise
import dev.mainstein.audwyn.bt.BrandState
import dev.mainstein.audwyn.bt.FastPairStream
import dev.mainstein.audwyn.bt.JblProtocol4
import dev.mainstein.audwyn.bt.NoiseMode
import dev.mainstein.audwyn.bt.QualcommGaia
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AutomationTest {
    @Test fun appNoiseSwitchesAndRestores() {
        var mode: NoiseMode? = NoiseMode.TRANSPARENCY
        val calls = ArrayList<NoiseMode>()
        val rules = mapOf("music" to NoiseMode.ANC, "radio" to NoiseMode.OFF)
        val a = AppNoise(apply = { mode = it; calls += it }, current = { mode }, rule = { rules[it] }, modes = { NoiseMode.entries })
        a.opened(1, "game")
        assertEquals(NoiseMode.TRANSPARENCY, mode)
        a.opened(10, "music")
        assertEquals(NoiseMode.ANC, mode)
        a.opened(11, "radio")
        assertEquals(NoiseMode.OFF, mode)
        a.closed(11); a.settle()
        assertEquals(NoiseMode.ANC, mode)
        a.closed(99); a.settle()
        a.closed(10); a.settle()
        assertEquals(NoiseMode.TRANSPARENCY, mode)
        assertEquals(listOf(NoiseMode.ANC, NoiseMode.OFF, NoiseMode.ANC, NoiseMode.TRANSPARENCY), calls)
        // After a headset change there is nothing to put back.
        a.opened(12, "music"); a.reset(); a.closed(12); a.settle()
        assertEquals(NoiseMode.ANC, mode)
    }

    /** The headset, its rules and what it was told, for the cases below. */
    private class Noise {
        var mode: NoiseMode? = NoiseMode.OFF
        var modes: List<NoiseMode>? = NoiseMode.entries
        val rules = HashMap<String, NoiseMode>()
        val rule = AppNoise({ mode = it }, { mode }, { rules[it] }, { modes })
    }

    @Test fun aRuleWaitsForTheHeadset() = Noise().run {
        rules["music"] = NoiseMode.ANC
        // Music goes on by itself while the headset's controls are still connecting.
        modes = null
        rule.reset(); rule.opened(1, "music")
        assertEquals(NoiseMode.OFF, mode)
        modes = listOf(NoiseMode.OFF, NoiseMode.ANC); mode = NoiseMode.TRANSPARENCY // the mode to set on connect
        rule.update(true)
        assertEquals(NoiseMode.ANC, mode)
        // The controls drop and come back: nothing is set again, and the mode from before is still known.
        modes = null; rule.update(true); modes = NoiseMode.entries; rule.update(true)
        assertEquals(NoiseMode.ANC, mode)
        rule.closed(1); rule.settle()
        assertEquals(NoiseMode.TRANSPARENCY, mode)
    }

    @Test fun theUsersOwnChoiceStays() = Noise().run {
        rules["music"] = NoiseMode.ANC
        rule.opened(1, "music")
        mode = NoiseMode.TRANSPARENCY // switched by hand while it plays
        rule.opened(1, "music"); rule.update(true)
        assertEquals(NoiseMode.TRANSPARENCY, mode)
        rule.closed(1); rule.settle()
        assertEquals(NoiseMode.TRANSPARENCY, mode)
    }

    @Test fun theNextTrackKeepsTheMode() {
        val calls = ArrayList<NoiseMode>()
        var mode: NoiseMode? = NoiseMode.OFF
        val a = AppNoise({ mode = it; calls += it }, { mode }, { NoiseMode.ANC }, { NoiseMode.entries })
        a.opened(1, "music")
        repeat(5) { a.closed(it + 1); a.opened(it + 2, "music") }
        assertEquals(listOf(NoiseMode.ANC), calls)
        a.closed(6); a.settle()
        assertEquals(listOf(NoiseMode.ANC, NoiseMode.OFF), calls)
    }

    @Test fun musicFromBeforeTheHeadsetCounts() = Noise().run {
        rules["music"] = NoiseMode.ANC
        modes = null
        rule.opened(1, "music") // from the phone's speaker
        rule.reset(); modes = NoiseMode.entries
        rule.update(true)
        assertEquals(NoiseMode.ANC, mode)
        // Only when it plays, and only the app that came last: the others may have stopped long ago without a word.
        rule.reset(); mode = NoiseMode.OFF
        rule.update(false)
        assertEquals(NoiseMode.OFF, mode)
        rule.opened(2, "game"); rule.update(true)
        assertEquals(NoiseMode.OFF, mode)
        // Playing again, it says so.
        rule.opened(1, "music")
        assertEquals(NoiseMode.ANC, mode)
    }

    @Test fun aRuleSetWhileTheAppPlaysStarts() = Noise().run {
        rule.opened(1, "music")
        rules["music"] = NoiseMode.ANC; rule.update(true)
        assertEquals(NoiseMode.ANC, mode)
        rules["music"] = NoiseMode.TRANSPARENCY; rule.update(true)
        assertEquals(NoiseMode.TRANSPARENCY, mode)
        rules.clear(); rule.update(true)
        assertEquals(NoiseMode.OFF, mode)
        // A mode this headset doesn't have changes nothing.
        modes = listOf(NoiseMode.OFF, NoiseMode.ANC); rules["music"] = NoiseMode.TRANSPARENCY; rule.update(true)
        assertEquals(NoiseMode.OFF, mode)
    }

    @Test fun firmwareVersions() {
        val g = QualcommGaia()
        var s = BrandState()
        val f = QualcommGaia.frame(0, 5, "1.4.2\u0000junk".encodeToByteArray(), QualcommGaia.T_RESPONSE)
        g.receive(f, f.size, s).second?.let { s = it }
        assertEquals("1.4.2", s.firmware)

        val fp = FastPairStream()
        var t = BrandState()
        val m = FastPairStream.frame(3, 9, "v2.0\n\u0007".encodeToByteArray())
        fp.receive(m, m.size, t).second?.let { t = it }
        assertEquals("v2.0", t.firmware)

        val j = JblProtocol4()
        val r = "00dd03000100090000000c000300192b0a".chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        assertEquals("25.43.10", j.receive(r, r.size, BrandState()).second!!.firmware)
        assertNull(j.receive(r.copyOf(r.size - 1), r.size - 1, BrandState()).second?.firmware)
    }
}
