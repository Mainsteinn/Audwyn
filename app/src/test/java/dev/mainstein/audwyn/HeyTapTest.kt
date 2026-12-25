package dev.mainstein.audwyn

import dev.mainstein.audwyn.bt.BrandState
import dev.mainstein.audwyn.bt.Brands
import dev.mainstein.audwyn.bt.NoiseMode
import dev.mainstein.audwyn.bt.NoiseMode.ANC
import dev.mainstein.audwyn.bt.NoiseMode.OFF
import dev.mainstein.audwyn.bt.NoiseMode.TRANSPARENCY
import dev.mainstein.audwyn.bt.OppoBuds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * OnePlus, OPPO and realme earbuds. The messages are ones recorded from real earbuds and published by people who
 * studied the protocol, not ones made with the class under test: the two dialects of noise control were mixed up here
 * for a long time, and tests written from the same mistake never noticed.
 */
class HeyTapTest {
    private fun hex(s: String) = s.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun ByteArray.text() = joinToString(" ") { "%02X".format(it) }

    /** Earbuds that answer each question from [answers], by its command and payload, or not at all. */
    private class Buds(name: String, services: List<UUID> = emptyList(), val answers: Map<String, String>) {
        var now = 1_000L
        val p = OppoBuds(name.lowercase(), services, { now }, { 1_700_000_000L })
        var s: BrandState = p.initialState
        val asked = mutableListOf<String>()
        /** What stands on the wire, for looking at the bytes themselves. */
        val sent = mutableListOf<ByteArray>()

        fun connect() = apply { take(p.hello()) }

        fun take(frames: List<ByteArray>) {
            for (f in frames) {
                sent += f
                assertEquals(0xAA, f[0].toInt() and 0xFF)
                val command = (f[4].toInt() and 0xFF) or ((f[5].toInt() and 0xFF) shl 8)
                if (command and 0x8000 != 0) continue
                val question = ("%04X ".format(command) + f.drop(9).joinToString(" ") { "%02X".format(it) }).trim()
                asked += question
                val payload = answers[question] ?: continue
                hear(command or 0x8000, f[6].toInt(), payload)
            }
        }

        fun hear(command: Int, number: Int, payload: String, flags: Int = 0) {
            val p = payload.replace(" ", "").chunked(2).filter { it.isNotEmpty() }.map { it.toInt(16).toByte() }.toByteArray()
            read(byteArrayOf(0xAA.toByte(), (7 + p.size).toByte(), flags.toByte(), 0, command.toByte(), (command shr 8).toByte(), number.toByte(), p.size.toByte(), 0) + p)
        }

        /** One byte at a time, so split reads are covered too. */
        fun read(bytes: ByteArray) {
            for (b in bytes) {
                val (out, next) = p.receive(byteArrayOf(b), 1, s)
                if (next != null) s = next
                take(out)
            }
        }

        fun push(payload: String) = hear(0x0204, 0xFF, payload)
        fun wait(ms: Long) = apply { repeat((ms / 500).toInt()) { now += 500; take(p.tick(now)) } }
        fun pick(mode: NoiseMode) = apply { asked.clear(); take(p.setNoise(mode, s)) }
    }

    private val able = "00 FF 77 5A EA 67 0E 20 07"
    private val buds4 = mapOf(
        "0106" to "00 03 01 64 02 64 03 50",
        "0100" to able,
        "0200" to "00 09 01 02 03 04 08 0B F1 F2 F3",
        "0205 03 01 02 03" to "01 03 01 00 02 00 03 00",
        "010C 01 01" to "00 01 01 10 00",
        "010C 02 01" to "00 02 01 07 00",
        "0109" to "00 02 01 03 02 03",
        "0105" to "00 04 " + "1,2,138,2,2,138,3,1,01,3,2,105".toByteArray().joinToString(" ") { "%02X".format(it) },
        "0404 01 01 01" to "00", "0404 01 01 02" to "00", "0404 01 01 04" to "00",
    )

