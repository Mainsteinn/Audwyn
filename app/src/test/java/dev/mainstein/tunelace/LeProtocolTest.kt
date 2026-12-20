package dev.mainstein.tunelace

import dev.mainstein.tunelace.bt.BrandState
import dev.mainstein.tunelace.bt.JblProtocol4
import dev.mainstein.tunelace.bt.LinkLog
import dev.mainstein.tunelace.bt.NoiseMode
import dev.mainstein.tunelace.bt.QualcommGaia
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LeProtocolTest {
    private fun hex(s: String) = s.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test fun jblFramesMatchPublishedCaptures() {
        assertArrayEquals(hex("00dd02000100050018000100ff"), JblProtocol4.set(JblProtocol4.T_ANC, 0xFF))
        assertArrayEquals(hex("00dd020001000500180001007f"), JblProtocol4.set(JblProtocol4.T_ANC, 0x7F))
        assertArrayEquals(hex("00dd02000100050019000100ff"), JblProtocol4.set(JblProtocol4.T_AMBIENT, 0xFF))
        assertArrayEquals(hex("00dd0100010002000c00"), JblProtocol4.get(0x0c))
    }

    @Test fun jblReadsBatteryAndNoise() {
        val p = JblProtocol4()
        var s = p.initialState
        fun feed(f: String) { p.receive(hex(f), hex(f).size, s).second?.let { s = it } }
        // State after "ANC on": ANC ff, Ambient 7f, TalkThru 7f.
        feed("00dd030001001100000018000100ff190001007f1a0001007f")
        assertEquals(NoiseMode.ANC, s.noise)
        assertEquals(listOf(NoiseMode.OFF, NoiseMode.TRANSPARENCY, NoiseMode.ANC), s.noiseModes)
        feed("00dd0300010011000000180001007f19000100ff1a0001007f")
        assertEquals(NoiseMode.TRANSPARENCY, s.noise)
        feed("00dd0300010011000000180001007f190001007f1a0001007f")
        assertEquals(NoiseMode.OFF, s.noise)
        // Headphones report one battery (48 %).
        feed("00dd03000100070000000d000100" + "30")
        assertEquals(48, s.single); assertNull(s.left); assertFalse(s.leftCharging)
        // Earbuds report both; bit 7 means charging.
        feed("00dd030001000c0000000d000100" + "b2" + "0e000100" + "40")
        assertEquals(50, s.left); assertEquals(64, s.right); assertTrue(s.leftCharging)
        assertEquals("JBL", s.protocol)
        // Switching sends exactly the published frames.
        val readBack = JblProtocol4.get(JblProtocol4.T_ANC, JblProtocol4.T_AMBIENT, JblProtocol4.T_TALK_THRU)
        val anc = p.setNoise(NoiseMode.ANC, s)
        assertArrayEquals(hex("00dd02000100050018000100ff"), anc[0]); assertArrayEquals(readBack, anc[1])
        // Off turns ambient sound off too, not only ANC.
        val off = p.setNoise(NoiseMode.OFF, s)
        assertArrayEquals(hex("00dd020001000500180001007f"), off[0])
        assertArrayEquals(hex("00dd020001000500190001007f"), off[1])
        assertArrayEquals(readBack, off[2])
        // A truncated record and a bad status change nothing.
        val before = s
        feed("00dd030001001100000018000100")
        feed("00dd0300010007000100180001007f")
        assertEquals(before.noise, s.noise)
    }

    @Test fun jblHeartbeatEveryThreeSeconds() {
        val p = JblProtocol4()
        assertArrayEquals(hex("00dd02000100040002000000"), p.tick(10_000).first())
        assertTrue(p.tick(11_000).isEmpty())
        assertEquals(1, p.tick(13_000).size)
    }

    @Test fun gaiaOverLeHasNoTransportHeader() {
        val g = QualcommGaia(ble = true)
        assertTrue(g.uuids.isEmpty())
        // Every message starts with the vendor id.
        g.hello().forEach { assertEquals(0x00, it[0].toInt()); assertEquals(0x1D, it[1].toInt()) }
        var s = BrandState()
        fun feed(f: ByteArray) { g.receive(f, f.size, s).second?.let { s = it } }
        val full = QualcommGaia.frame(13, 1, byteArrayOf(1, 80, 2, 70, 3, 40), QualcommGaia.T_RESPONSE)
        feed(full.copyOfRange(4, full.size))
        assertEquals(80, s.left); assertEquals(70, s.right); assertEquals(40, s.case)
        val anc = QualcommGaia.frame(8, 3, byteArrayOf(1), QualcommGaia.T_RESPONSE)
        feed(anc.copyOfRange(4, anc.size))
        assertEquals(NoiseMode.ANC, s.noise)
        assertArrayEquals(hex("001D 1004 04"), g.setNoise(NoiseMode.TRANSPARENCY, s)[0])
    }

    @Test fun reportHidesTheHeadsetAddress() {
        val log = LinkLog()
        log.reset("AA:BB:CC:DD:EE:FF")
        log.received(hex("01 AA BB CC DD EE FF 02 FF EE DD CC BB AA 03"), 15)
        log.sent(ByteArray(100))
        val lines = log.snapshot()
        assertTrue(lines[0].endsWith("01 xx xx xx xx xx xx 02 xx xx xx xx xx xx 03"))
        assertFalse(lines.joinToString().contains("AA BB"))
        assertTrue(lines[1].endsWith("…(+36)"))
        repeat(400) { log.event("x") }
        assertEquals(300, log.snapshot().size)
    }
}
