package dev.mainstein.tunelace

import dev.mainstein.tunelace.bt.BrandState
import dev.mainstein.tunelace.bt.Brands
import dev.mainstein.tunelace.bt.FastPairStream
import dev.mainstein.tunelace.bt.NoiseMode
import dev.mainstein.tunelace.bt.QualcommGaia
import dev.mainstein.tunelace.bt.QualcommGaia.Companion.T_RESPONSE
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GenericProtocolTest {
    private fun hex(s: String) = s.split(" ").map { it.toInt(16).toByte() }.toByteArray()

    @Test fun gaiaFrameLayout() {
        // Audio curation get mode: feature 8, command 3 -> command value 0x1003.
        assertArrayEquals(hex("FF 04 00 00 00 1D 10 03"), QualcommGaia.frame(8, 3))
        // Battery levels for left, right and case: feature 13, command 1.
        assertArrayEquals(hex("FF 04 00 03 00 1D 1A 01 01 02 03"), QualcommGaia.frame(13, 1, byteArrayOf(1, 2, 3)))
    }

    @Test fun gaiaBatteryAndNoise() {
        val g = QualcommGaia()
        var s = BrandState()
        fun feed(f: ByteArray) { val (_, n) = g.receive(f, f.size, s); if (n != null) s = n }
        // Supported batteries reply makes it ask for exactly those.
        val (reply, _) = g.receive(QualcommGaia.frame(13, 0, byteArrayOf(1, 2, 3), T_RESPONSE).let { it }, 11, s)
        assertArrayEquals(QualcommGaia.frame(13, 1, byteArrayOf(1, 2, 3)), reply.single())
        feed(QualcommGaia.frame(13, 1, byteArrayOf(1, 80, 2, 75, 3, 0xFF.toByte()), T_RESPONSE))
        assertEquals(80, s.left); assertEquals(75, s.right); assertNull(s.case)
        // Split across two reads, with the count byte some firmware puts first.
        val f = QualcommGaia.frame(13, 1, byteArrayOf(1, 3, 55), 1)
        g.receive(f.copyOfRange(0, 5), 5, s).second?.let { s = it }
        g.receive(f.copyOfRange(5, f.size), f.size - 5, s).second?.let { s = it }
        assertEquals(55, s.case)
        assertEquals("Qualcomm GAIA", s.protocol)
        // Audio curation answers with an index; ANC v1 answering later must not override it.
        feed(QualcommGaia.frame(8, 3, byteArrayOf(2), T_RESPONSE))
        feed(QualcommGaia.frame(2, 1, byteArrayOf(1), T_RESPONSE))
        assertEquals(NoiseMode.TRANSPARENCY, s.noise)
        assertEquals(3, s.noiseModes.size)
        // ...but is set with a bit mask, followed by a read back.
        val set = g.setNoise(NoiseMode.ANC, s)
        assertArrayEquals(hex("FF 04 00 01 00 1D 10 04 02"), set[0])
        assertArrayEquals(QualcommGaia.frame(8, 3), set[1])
        // Space Travel 2 style firmware reads ANC back as 3: the answer to that query is learned.
        feed(QualcommGaia.frame(8, 3, byteArrayOf(3), T_RESPONSE))
        assertEquals(NoiseMode.ANC, s.noise)
        g.setNoise(NoiseMode.OFF, s)
        feed(QualcommGaia.frame(8, 3, byteArrayOf(0), T_RESPONSE))
        assertEquals(NoiseMode.OFF, s.noise)
        // A later switch on the earbuds that reads back 3 is now shown as ANC.
        feed(QualcommGaia.frame(8, 3, byteArrayOf(3), T_RESPONSE))
        assertEquals(NoiseMode.ANC, s.noise)
        // The headset echoes the old value before switching: that echo must not be learned as the new mode.
        g.setNoise(NoiseMode.OFF, s)
        feed(QualcommGaia.frame(8, 3, byteArrayOf(3), T_RESPONSE))
        feed(QualcommGaia.frame(8, 3, byteArrayOf(0), T_RESPONSE))
        assertEquals(NoiseMode.OFF, s.noise)
        feed(QualcommGaia.frame(8, 3, byteArrayOf(3), T_RESPONSE))
        assertEquals(NoiseMode.ANC, s.noise)
        // A bogus long frame doesn't block the real one behind it.
        feed(hex("FF 04 02 F0 00") + QualcommGaia.frame(8, 3, byteArrayOf(0), T_RESPONSE))
        assertEquals(NoiseMode.OFF, s.noise)
    }

    @Test fun gaiaIgnoresGarbage() {
        val g = QualcommGaia()
        val junk = hex("12 FF 07 00 03 AA BB CC DD")
        assertNull(g.receive(junk, junk.size, BrandState()).second)
    }

    @Test fun fastPairBatteryAndAnc() {
        val fp = FastPairStream()
        var s = fp.initialState
        val battery = hex("03 03 00 03 57 C1 7F")
        s = fp.receive(battery, battery.size, s).second!!
        assertEquals(87, s.left); assertEquals(65, s.right); assertNull(s.case)
        assertTrue(s.rightCharging)
        // Transparent, off and ANC supported; currently off.
        val anc = hex("08 13 00 04 02 A8 A8 20")
        s = fp.receive(anc, anc.size, s).second!!
        assertEquals(listOf(NoiseMode.OFF, NoiseMode.TRANSPARENCY, NoiseMode.ANC), s.noiseModes)
        assertEquals(NoiseMode.OFF, s.noise)
        assertTrue(!s.noiseSettable)
    }

    @Test fun candidatesByServiceAndName() {
        val gaia = listOf(QualcommGaia.UUID_GAIA)
        assertEquals("Qualcomm GAIA", Brands.candidates("Space Travel 2", emptyList()).single()().name)
        val both = Brands.candidates("Some Buds", gaia + FastPairStream.UUID_STREAM).map { it().name }
        assertEquals(listOf("Qualcomm GAIA", "Google Fast Pair"), both)
        assertTrue(Brands.candidates("Generic", emptyList()).isEmpty())
    }
}