    @Test fun onePlusBudsSayWhatTheyAreAndCanDo() {
        val b = Buds("OnePlus Buds 4", answers = buds4).connect()
        assertEquals("AA 07 00 00 06 01 01 00 00", b.sent[0].text())
        assertEquals("AA 07 00 00 00 01 02 00 00", b.sent[1].text())
        assertEquals(listOf("0106", "0100", "010C 01 01", "010C 02 01", "0200", "0205 03 01 02 03", "0109", "0105"), b.asked)
        assertEquals(listOf(100, 100, 80), listOf(b.s.left, b.s.right, b.s.case))
        assertEquals(ANC, b.s.noise)
        assertEquals(NoiseMode.entries.toSet(), b.s.noiseModes.toSet())
        assertEquals("138.138.105", b.s.firmware)
        assertEquals(true, b.s.inEar)
        assertFalse(b.s.wearTrusted)
        assertEquals("HeyTap", b.s.protocol)
    }

    /** The recorded message for "off", with its number. */
    @Test fun onePlusModesAreSetWithTheirOwnNumbers() {
        val b = Buds("OnePlus Buds 3", answers = buds4 - "0404 01 01 01").connect()
        while (b.sent.last()[6].toInt() != 5) b.take(listOf(b.p.frame(0x0100, ByteArray(0))))
        b.pick(OFF)
        assertEquals("AA 0A 00 00 04 04 06 03 00 01 01 01", b.sent.last().text())
        for ((mode, question) in listOf(ANC to "0404 01 01 02", TRANSPARENCY to "0404 01 01 04", OFF to "0404 01 01 01")) {
            val fresh = Buds("OnePlus Buds Pro 3", answers = buds4).connect().pick(mode)
            // "Accepted" isn't the end of it: the mode is read back.
            assertEquals(listOf(question, "010C 01 01"), fresh.asked)
        }
    }

    @Test fun onePlusReportsAreAnotherTable() {
        val b = Buds("OnePlus Buds Pro 3", answers = buds4).connect()
        fun says(value: String) = b.push("03 01 01 $value").let { b.s.noise }
        // The recorded push after "off".
        b.read(hex("AA 0C 00 00 04 02 FF 05 00 03 01 01 08 00"))
        assertEquals(OFF, b.s.noise)
        for (v in listOf("02 00", "10 00", "20 00", "40 00", "80 00", "00 08")) { says("00 01"); assertEquals(v, ANC, says(v)) }
        for (v in listOf("00 01", "00 02", "04 00", "04")) { says("08 00"); assertEquals(v, TRANSPARENCY, says(v)) }
        for (v in listOf("01 00", "01", "08")) { says("02 00"); assertEquals(v, OFF, says(v)) }
        // The list a long press steps through and the strength "smart" chose are no modes.
        says("00 01")
        b.push("03 02 01 03 00"); assertEquals(TRANSPARENCY, b.s.noise)
        b.push("03 04 01 20 00"); assertEquals(TRANSPARENCY, b.s.noise)
        b.push("03 01 02 40"); assertEquals(TRANSPARENCY, b.s.noise)
        // And a hold on the right earbud is about nothing Audwyn shows.
        val before = b.s
        b.read(hex("AA 0D 00 00 04 02 FF 06 00 F1 02 01 04 08 03")); assertEquals(before, b.s)
    }

    /** On the Buds 4, adapting by itself is a mode next to cancelling: switching back on returns to it. */
    @Test fun adaptiveCancellingComesBack() {
        val b = Buds("OnePlus Buds 4", answers = buds4).connect()
        b.push("03 01 01 00 08"); b.push("03 01 01 08 00")
        assertEquals("0404 01 01 00 08", b.pick(ANC).asked.first())
        b.push("03 01 01 40 00"); b.push("03 01 01 08 00")
        assertEquals("0404 01 01 02", Buds("OnePlus Buds 4", answers = buds4).connect().pick(ANC).asked.first())
    }

