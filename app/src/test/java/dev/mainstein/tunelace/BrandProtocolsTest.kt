package dev.mainstein.tunelace

import dev.mainstein.tunelace.bt.BaseusBuds
import dev.mainstein.tunelace.bt.BoseBmap
import dev.mainstein.tunelace.bt.BrandProtocol
import dev.mainstein.tunelace.bt.BrandState
import dev.mainstein.tunelace.bt.Brands
import dev.mainstein.tunelace.bt.HuaweiBuds
import dev.mainstein.tunelace.bt.JabraHeadset
import dev.mainstein.tunelace.bt.LegacyGaia
import dev.mainstein.tunelace.bt.NoiseMode
import dev.mainstein.tunelace.bt.NothingEar
import dev.mainstein.tunelace.bt.OneMoreSonoFlow
import dev.mainstein.tunelace.bt.OppoBuds
import dev.mainstein.tunelace.bt.SennheiserGaia
import dev.mainstein.tunelace.bt.SoundcoreBuds
import dev.mainstein.tunelace.bt.UgreenHiTune
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrandProtocolsTest {
    private fun hex(s: String) = s.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    /** Feeds frames one byte at a time, so every parser also has to cope with split reads. */
    private class Probe(val p: BrandProtocol) {
        var s: BrandState = p.initialState
        val sent = mutableListOf<ByteArray>()
        fun feed(f: ByteArray) {
            for (b in f) {
                val (out, n) = p.receive(byteArrayOf(b), 1, s)
                sent += out
                if (n != null) s = n
            }
        }
    }

    @Test fun checksumsMatchStandardVectors() {
        val check = "123456789".toByteArray()
        assertEquals(0x4B37, NothingEar.crc16(check))
        assertEquals(0x31C3, HuaweiBuds.crc16(check, check.size))
    }

    @Test fun nothingBatteryCaseAndNoise() {
        val probe = Probe(NothingEar(counter = false))
        val hello = probe.p.hello()
        assertEquals(0x55, hello[0][0].toInt() and 0xFF)
        // The request carries a CRC (control bit 0x20) over the whole frame.
        val req = hello[0]
        val crc = NothingEar.crc16(req, req.size - 2)
        assertEquals(crc, (req[req.size - 2].toInt() and 0xFF) or ((req[req.size - 1].toInt() and 0xFF) shl 8))
        // Reply without CRC: battery left 80, right 85 charging, case 64.
        probe.feed(hex("55 0001 0740 0700 00 03 02 50 03 D5 04 40"))
        assertEquals(80, probe.s.left); assertEquals(85, probe.s.right); assertEquals(64, probe.s.case)
        assertTrue(probe.s.rightCharging); assertFalse(probe.s.leftCharging)
        // Noise report: transparency.
        probe.feed(hex("55 0001 03E0 0300 00 01 07 00"))
        assertEquals(NoiseMode.TRANSPARENCY, probe.s.noise)
        val set = probe.p.setNoise(NoiseMode.ANC, probe.s)
        assertEquals(2, set.size)
        assertEquals(0x0F, set[0][3].toInt() and 0xFF); assertEquals(0xF0, set[0][4].toInt() and 0xFF)
        assertEquals(1, set[0][9].toInt())
    }

    @Test fun nothingCounterChoice() {
        assertFalse(NothingEar.usesCounter("nothing ear (2)"))
        assertFalse(NothingEar.usesCounter("cmf buds 2"))
        assertTrue(NothingEar.usesCounter("cmf buds 2a"))
        assertTrue(NothingEar.usesCounter("nothing ear (a)"))
    }

    @Test fun oppoBatteryAndNoise() {
        val probe = Probe(OppoBuds())
        val hello = probe.p.hello()
        assertEquals(0xAA, hello[0][0].toInt() and 0xFF)
        assertEquals(7, hello[0][1].toInt())
        probe.feed(hex("AA 0F 0000 0681 00 0800 00 03 01 5A 02 D0 03 32"))
        assertEquals(90, probe.s.left); assertEquals(80, probe.s.right); assertEquals(50, probe.s.case)
        assertTrue(probe.s.rightCharging)
        probe.feed(hex("AA 0B 0000 0C81 01 0400 00 01 01 02"))
        assertEquals(NoiseMode.TRANSPARENCY, probe.s.noise)
        // Pushed after subscribing: noise switched to cancelling on the earbuds.
        probe.feed(hex("AA 0A 0000 0402 02 0300 03 01 08"))
        assertEquals(NoiseMode.ANC, probe.s.noise)
    }

    @Test fun huaweiBatteryAndNoise() {
        val probe = Probe(HuaweiBuds())
        probe.feed(HuaweiBuds.packet(HuaweiBuds.CMD_BATTERY, listOf(2 to hex("643C1E"), 3 to hex("000001"))))
        assertEquals(100, probe.s.left); assertEquals(60, probe.s.right); assertEquals(30, probe.s.case)
        assertTrue(probe.s.caseCharging)
        probe.feed(HuaweiBuds.packet(HuaweiBuds.CMD_NOISE_GET, listOf(1 to hex("0001"))))
        assertEquals(NoiseMode.ANC, probe.s.noise)
        // A frame with a broken checksum is ignored.
        val bad = HuaweiBuds.packet(HuaweiBuds.CMD_NOISE_GET, listOf(1 to hex("0002")))
        bad[bad.size - 1] = (bad[bad.size - 1] + 1).toByte()
        probe.feed(bad)
        assertEquals(NoiseMode.ANC, probe.s.noise)
        // Changing it on the earbuds makes us read it again.
        probe.feed(HuaweiBuds.packet(HuaweiBuds.CMD_NOISE_CHANGED, listOf(1 to hex("02"))))
        assertEquals(1, probe.sent.size)
    }

    @Test fun huaweiWearIsShownButNotTrusted() {
        val probe = Probe(HuaweiBuds())
        probe.feed(HuaweiBuds.packet(HuaweiBuds.CMD_NOISE_CHANGED, listOf(8 to hex("01"))))
        assertEquals(true, probe.s.inEar)
        assertEquals(false, probe.s.wearTrusted)
        // A pure wear notification doesn't ask for the noise mode again.
        assertEquals(0, probe.sent.size)
        probe.feed(HuaweiBuds.packet(HuaweiBuds.CMD_NOISE_CHANGED, listOf(9 to hex("00"))))
        assertEquals(false, probe.s.inEar)
        assertEquals("out (not used to pause yet)", dev.mainstein.tunelace.ui.wearLine(probe.s))
    }

    private fun soundcoreReply(command: Int, payload: ByteArray): ByteArray {
        val total = 10 + payload.size
        val f = byteArrayOf(0xFF.toByte(), 0x09, 0, 0, 1, command.toByte(), (command shr 8).toByte(), total.toByte(), 0) +
            payload + byteArrayOf(0)
        f[total - 1] = f.take(total - 1).sumOf { it.toInt() }.toByte()
        return f
    }

    @Test fun soundcoreBatteryAndNoise() {
        val sc = SoundcoreBuds.forName("soundcore liberty 4 nc", emptyList())
        val req = sc.hello()[0]
        assertEquals(req.take(req.size - 1).sumOf { it.toInt() }.toByte(), req.last())
        val probe = Probe(sc)
        probe.feed(soundcoreReply(SoundcoreBuds.CMD_BATTERY, hex("040503")))
        assertEquals(80, probe.s.left); assertEquals(100, probe.s.right); assertEquals(60, probe.s.case)
        probe.feed(soundcoreReply(SoundcoreBuds.CMD_AUDIO, hex("0110000100" + "0100")))
        assertEquals(NoiseMode.TRANSPARENCY, probe.s.noise)
        // Switching keeps the model's own trailing settings.
        val set = probe.p.setNoise(NoiseMode.OFF, probe.s).single()
        assertEquals(10 + 7, set.size)
        assertEquals(2, set[9].toInt())
        assertEquals(1, set[14].toInt())
    }

    @Test fun sennheiserBatteryAndNoise() {
        val probe = Probe(SennheiserGaia())
        probe.feed(hex("FF 03 00 03 0495 0703 50 46 00"))
        assertEquals(80, probe.s.left); assertEquals(70, probe.s.right); assertEquals(0, probe.s.case)
        probe.feed(hex("FF 03 00 01 0495 1B05 01"))
        probe.feed(hex("FF 03 00 01 0495 1905 00"))
        assertEquals(NoiseMode.ANC, probe.s.noise)
        // Transparent hearing: switch cancelling state untouched, transparency on.
        val set = probe.p.setNoise(NoiseMode.TRANSPARENCY, probe.s)
        assertEquals(0x18, set[0][6].toInt()); assertEquals(0x04, set[0][7].toInt()); assertEquals(1, set[0][8].toInt())
    }

    @Test fun boseBatteryAndNoise() {
        val probe = Probe(BoseBmap())
        probe.feed(hex("02 02 03 01 37"))
        assertEquals(55, probe.s.single)
        probe.feed(hex("01 05 03 03 0A 00 01"))
        assertEquals(NoiseMode.ANC, probe.s.noise)
        assertEquals(3, probe.p.setNoise(NoiseMode.TRANSPARENCY, probe.s).size)
    }

    @Test fun jabraBatteryAndNoise() {
        val probe = Probe(JabraHeadset())
        probe.feed(hex("09 04 00 C8 12 02 00 4B"))
        assertEquals(75, probe.s.single)
        probe.feed(hex("09 04 01 C7 13 BE 04"))
        assertEquals(NoiseMode.ANC, probe.s.noise)
        val set = probe.p.setNoise(NoiseMode.OFF, probe.s)[0]
        assertEquals(0x88, set[3].toInt() and 0xFF); assertEquals(1, set[7].toInt())
    }

    @Test fun ugreenStateWithChecksum() {
        val body = hex("04 00 04 46 00 00 D2")
        val crc = NothingEar.crc16(body)
        val frame = hex("DDEEFF") + body + byteArrayOf(crc.toByte(), (crc shr 8).toByte())
        val probe = Probe(UgreenHiTune())
        probe.feed(frame)
        assertEquals(70, probe.s.single)
        assertEquals(NoiseMode.TRANSPARENCY, probe.s.noise)
    }

    @Test fun legacyGaiaEarbuds() {
        val probe = Probe(LegacyGaia.earfun())
        probe.feed(hex("FF 04 00 02 000A 8306 00 3C"))
        probe.feed(hex("FF 04 00 02 000A 8317 00 14"))
        probe.feed(hex("FF 04 00 02 000A 8315 00 01"))
        assertEquals(60, probe.s.left); assertEquals(20, probe.s.case)
        assertEquals(NoiseMode.ANC, probe.s.noise)
        assertNull(probe.s.right)
    }

    @Test fun baseusAndOneMore() {
        val b = Probe(BaseusBuds())
        b.feed(hex("AA 02 50 00 46 01 AA 27 20 00"))
        assertEquals(80, b.s.left); assertEquals(70, b.s.right); assertEquals(32, b.s.case)
        val o = Probe(OneMoreSonoFlow())
        o.feed(hex("01 01 00 5F 00 00 00 00 00 03"))
        assertEquals(NoiseMode.TRANSPARENCY, o.s.noise)
    }

    @Test fun candidatesPickTheBrand() {
        fun first(name: String) = Brands.candidates(name, emptyList()).first()().name
        assertEquals("Nothing", first("Nothing Ear (2)"))
        assertEquals("HeyTap", first("OPPO Enco Air2"))
        assertEquals("Huawei", first("HUAWEI FreeBuds Pro 3"))
        assertEquals("Soundcore", first("soundcore Liberty 4 NC"))
        assertEquals("Sennheiser", first("MOMENTUM TW 4"))
        assertEquals("Xiaomi", first("Redmi Buds 5 Pro"))
        assertEquals("EarFun", first("EarFun Free Pro 3"))
        assertEquals("Nothing", first("CMF Buds 2"))
        assertEquals("HeyTap", first("OnePlus Buds Pro 2"))
    }
}
