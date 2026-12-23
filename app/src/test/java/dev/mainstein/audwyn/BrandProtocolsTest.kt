package dev.mainstein.audwyn

import dev.mainstein.audwyn.bt.BaseusBuds
import dev.mainstein.audwyn.bt.BoseBmap
import dev.mainstein.audwyn.bt.BrandProtocol
import dev.mainstein.audwyn.bt.BrandState
import dev.mainstein.audwyn.bt.Brands
import dev.mainstein.audwyn.bt.FastPairStream
import dev.mainstein.audwyn.bt.HuaweiBuds
import dev.mainstein.audwyn.bt.JabraHeadset
import dev.mainstein.audwyn.bt.JblProtocol4
import dev.mainstein.audwyn.bt.LegacyGaia
import dev.mainstein.audwyn.bt.NoiseMode
import dev.mainstein.audwyn.bt.NothingEar
import dev.mainstein.audwyn.bt.OneMoreSonoFlow
import dev.mainstein.audwyn.bt.OppoBuds
import dev.mainstein.audwyn.bt.SamsungBuds
import dev.mainstein.audwyn.bt.SennheiserGaia
import dev.mainstein.audwyn.bt.SonyMdr
import dev.mainstein.audwyn.bt.SoundcoreBuds
import dev.mainstein.audwyn.bt.UgreenHiTune
import dev.mainstein.audwyn.bt.XiaomiBuds
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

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
    }

    private fun soundcoreReply(command: Int, payload: ByteArray): ByteArray {
        val total = 10 + payload.size
        val f = byteArrayOf(0x09, 0xFF.toByte(), 0, 0, 1, command.toByte(), (command shr 8).toByte(), total.toByte(), 0) +
            payload + byteArrayOf(0)
        f[total - 1] = f.take(total - 1).sumOf { it.toInt() }.toByte()
        return f
    }

    /** A Soundcore device info payload of [size] bytes with [parts] at their places and everything else zero. */
    private fun soundcoreInfo(size: Int, vararg parts: Pair<Int, ByteArray>): ByteArray {
        val p = ByteArray(size)
        for ((at, bytes) in parts) bytes.copyInto(p, at)
        return soundcoreReply(SoundcoreBuds.CMD_INFO, p)
    }

    /** Whole frames as recorded from real headsets, so the header itself is checked and not only what we'd write there. */
    @Test fun soundcoreRecordedFrames() {
        val q30 = Probe(SoundcoreBuds.forName("soundcore life q30", emptyList()))
        assertArrayEquals(hex("08EE00000001010A0002"), q30.p.hello().single())
        q30.feed(hex("09FF00000101030B00021A"))
        assertEquals(40, q30.s.single); assertNull(q30.s.left)
        q30.feed(hex("09FF00000101040B00011A"))
        assertTrue(q30.s.leftCharging)
        q30.feed(hex("09FF00000106010E000202010023"))
        assertEquals(NoiseMode.OFF, q30.s.noise)
        q30.feed(hex("09FF00000106010E000001010020"))
        assertEquals(NoiseMode.ANC, q30.s.noise)
        assertArrayEquals(hex("08EE00000006810E00000101008D"), q30.p.setNoise(NoiseMode.ANC, q30.s).single())
        // The acknowledgement carries no mode.
        q30.feed(hex("09FF00000106810A009A"))
        assertEquals(NoiseMode.ANC, q30.s.noise)

        val buds = Probe(SoundcoreBuds.forName("soundcore liberty air 2 pro", emptyList()))
        buds.feed(hex("09FF00000101030C00030420"))
        assertEquals(60, buds.s.left); assertEquals(80, buds.s.right); assertNull(buds.s.case)
        // Four bytes: what follows the earbuds isn't the case.
        buds.feed(hex("09FF00000101030E000405010227"))
        assertEquals(80, buds.s.left); assertEquals(100, buds.s.right); assertNull(buds.s.case)
        buds.feed(hex("09FF00000101040C0001001B"))
        assertTrue(buds.s.leftCharging); assertFalse(buds.s.rightCharging)
    }

    @Test fun soundcoreBatteryAndNoise() {
        val probe = Probe(SoundcoreBuds.forName("soundcore liberty 4 nc", emptyList()))
        probe.feed(soundcoreReply(SoundcoreBuds.CMD_BATTERY, hex("040503")))
        assertEquals(80, probe.s.left); assertEquals(100, probe.s.right); assertEquals(60, probe.s.case)
        probe.feed(soundcoreReply(SoundcoreBuds.CMD_MODE, hex("0110000100" + "0100")))
        assertEquals(NoiseMode.TRANSPARENCY, probe.s.noise)
        // Switching keeps the model's own trailing settings.
        val set = probe.p.setNoise(NoiseMode.OFF, probe.s).single()
        assertArrayEquals(hex("0210000100" + "0100"), set.copyOfRange(9, set.size - 1))
    }

    @Test fun soundcoreDeviceInfoLayouts() {
        // Earbuds: levels, charging flags, firmware, and further back the sound mode and the case.
        val nc = Probe(SoundcoreBuds.forName("soundcore liberty 4 nc", emptyList()))
        nc.feed(soundcoreInfo(159, 0 to hex("010102040001"), 6 to "05.34".toByteArray(), 126 to hex("00500100010103"), 139 to hex("02")))
        assertEquals(40, nc.s.left); assertEquals(80, nc.s.right); assertEquals(40, nc.s.case)
        assertFalse(nc.s.leftCharging); assertTrue(nc.s.rightCharging)
        assertEquals("05.34", nc.s.firmware); assertEquals(NoiseMode.ANC, nc.s.noise)
        assertEquals(0, nc.sent.size)
        val set = nc.p.setNoise(NoiseMode.TRANSPARENCY, nc.s).single()
        assertArrayEquals(hex("01500100010103"), set.copyOfRange(9, set.size - 1))

        // Newer headphones: one level and the firmware right after it. This one repeats the mode in the third byte.
        val one = Probe(SoundcoreBuds.forName("soundcore space one", emptyList()))
        one.feed(soundcoreInfo(95, 0 to hex("04FF"), 2 to "06.87".toByteArray(), 69 to hex("005000000105")))
        assertEquals(80, one.s.single); assertNull(one.s.left); assertFalse(one.s.leftCharging)
        assertEquals("06.87", one.s.firmware); assertEquals(NoiseMode.ANC, one.s.noise)
        val off = one.p.setNoise(NoiseMode.OFF, one.s).single()
        assertArrayEquals(hex("025002000105"), off.copyOfRange(9, off.size - 1))

        // Older headphones: one level and then the equalizer.
        val q35 = Probe(SoundcoreBuds.forName("soundcore life q35", emptyList()))
        q35.feed(soundcoreInfo(60, 0 to hex("0501FEFE3CB48FA08EB47488"), 35 to hex("02000100"), 39 to "02.30".toByteArray()))
        assertEquals(100, q35.s.single); assertNull(q35.s.left); assertTrue(q35.s.leftCharging)
        assertEquals("02.30", q35.s.firmware); assertEquals(NoiseMode.OFF, q35.s.noise)

        // Percent levels that happen to look like digits are still two earbuds.
        val pro = Probe(SoundcoreBuds.forName("soundcore liberty 4 pro", emptyList()))
        pro.feed(soundcoreInfo(165, 0 to hex("000132340000"), 6 to "03.56".toByteArray(), 37 to hex("09"), 125 to hex("03060000")))
        assertEquals(50, pro.s.left); assertEquals(52, pro.s.right); assertEquals(100, pro.s.case); assertNull(pro.s.single)
        // Its airplane mode is none of the three.
        assertNull(pro.s.noise)

        // What stands where the sound mode should be isn't one: it is asked for instead of being sent back later.
        val other = Probe(SoundcoreBuds.forName("soundcore space one", emptyList()))
        other.feed(soundcoreInfo(95, 0 to hex("04FF"), 2 to "09.10".toByteArray(), 69 to hex("787878787878")))
        assertNull(other.s.noise)
        assertArrayEquals(SoundcoreBuds.frame(SoundcoreBuds.CMD_MODE), other.sent.single())
    }

    @Test fun soundcoreLevelsPerModel() {
        fun levels(name: String, uuids: List<UUID>, payload: String): List<Int?> {
            val p = Probe(SoundcoreBuds.forName(name, uuids))
            p.feed(soundcoreReply(SoundcoreBuds.CMD_BATTERY, hex(payload)))
            return listOf(p.s.left, p.s.right, p.s.case)
        }
        fun control(id: String) = listOf(UUID.fromString("0cf12d31-fac3-4553-bd80-d6832e7$id"))
        // The model number wins over the name, which may be one the user gave.
        assertEquals(listOf(10, 100, null), levels("my buds", control("b395b"), "0009"))
        assertEquals(listOf(100, 60, 100), levels("soundcore space a40", emptyList(), "05030A"))
        assertEquals(listOf(100, 80, null), levels("soundcore life p3", emptyList(), "0504"))
        assertEquals(listOf(30, 40, 50), levels("soundcore p31i", emptyList(), "020304"))
        // Unknown models count in fifths until a level is too high for that.
        assertEquals(listOf(80, 100, null), levels("soundcore x99", emptyList(), "0405"))
        assertEquals(listOf(50, 90, null), levels("soundcore x99", emptyList(), "0408"))
        assertEquals(listOf(64, 7, null), levels("soundcore x99", emptyList(), "4007"))
        assertEquals(listOf(null, 40, null), levels("soundcore x99", emptyList(), "FF02"))
    }

    @Test fun soundcoreNoiseOnlyWhereThereIsSome() {
        fun modes(name: String) = SoundcoreBuds.forName(name, emptyList()).initialState.noiseModes
        assertEquals(3, modes("soundcore life p3").size)
        assertEquals(3, modes("soundcore p41i").size)
        assertEquals(listOf(NoiseMode.OFF, NoiseMode.TRANSPARENCY), modes("soundcore liberty 2 pro+"))
        assertEquals(0, modes("soundcore p20i").size)
        assertEquals(0, modes("soundcore v20i").size)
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

    /** The Sony frame a headset sends, with everything around [payload] made up. */
    private fun sony(payload: String, seq: Int = 0) = SonyMdr.pack(SonyMdr.DATA_MDR, seq, hex(payload))
    private val sonyAck = SonyMdr.pack(SonyMdr.ACK, 1, ByteArray(0))
    private fun asked(frames: List<ByteArray>) = frames.map { SonyMdr.unescape(it, 1, it.size - 2)!! }
        .filter { it[0].toInt() == SonyMdr.DATA_MDR }.map { f -> f.copyOfRange(6, f.size - 1).joinToString("") { "%02x".format(it) } }

    /** The answers of a WF-1000XM5 with the left earbud in its case, as recorded. */
    @Test fun sonyEarbudsReportTheNewBatteryTypes() {
        val probe = Probe(SonyMdr(v2 = true))
        assertEquals(listOf("0000"), asked(probe.p.hello()))
        probe.feed(sonyAck)
        assertEquals(0, probe.sent.size)
        probe.feed(sony("01 00 03 00 30 18 00 00", seq = 1))
        repeat(20) { probe.feed(sonyAck) }
        val questions = asked(probe.sent)
        assertTrue(questions.containsAll(listOf("2209", "220a", "2200", "2201", "6617", "6615", "6622")))
        probe.feed(sony("23 09 00 00 64 00 64 64"))
        probe.feed(sony("23 0a 35 00 1e", seq = 1))
        assertNull(probe.s.present().left); assertEquals(100, probe.s.right); assertEquals(53, probe.s.case)
        probe.feed(sony("67 17 01 00 01 00 14"))
        assertEquals(NoiseMode.OFF, probe.s.noise)
        assertEquals("68170101000014", asked(probe.p.setNoise(NoiseMode.ANC, probe.s)).single())
    }

    /** The version comes from the answer to the first command, not from the service the headset was found on. */
    @Test fun sonyVersionFollowsTheAnswer() {
        val old = Probe(SonyMdr(v2 = true))
        old.p.hello()
        old.feed(sony("01 00 40 10"))
        repeat(9) { old.feed(sonyAck) }
        assertEquals(listOf("1000", "1001", "1002", "6602"), asked(old.sent))
        old.feed(sony("67 02 01 02 02 01 00 00"))
        assertEquals(NoiseMode.ANC, old.s.noise); assertEquals("Sony", old.s.protocol)

        val new = Probe(SonyMdr(v2 = false))
        new.p.hello()
        new.feed(sony("01 00 01 00 00 00 00 00"))
        repeat(9) { new.feed(sonyAck) }
        assertEquals("2209", asked(new.sent).first()); assertEquals("Sony (v2)", new.s.protocol)

        // One that never answers is asked in the version its service stands for.
        var now = 1_000L
        val silent = SonyMdr(v2 = false, clock = { now })
        silent.hello()
        silent.receive(sonyAck, sonyAck.size, silent.initialState)
        now += 3_000
        assertEquals(0, silent.tick(now).size)
        now += 1
        assertEquals(listOf("1000"), asked(silent.tick(now)))
    }

    @Test fun sonyNoiseSettingsOfOtherModels() {
        fun set(answer: String, mode: NoiseMode): String {
            val probe = Probe(SonyMdr(v2 = true))
            probe.p.hello()
            probe.feed(sony("01 00 03 00 00 00 00 00"))
            repeat(20) { probe.feed(sonyAck) }
            probe.feed(sony(answer))
            return asked(probe.p.setNoise(mode, probe.s)).single()
        }
        // WH-1000XM5 and others: the same block under another type.
        assertEquals("68150101000009", set("67 15 01 00 01 00 09", NoiseMode.ANC))
        assertEquals("6815010101000a", set("67 15 01 01 00 00 00", NoiseMode.TRANSPARENCY))
        // WF-1000XM4: the kind of cancelling stands before the voice focus and the level.
        assertEquals("681701010102000a", set("67 17 01 01 00 02 00 00", NoiseMode.TRANSPARENCY))
        assertEquals("6817010100020114", set("67 17 01 00 01 00 01 14", NoiseMode.ANC))
        assertEquals("6817010100030114", set("67 17 01 01 01 03 01 14", NoiseMode.ANC))
        // The adaptive one has more behind the level.
        assertEquals("68190101" + "01000a0102", set("67 19 01 01 00 00 00 01 02", NoiseMode.TRANSPARENCY))
    }

    /** The first bytes of the extended status as recorded from each generation. */
    @Test fun galaxyBudsExtendedStatus() {
        fun status(name: String, payload: String): BrandState {
            val buds = SamsungBuds(SamsungBuds.modelFor(name)!!)
            return Probe(buds).also { it.feed(buds.encode(SamsungBuds.EXTENDED_STATUS_UPDATED, hex(payload))) }.s.present()
        }
        fun BrandState.extra(id: String) = extras.first { it.id == id }.value
        val two = status("Galaxy Buds2", "0a 03 64 64 01 01 11 33 00 03 3f 22 01")
        assertEquals(listOf(100, 100, 51), listOf(two.left, two.right, two.case))
        assertEquals(NoiseMode.ANC, two.noise); assertEquals(3, two.extra(SamsungBuds.X_EQ))
        val live = status("Galaxy Buds Live", "09 01 0f 61 01 00 11 64 00 00 00 22 01")
        assertEquals(listOf(15, 97, 100), listOf(live.left, live.right, live.case))
        assertEquals(NoiseMode.ANC, live.noise); assertEquals(0, live.extra(SamsungBuds.X_EQ)); assertEquals(0, live.extra(SamsungBuds.X_LOCK))
        val plus = status("Galaxy Buds+", "0d 00 57 54 01 00 11 65 00 00 00 03 00 22")
        assertEquals(listOf(87, 84, null), listOf(plus.left, plus.right, plus.case))
        assertEquals(NoiseMode.OFF, plus.noise); assertEquals(3, plus.extra(SamsungBuds.X_EQ)); assertEquals(0, plus.extra(SamsungBuds.X_LOCK))
        val first = status("Galaxy Buds (1234)", "03 00 46 5f 01 00 00 00 00 02 01 07 00 22 01")
        assertEquals(listOf(70, 95, null), listOf(first.left, first.right, first.case))
        assertEquals(NoiseMode.OFF, first.noise); assertEquals(3, first.extra(SamsungBuds.X_EQ))
        val pro = status("Galaxy Buds Pro", "0a 02 59 5e 01 01 13 64 00 01 00 22 00")
        assertEquals(NoiseMode.OFF, pro.noise); assertEquals(1, pro.extra(SamsungBuds.X_EQ)); assertEquals(0, pro.extra(SamsungBuds.X_LOCK))
        // A case that isn't near reads 0.
        val four = status("Galaxy Buds4 Pro", "04 0d 46 59 01 01 11 00 00 00 ff 22 01")
        assertEquals(listOf(70, 89, null), listOf(four.left, four.right, four.case)); assertEquals(NoiseMode.ANC, four.noise)
    }

    @Test fun galaxyBudsNoiseChanges() {
        fun probe(name: String) = Probe(SamsungBuds(SamsungBuds.modelFor(name)!!))
        fun Probe.says(id: Int, payload: String): NoiseMode? { feed((p as SamsungBuds).encode(id, hex(payload))); return s.noise }
        val plus = probe("Galaxy Buds+")
        assertEquals(NoiseMode.TRANSPARENCY, plus.says(SamsungBuds.AMBIENT_MODE_UPDATED, "01"))
        assertEquals(NoiseMode.OFF, plus.says(SamsungBuds.ACKNOWLEDGED, "8000"))
        val live = probe("Galaxy Buds Live")
        assertEquals(NoiseMode.ANC, live.says(SamsungBuds.NOISE_REDUCTION_UPDATED, "01"))
        assertEquals(NoiseMode.OFF, live.says(SamsungBuds.ACKNOWLEDGED, "9800"))
        val three = probe("Galaxy Buds3 Pro")
        assertEquals(NoiseMode.TRANSPARENCY, three.says(SamsungBuds.ACKNOWLEDGED, "7802"))
        // Another setting's acknowledgement says nothing about the noise.
        assertEquals(NoiseMode.TRANSPARENCY, three.says(SamsungBuds.ACKNOWLEDGED, "8601"))
        // Adaptive is none of the three, so none is shown.
        assertNull(three.says(SamsungBuds.NOISE_CONTROLS_UPDATE, "03"))
    }

    /** Switching cancelling off and on again returns to the strength that was set, not to a fixed one. */
    @Test fun cancellingKeepsItsStrength() {
        val nothing = Probe(NothingEar(counter = false))
        nothing.feed(hex("55 0001 03E0 0300 00 01 03 00"))
        nothing.feed(hex("55 0001 03E0 0300 00 01 05 00"))
        assertEquals(NoiseMode.OFF, nothing.s.noise)
        assertEquals(3, nothing.p.setNoise(NoiseMode.ANC, nothing.s)[0][9].toInt())

        val oppo = Probe(OppoBuds())
        oppo.feed(hex("AA 0A 0000 0402 02 0300 03 01 20"))
        assertEquals(NoiseMode.ANC, oppo.s.noise)
        assertEquals(0x20, oppo.p.setNoise(NoiseMode.ANC, oppo.s)[0].last().toInt())

        val qc = Probe(BoseBmap())
        qc.feed(hex("01 06 03 02 03 0B"))
        qc.feed(hex("01 06 03 02 00 0B"))
        assertEquals(NoiseMode.OFF, qc.s.noise)
        assertEquals(3, qc.p.setNoise(NoiseMode.ANC, qc.s).single().last().toInt())
        val nc700 = Probe(BoseBmap())
        nc700.feed(hex("01 05 03 03 0B 03 01"))
        nc700.feed(hex("01 05 03 03 0B 0A 01"))
        assertEquals(NoiseMode.TRANSPARENCY, nc700.s.noise)
        assertArrayEquals(hex("01 05 02 02 03 01"), nc700.p.setNoise(NoiseMode.ANC, nc700.s).first())

        val ugreen = Probe(UgreenHiTune())
        fun reply(body: String): ByteArray {
            val b = hex(body)
            val crc = NothingEar.crc16(b)
            return hex("DDEEFF") + b + byteArrayOf(crc.toByte(), (crc shr 8).toByte())
        }
        ugreen.feed(reply("04 00 04 46 00 00 B2"))
        assertEquals(0xB1, ugreen.p.setNoise(NoiseMode.ANC, ugreen.s).single()[5].toInt() and 0xFF)
        // The answer to that says what is now on.
        ugreen.feed(reply("09 00 01 B1"))
        assertEquals(NoiseMode.ANC, ugreen.s.noise)
    }

    @Test fun oneBatteryHeadphones() {
        // Nothing Headphone (1): a single entry with an id of its own.
        val nothing = Probe(NothingEar(counter = true))
        nothing.feed(hex("55 0001 0740 0300 00 01 06 D0"))
        assertEquals(80, nothing.s.single); assertTrue(nothing.s.leftCharging); assertNull(nothing.s.left)
        // A Huawei neckband also fills the earbuds' parameter, with values that mean nothing.
        val lace = Probe(HuaweiBuds(HuaweiBuds.kindOf("huawei freelace pro")))
        lace.feed(HuaweiBuds.packet(HuaweiBuds.CMD_BATTERY, listOf(1 to hex("5A"), 2 to hex("5A0000"), 3 to hex("01"))))
        assertEquals(90, lace.s.single); assertNull(lace.s.left); assertNull(lace.s.right); assertTrue(lace.s.leftCharging)
        val sennheiser = Probe(SennheiserGaia())
        sennheiser.feed(hex("FF 03 00 01 0495 0703 55"))
        assertEquals(85, sennheiser.s.single); assertNull(sennheiser.s.left)
        val fastPair = Probe(FastPairStream())
        fastPair.feed(hex("03 03 0001 C6"))
        assertEquals(70, fastPair.s.single); assertTrue(fastPair.s.leftCharging)
        fastPair.feed(hex("03 03 0003 50 46 7F"))
        assertEquals(80, fastPair.s.left); assertNull(fastPair.s.case)
    }

    @Test fun noNoiseControlWhereThereIsNone() {
        fun protocol(name: String) = Brands.candidates(name, emptyList()).first()()
        assertEquals(1, protocol("Nothing Ear (open)").hello().size)
        assertEquals(2, protocol("Nothing Ear (a)").hello().size)
        assertEquals(1, protocol("HUAWEI FreeClip").hello().size)
        assertEquals("Huawei", protocol("荣耀Earbuds 3 Pro").name)
        assertEquals(emptyList<NoiseMode>(), protocol("REDMI Buds 8 Active").initialState.noiseModes)
        assertEquals(emptyList<NoiseMode>(), protocol("Redmi Buds 6 Play").initialState.noiseModes)
        assertEquals(3, protocol("Redmi Buds 6 Lite").initialState.noiseModes.size)
        assertEquals(3, protocol("Xiaomi Buds 5 Pro").initialState.noiseModes.size)
        // Sennheiser: only what the headset answered for.
        val probe = Probe(SennheiserGaia())
        probe.feed(hex("FF 03 00 01 0495 1B05 00"))
        assertEquals(listOf(NoiseMode.OFF, NoiseMode.ANC), probe.s.noiseModes)
        probe.feed(hex("FF 03 00 01 0495 1905 00"))
        assertEquals(3, probe.s.noiseModes.size); assertEquals(NoiseMode.OFF, probe.s.noise)
    }

    @Test fun huaweiSwitchesOffWithoutALevel() {
        val probe = Probe(HuaweiBuds())
        probe.feed(HuaweiBuds.packet(HuaweiBuds.CMD_NOISE_GET, listOf(1 to hex("0301"))))
        fun set(mode: NoiseMode) = probe.p.setNoise(mode, probe.s).first()
        assertArrayEquals(HuaweiBuds.packet(HuaweiBuds.CMD_NOISE_SET, listOf(1 to hex("0000"))), set(NoiseMode.OFF))
        assertArrayEquals(HuaweiBuds.packet(HuaweiBuds.CMD_NOISE_SET, listOf(1 to hex("02FF"))), set(NoiseMode.TRANSPARENCY))
    }

    @Test fun jabraFollowsTheHeadsetsButton() {
        val probe = Probe(JabraHeadset())
        val hello = probe.p.hello()
        assertArrayEquals(hex("04 09 02 8A 0D4C 00000000"), hello[2])
        assertArrayEquals(hex("04 09 04 8A 0D4C 00000210"), hello[4])
        probe.feed(hex("09 04 07 C6 0D4C"))
        assertEquals(0, probe.sent.size)
        probe.feed(hex("09 04 08 09 0D4C 09 01 04"))
        assertArrayEquals(hex("04 09 05 47 13BE 01"), probe.sent.single())
        assertEquals(0, probe.p.tick(1_000).size)
        assertEquals(0, probe.p.tick(15_999).size)
        assertArrayEquals(hex("04 09 06 46 FC00"), probe.p.tick(16_000).single())
    }

    @Test fun jblOffLeavesOutWhatTheHeadsetLacks() {
        val p = JblProtocol4()
        val ambientOnly = BrandState(noiseModes = listOf(NoiseMode.OFF, NoiseMode.TRANSPARENCY))
        assertEquals(2, p.setNoise(NoiseMode.OFF, ambientOnly).size)
        assertEquals(3, p.setNoise(NoiseMode.OFF, ambientOnly.copy(noiseModes = NoiseMode.entries)).size)
    }

    @Test fun zeroMeansNotThere() {
        val s = BrandState(left = 0, right = 40, case = 0, single = 0, noise = NoiseMode.ANC)
        assertEquals(BrandState(right = 40, single = 0, noise = NoiseMode.ANC), s.present())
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