    private val air7 = mapOf(
        "0106" to "00 03 01 5A 02 D0 03 00",
        "0100" to able,
        "0200" to "00 03 01 02 03",
        "0205 03 01 02 03" to "01 03 01 00 02 00 03 00",
        "010C 01 01" to "00 01 01 02",
        "010C 02 01" to "00 02 01 0A",
        "0404 01 01 01" to "00", "0404 01 01 02" to "00", "0404 01 01 08" to "00", "0404 01 01 20" to "00",
    )

    @Test fun realmeSetsAndReportsWithTheSameNumbers() {
        val b = Buds("realme Buds Air7 Pro", answers = air7).connect()
        assertEquals(TRANSPARENCY, b.s.noise)
        assertEquals(90, b.s.left); assertEquals(80, b.s.right); assertTrue(b.s.rightCharging)
        assertEquals("0404 01 01 01", b.pick(OFF).asked.first())
        assertEquals("0404 01 01 02", b.pick(TRANSPARENCY).asked.first())
        assertEquals("0404 01 01 08", b.pick(ANC).asked.first())
        // Its shorter messages, with and without the 1.
        b.push("03 01 01 20"); assertEquals(ANC, b.s.noise)
        b.push("03 01 01"); assertEquals(OFF, b.s.noise)
        // Cancelling comes back at the strength it had.
        assertEquals("0404 01 01 20", b.pick(ANC).asked.first())
    }

    /** realme sets a flag of its own, and some models add two bytes or count for themselves. */
    @Test fun realmeFramesDiffer() {
        val b = Buds("realme Buds T110", answers = air7 - "0106").connect()
        assertEquals(listOf("0106"), b.asked)
        b.hear(0x8106, 0x77, "00 02 01 32 02 33", flags = 4)
        assertEquals(50, b.s.left); assertEquals(51, b.s.right)
        assertEquals("0100", b.asked[1])
        b.read(hex("AA 11 08 00 06 81 05 08 00 00 03 01 28 02 29 03 2A BE EF"))
        assertEquals(listOf(40, 41, 42), listOf(b.s.left, b.s.right, b.s.case))
        // Part of a long message: left out whole, and the next one is read.
        b.read(hex("AA 09 01 00 00 AA AA AA AA AA AA AA 0D 00 00 04 02 FF 06 00 01 02 01 14 02 15"))
        assertEquals(20, b.s.left); assertEquals(21, b.s.right)
    }

    /** Which numbers an unknown or older model takes shows in the list for its long press. */
    @Test fun theLongPressListTellsTheDialect() {
        fun ancOf(name: String, cycle: String): String {
            val b = Buds(name, answers = buds4 + ("010C 02 01" to "00 02 01 $cycle") + ("010C 01 01" to "00 01 01 02")).connect()
            return b.pick(ANC).asked.first() + if (b.s.noise == TRANSPARENCY) " was transparency" else " was cancelling"
        }
        assertEquals("0404 01 01 02 was cancelling", ancOf("OnePlus Buds Pro 3", "06 00"))
        assertEquals("0404 01 01 02 was cancelling", ancOf("OnePlus Buds 4", "07 08"))
        assertEquals("0404 01 01 02 was cancelling", ancOf("OPPO Enco X", "03"))
        assertEquals("0404 01 01 08 was transparency", ancOf("My earbuds", "0A"))
        assertEquals("0404 01 01 08 was transparency", ancOf("realme Buds Air 5", "03"))
        // The name is certain, whatever the list says.
        assertEquals("0404 01 01 08 was transparency", ancOf("DIZO Buds Z Pro", "06"))
        // A number only OnePlus has settles it as well.
        val b = Buds("My earbuds", answers = buds4 + ("010C 02 01" to "00 02 01 0A")).connect()
        b.push("03 01 01 00 01")
        assertEquals(TRANSPARENCY, b.s.noise)
        assertEquals("0404 01 01 02", b.pick(ANC).asked.first())
    }

    /** With no earbud in an ear the mode can't be switched, which the screen should say instead of looking broken. */
    @Test fun aRefusalIsPassedOn() {
        val b = Buds("OnePlus Buds 3", answers = buds4 + ("0404 01 01 04" to "0E")).connect().pick(TRANSPARENCY)
        assertEquals(listOf("0404 01 01 04", "010C 01 01"), b.asked)
        assertTrue(b.s.noiseKept); assertEquals(ANC, b.s.noise)
    }

