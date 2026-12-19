package dev.mainstein.tunelace

import dev.mainstein.tunelace.audio.AppNoise
import dev.mainstein.tunelace.bt.BrandState
import dev.mainstein.tunelace.bt.FastPairStream
import dev.mainstein.tunelace.bt.JblProtocol4
import dev.mainstein.tunelace.bt.NoiseMode
import dev.mainstein.tunelace.bt.QualcommGaia
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AutomationTest {
    @Test fun appNoiseSwitchesAndRestores() {
        var mode: NoiseMode? = NoiseMode.TRANSPARENCY
        val calls = ArrayList<NoiseMode>()
        val a = AppNoise(apply = { mode = it; calls += it }, current = { mode })
        a.opened(1, null)
        assertEquals(NoiseMode.TRANSPARENCY, mode)
        a.opened(10, NoiseMode.ANC)
        assertEquals(NoiseMode.ANC, mode)
        a.opened(11, NoiseMode.OFF)
        assertEquals(NoiseMode.OFF, mode)
        a.closed(11)
        assertEquals(NoiseMode.ANC, mode)
        a.closed(99)
        a.closed(10)
        assertEquals(NoiseMode.TRANSPARENCY, mode)
        assertEquals(listOf(NoiseMode.ANC, NoiseMode.OFF, NoiseMode.ANC, NoiseMode.TRANSPARENCY), calls)
        // After a headset change there is nothing to put back.
        a.opened(12, NoiseMode.ANC); a.reset(); a.closed(12)
        assertEquals(NoiseMode.ANC, mode)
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