    /** A model without the general number for a mode may still have one of its kinds. */
    @Test fun anUnknownNumberIsTriedAsAKind() {
        val b = Buds("OPPO Enco Free2", answers = buds4 + ("0404 01 01 02" to "01") + ("0404 01 01 10" to "00")).connect().pick(ANC)
        assertEquals(listOf("0404 01 01 02", "0404 01 01 10", "010C 01 01"), b.asked)
        assertFalse(b.s.noiseKept)
        val none = Buds("OPPO Enco Free2", answers = buds4 + ("0404 01 01 02" to "01") + ("0404 01 01 10" to "01")).connect().pick(ANC)
        assertEquals(listOf("0404 01 01 02", "0404 01 01 10", "010C 01 01"), none.asked)
        assertTrue(none.s.noiseKept)
    }

    /** The Nord Buds 3 Pro ask for the time and hang up when nobody tells them. */
    @Test fun theTimeIsTold() {
        val b = Buds("OnePlus Nord Buds 3 Pro", listOf(OppoBuds.UUID_VENDOR), buds4 + ("0200" to "00 02 02 01") + ("0205 02 01 02" to "01 02 01 00 02 00")).connect()
        b.read(hex("AA 0B 00 00 00 05 2A 04 00 00 00 00 00"))
        assertEquals("AA 0C 00 00 00 85 2A 05 00 00 00 F1 53 65", b.sent.last().text())
        // They only offer to tell about wear and battery, so that is all they are asked for, and the mode is looked up.
        assertTrue("0205 02 01 02" in b.asked)
        b.asked.clear(); b.wait(29_000); assertFalse("010C 01 01" in b.asked)
        b.wait(3_000); assertEquals(listOf("010C 01 01"), b.asked)
        // Not where a change is told.
        val told = Buds("OnePlus Buds 4", answers = buds4).connect()
        told.asked.clear(); told.wait(100_000); assertEquals(emptyList<String>(), told.asked)
        told.wait(210_000); assertEquals(listOf("0106"), told.asked)
    }

    /** Earbuds without noise control or a wear sensor aren't asked for them. */
    @Test fun onlyWhatTheModelHasIsAskedFor() {
        val b = Buds("OPPO Enco Buds2", answers = mapOf("0106" to "00 02 01 64 02 5F", "0100" to "00 8F 00 00 00", "0200" to "00 02 02 01", "0201 01" to "00", "0201 02" to "00")).connect()
        assertEquals(listOf("0106", "0100", "0200", "0201 01", "0201 02", "0105"), b.asked)
        assertNull(b.s.noise); assertTrue(b.s.noiseModes.isEmpty())
    }

    /** Questions without an answer are given up one by one, and none of them ends the link. */
    @Test fun silenceIsNoDeadEnd() {
        val b = Buds("OnePlus Buds Z2", answers = buds4 - "0106" - "0100" - "0200").connect()
        assertEquals(listOf("0106"), b.asked)
        b.wait(1_000); assertEquals(1, b.asked.size)
        b.wait(500); assertEquals("0100", b.asked.last())
        b.wait(6_000)
        // Without a word about what it can do, it is asked for everything, the battery once more included.
        assertEquals(listOf("0106", "0100", "010C 01 01", "010C 02 01", "0200", "0205 03 01 02 03", "0109", "0105", "0106"), b.asked)
        assertEquals(ANC, b.s.noise)
        // A mode that gets no answer is sent once more, then the mode is asked for by whoever waits for it.
        val mute = Buds("OnePlus Buds 3", answers = buds4 - "0404 01 01 01").connect().pick(OFF)
        mute.wait(5_000)
        assertEquals(listOf("0404 01 01 01", "0404 01 01 01"), mute.asked)
        mute.take(mute.p.readNoise()); assertEquals("010C 01 01", mute.asked.last())
    }

    /** A tap doesn't wait for a question the earbuds may never answer, and that question isn't forgotten. */
    @Test fun aPickGoesFirst() {
        val b = Buds("realme Buds Air7 Pro", answers = air7).connect()
        assertEquals("0109", b.asked.last())
        assertEquals(listOf("0404 01 01 01", "010C 01 01", "0109"), b.pick(OFF).asked)
        b.wait(5_000); assertEquals("0105", b.asked.last())
    }

    /** Two quick taps: the second one waits for the answer to the first, and nothing in between is sent. */
    @Test fun theLastPickWins() {
        val b = Buds("OnePlus Buds 3", answers = buds4 - "0404 01 01 01").connect().pick(OFF)
        b.take(b.p.setNoise(ANC, b.s)); b.take(b.p.setNoise(TRANSPARENCY, b.s))
        assertEquals(listOf("0404 01 01 01"), b.asked)
        // Even a refusal of the first no longer matters.
        b.hear(0x8404, b.sent.last()[6].toInt(), "0E")
        assertEquals(listOf("0404 01 01 01", "0404 01 01 04", "010C 01 01"), b.asked)
        assertFalse(b.s.noiseKept)
        // One that never gets an answer isn't tried again when there is a newer one.
        val mute = Buds("OnePlus Buds 3", answers = buds4 - "0404 01 01 01").connect().pick(OFF)
        mute.take(mute.p.setNoise(ANC, mute.s)); mute.wait(1_500)
        assertEquals(listOf("0404 01 01 01", "0404 01 01 02", "010C 01 01"), mute.asked)
    }

    @Test fun wearIsOnlyShownOnceItMeansSomething() {
        // The Nord Buds 3r say "out" wherever they are.
        val b = Buds("OnePlus Nord Buds 3r", answers = buds4 + ("0109" to "00 02 01 01 02 01")).connect()
        assertNull(b.s.inEar)
        b.push("02 03 01 04 02 04 03 04"); assertNull(b.s.inEar)
        b.push("02 02 01 07 02 05"); assertEquals(true, b.s.leftInEar); assertEquals(false, b.s.rightInEar)
        // The lid closes: both are in the case, and the levels that were known stay.
        b.push("02 03 01 00 02 00 03 00"); assertEquals(false, b.s.inEar); assertEquals(100, b.s.left)
        // Without a status in front, as some answer.
        b.hear(0x8109, 9, "02 01 03 02 03"); assertEquals(true, b.s.inEar)
        // A list that is shorter than it says is none.
        val before = b.s
        b.push("01 03 01 10 02"); b.push("01 00"); assertEquals(before, b.s)
        b.push("01 01 01 5A"); assertEquals(90, b.s.left); assertEquals(100, b.s.right)
    }

    @Test fun theRightServiceIsUsed() {
        val spp = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        val gaia = UUID.fromString("00001107-d102-11e1-9b23-00025b00a5a5")
        // On OnePlus earbuds the serial port belongs to the chip maker's tools: with the maker's service taken by another app, it is no way around.
        assertEquals(listOf(OppoBuds.UUID_VENDOR), OppoBuds("oneplus buds pro 3", listOf(spp, OppoBuds.UUID_VENDOR, gaia)).uuids)
        assertEquals(listOf(gaia), OppoBuds("oppo enco x", listOf(spp, gaia)).uuids)
        assertEquals(listOf(OppoBuds.UUID_VENDOR, spp), OppoBuds("realme buds air pro", listOf(spp)).uuids)
        fun first(name: String, uuids: List<UUID> = emptyList()) = Brands.candidates(name, uuids).firstOrNull()?.invoke()?.name
        for (n in listOf("OnePlus Buds 3", "OnePlus Nord Buds 3 Pro", "OnePlus Bullets Wireless Z3", "OPPO Enco Air2", "OPPO O-Free", "Enco W51", "realme Buds T110", "realme TechLife Buds T100", "DIZO Buds Z Power")) assertEquals(n, "HeyTap", first(n))
        assertEquals("HeyTap", first("Renamed", listOf(OppoBuds.UUID_VENDOR)))
        assertNull(first("Kitchen radio"))
    }
}
