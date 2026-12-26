package dev.mainstein.audwyn

import android.bluetooth.BluetoothSocket
import dev.mainstein.audwyn.bt.AirPodsControl
import dev.mainstein.audwyn.bt.AirPodsParser
import dev.mainstein.audwyn.bt.AppleModel
import dev.mainstein.audwyn.bt.AppleModelGuess
import dev.mainstein.audwyn.bt.BrandState
import dev.mainstein.audwyn.bt.Brands
import dev.mainstein.audwyn.bt.ClassicL2cap
import dev.mainstein.audwyn.bt.Extra
import dev.mainstein.audwyn.bt.Headset
import dev.mainstein.audwyn.bt.NoiseMode
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadow.api.Shadow

/** AirPods Pro 2 that answer with the messages real ones were recorded with. They only talk once greeted and asked. */
class FakeAirPods {
    @Volatile var mode = 2
    /** What was asked to be set. */
    val set = CopyOnWriteArrayList<String>()
    val opened = AtomicInteger()
    @Volatile var socket: BluetoothSocket? = null
    @Volatile private var greeted = false
    @Volatile private var able = false

    fun open(): BluetoothSocket = Shadow.newInstanceOf(BluetoothSocket::class.java).also { s ->
        socket = s
        greeted = false; able = false
        opened.incrementAndGet()
        val from = shadowOf(s).outputStreamSink
        thread(isDaemon = true) {
            runCatching {
                while (true) {
                    val head = from.take(4) ?: return@thread
                    if (head == "00 00 04 00") { from.take(12); greeted = true; say("01 00 04 00 00 00 01 00 02 00 00 00 00 00 00 00"); continue }
                    check(head == "04 00 04 00" && greeted) { head }
                    when (from.take(2)) {
                        "4D 00" -> { from.take(8); able = true; say("04 00 04 00 2B 00 00 00 00 00") }
                        "0F 00" -> { from.take(4); all() }
                        "09 00" -> {
                            val c = from.take(5)!!
                            set += c
                            if (c.startsWith("0D")) {
                                // Without being told that the phone can do it, Adaptive becomes something else.
                                mode = c.substring(3, 5).toInt(16).let { if (it == 4 && !able) 3 else it }
                                say("04 00 04 00 09 00 0D %02X 00 00 00".format(mode))
                            } else say("04 00 04 00 09 00 $c")
                        }
                        else -> error("unknown")
                    }
                }
            }
        }
    }

    private fun all() {
        say(BATTERY); say(IN_EARS); say("04 00 04 00 09 00 0D %02X 00 00 00".format(mode)); say("04 00 04 00 09 00 28 01 00 00 00")
        for (s in SETTINGS) say("04 00 04 00 09 00 $s 00 00")
        say(INFO)
    }

    fun say(message: String) = synchronized(this) { shadowOf(socket).inputStreamFeeder.run { write(FakeOnePlusBuds.hex(message)); flush() } }

    /** Out of reach. */
    fun drop() { runCatching { shadowOf(socket).inputStreamFeeder.close() } }

    private fun java.io.InputStream.take(n: Int): String? = (1..n).map { read().also { b -> if (b < 0) return null } }.joinToString(" ") { "%02X".format(it) }

    companion object {
        /** Right 100 %, left 99 % and charging, case 17 %. */
        const val BATTERY = "04 00 04 00 04 00 03 02 01 64 02 01 04 01 63 01 01 08 01 11 02 01"
        const val IN_EARS = "04 00 04 00 06 00 00 00"
        const val ANC = "04 00 04 00 09 00 0D 02 00 00 00"
        const val TALK_ON = "04 00 04 00 09 00 28 01 00 00 00"
        private val SETTINGS = listOf("2E 32 00", "1A 0E 00", "16 01 05", "1B 02 00", "26 01 00", "25 01 00", "17 00 00", "18 02 00", "1F 50 00")
        private fun text(s: String) = s.map { "%02X".format(it.code) }.joinToString(" ") + " 00 "
        const val SERIAL = "S3R1ALNUMB"
        /** As recorded, with other serial numbers. */
        val INFO = "04 00 04 00 1D 00 02 D5 00 04 00 " + text("AirPods Pro") + text("A3048") + text("Apple Inc.") + text(SERIAL) + text("61.1868040002000000.2713") +
            text("61.1868040002000000.2713") + text("1.0.0") + text("com.apple.accessory.updater.app.71") + text(SERIAL + "L") + text(SERIAL + "R")

        /** What the app knows about them once they said all this. */
        fun shown(address: String): Headset {
            val p = AirPodsControl()
            val told = (listOf(BATTERY, IN_EARS, ANC, TALK_ON, INFO) + (SETTINGS + "1C 02 00").map { "04 00 04 00 09 00 $it 00 00" })
                .fold(BrandState()) { s, m -> FakeOnePlusBuds.hex(m).let { p.receive(it, it.size, s).second ?: s } }
            return Headset(address, "AirPods Pro", brand = told, link = AirPodsControl.NAME, services = listOf(AirPodsControl.SERVICE.toString()))
        }
    }
}

/** What AirPods say and how they are told apart, without a phone. */
class AirPodsTest {
    private val p = AirPodsControl()
    private var s = BrandState()
    private fun hex(b: ByteArray) = b.joinToString(" ") { "%02X".format(it) }
    private fun say(m: String): List<String> {
        val b = FakeOnePlusBuds.hex(m)
        val (out, next) = p.receive(b, b.size, s)
        if (next != null) s = next
        return out.map(::hex)
    }
    private fun set(id: Int, a: Int, b: Int = 0) = say("04 00 04 00 09 00 %02X %02X %02X 00 00".format(id, a, b))
    private fun extra(id: String) = s.extras.first { it.id == id }

    private val greeting = "00 00 04 00 01 00 02 00 00 00 00 00 00 00 00 00"
    private val features = "04 00 04 00 4D 00 D7 00 00 00 00 00 00 00"
    private val ask = "04 00 04 00 0F 00 FF FF FE FF"

    @Test fun theyAreGreetedThenAsked() {
        assertEquals(listOf(greeting), p.hello().map(::hex))
        assertEquals(listOf(features), say("01 00 04 00 00 00 01 00 02 00 00 00 00 00 00 00"))
        assertEquals(listOf(ask), say("04 00 04 00 2B 00 00 00 00 00"))
        assertEquals(emptyList<String>(), say("04 00 04 00 2B 00 00 00 00 00"))
        assertNull("nothing heard about them yet", s.protocol)
        say(FakeAirPods.BATTERY)
        for (t in 1L..60L) assertEquals(emptyList<ByteArray>(), p.tick(t * 1_000))
    }

    @Test fun onesThatDontAnswerEachStepAreAskedAnyway() {
        val sent = (1L..20L).flatMap { t -> p.tick(t * 1_000).map { "$t ${hex(it)}" } }
        assertEquals(listOf("2 $features", "3 $ask", "5 $ask", "7 $ask"), sent)
    }

    @Test fun recordedLevels() {
        say(FakeAirPods.BATTERY)
        assertEquals(listOf(99, 100, 17), listOf(s.left, s.right, s.case))
        assertEquals(listOf(true, false, false), listOf(s.leftCharging, s.rightCharging, s.caseCharging))
        assertEquals(AirPodsControl.NAME, s.protocol)
        // The left one is gone, and with both out of it the case isn't heard any more.
        say("04 00 04 00 04 00 03 02 01 50 02 01 04 01 00 04 01 08 01 00 04 01")
        assertEquals(listOf(null, 80, 17), listOf(s.left, s.right, s.case))
        // Headphones have one level.
        say("04 00 04 00 04 00 01 01 01 41 02 01"); assertEquals(65, s.single)
        val before = s
        for (bad in listOf("04 00 04 00 04 00", "04 00 04 00 04 00 00", "04 00 04 00 04 00 03 02 01 64", "04 00 04 00 04 00 FF 02 01 64 02 01")) { say(bad); assertEquals(bad, before, s) }
        say("04 00 04 00 04 00 01 04 01 C8 02 01"); assertNull(s.left)
        // No level and no word on whether it charges: not an empty earbud, and no alert.
        say("04 00 04 00 04 00 02 02 01 00 00 01 04 01 32 00 01"); assertEquals(listOf(50, null), listOf(s.left, s.right))
    }

    @Test fun eachEarbudIsKnownToBeWorn() {
        // The first of the two is the one the battery message starts with: here the right one.
        say("04 00 04 00 04 00 03 02 01 64 02 01 04 01 63 02 01 08 01 11 02 01")
        say("04 00 04 00 06 00 00 01"); assertEquals(listOf(false, true, true), listOf(s.leftInEar, s.rightInEar, s.wearTrusted))
        say("04 00 04 00 06 00 01 00"); assertEquals(listOf(true, false), listOf(s.leftInEar, s.rightInEar))
        say("04 00 04 00 06 00 00 00"); assertEquals(listOf(true, true), listOf(s.leftInEar, s.rightInEar))
        say("04 00 04 00 06 00 02 02"); assertEquals(false, s.inEar)
        // The left one charges, so it is the one in the case, whatever the order says.
        say(FakeAirPods.BATTERY); say("04 00 04 00 06 00 02 00")
        assertEquals(listOf(false, true), listOf(s.leftInEar, s.rightInEar))
        val before = s
        say("04 00 04 00 06 00 07 00"); say("04 00 04 00 06 00"); assertEquals(before, s)
    }

    @Test fun oneOfThemWornCountsBeforeTheirOrderIsKnown() {
        say("04 00 04 00 06 00 01 00"); assertEquals(true, s.inEar)
        say("04 00 04 00 06 00 01 01"); assertEquals(false, s.inEar)
    }

    @Test fun modesAreReadAndSet() {
        say(FakeAirPods.ANC)
        assertEquals(NoiseMode.ANC, s.noise)
        assertEquals("Adaptive isn't promised to ones that never spoke of it", NoiseMode.USUAL, s.noiseModes)
        fun sent(m: NoiseMode) = p.setNoise(m, s).map(::hex)
        assertEquals(emptyList<String>(), sent(NoiseMode.ADAPTIVE))
        say(FakeAirPods.INFO)
        assertEquals(NoiseMode.entries, s.noiseModes)
        for ((m, b) in listOf(NoiseMode.OFF to 1, NoiseMode.ANC to 2, NoiseMode.TRANSPARENCY to 3, NoiseMode.ADAPTIVE to 4)) {
            assertEquals(listOf("04 00 04 00 09 00 0D %02X 00 00 00".format(b)), sent(m))
            set(0x0D, b); assertEquals(m, s.noise)
        }
        set(0x0D, 9); assertEquals(NoiseMode.ADAPTIVE, s.noise)
        // Off has to be allowed first where they left it out.
        set(0x34, 2)
        assertEquals(listOf("04 00 04 00 09 00 34 01 00 00 00", "04 00 04 00 09 00 0D 01 00 00 00"), sent(NoiseMode.OFF))
        assertEquals(listOf("04 00 04 00 09 00 0D 01 00 00 00"), sent(NoiseMode.OFF))
        assertEquals(listOf(ask), p.readNoise().map(::hex))
    }

    /** Any message brings the mode along. After a pick it must not be the one from before, or the pick looks turned down. */
    @Test fun aPickIsntTakenForTurnedDownByOtherNews() {
        say(FakeAirPods.ANC); say(FakeAirPods.BATTERY)
        p.setNoise(NoiseMode.TRANSPARENCY, s)
        s = s.copy(noise = null)
        say(FakeAirPods.BATTERY); say(FakeAirPods.TALK_ON); assertNull(s.noise)
        set(0x0D, 3); assertEquals(NoiseMode.TRANSPARENCY, s.noise)
    }

    @Test fun whatTheBroadcastsKnewIsKept() {
        val heard = BrandState(case = 60, model = "AirPods Pro 2", protocol = AirPodsParser.PROTOCOL)
        say("04 00 04 00 04 00 03 02 01 50 02 01 04 01 50 02 01 08 01 00 04 01")
        s.after(heard).let { assertEquals(listOf(80, 80, 60, "AirPods Pro 2"), listOf(it.left, it.right, it.case, it.model)) }
        assertNull("other headsets have no broadcasts", BrandState(protocol = "Other").after(heard).case)
    }

    @Test fun roughAndExactLevelsDontMixInTheHistory() {
        fun of(protocol: String, link: String? = null, linking: Boolean = false) = dev.mainstein.audwyn.data.BatteryMath.reading(
            Headset("a", "AirPods Pro", brand = BrandState(left = 70, right = 70, protocol = protocol), link = link, linking = linking))
        assertEquals(70 to 13, of(AirPodsParser.PROTOCOL)); assertEquals(70 to 3, of(AirPodsControl.NAME))
        assertEquals("after the controls were lost", 70 to 13, of(AirPodsControl.NAME, "x: ${Headset.LOST}"))
        assertNull("a better one is on its way", of(AirPodsParser.PROTOCOL, linking = true))
    }

    @Test fun onesWithoutNoiseControlOfferNone() {
        set(0x0D, 1); assertTrue(s.noiseModes.isNotEmpty())
        say(FakeAirPods.INFO.replace("41 33 30 34 38", "41 32 35 36 35"))
        assertEquals("AirPods 3", s.model)
        assertEquals(emptyList<NoiseMode>(), s.noiseModes); assertNull(s.noise)
        set(0x0D, 1); assertEquals(emptyList<NoiseMode>(), s.noiseModes)
    }

    @Test fun onlySettingsTheyReportAreShown() {
        say(FakeAirPods.ANC); assertEquals(emptyList<Extra>(), s.extras)
        set(0x28, 1); assertEquals(listOf(AirPodsControl.X_TALK), s.extras.map { it.id }); assertEquals(1, s.extras[0].value)
        set(0x28, 2); assertEquals(0, s.extras[0].value)
        set(0x28, 7); assertEquals("a value nobody knows", emptyList<Extra>(), s.extras)
        // How strongly Adaptive filters is nothing for ones without it.
        set(0x2E, 50); assertEquals(emptyList<Extra>(), s.extras)
        set(0x1A, 0x0E); assertEquals(setOf(AirPodsControl.X_BLEND, AirPodsControl.X_CYCLE), s.extras.map { it.id }.toSet())
        assertEquals(1, extra(AirPodsControl.X_BLEND).value)
    }

    /** All of them report nearly everything, also what they don't have. */
    @Test fun earbudsHaveNoCrownAndHeadphonesNoCase() {
        val everything = listOf("16 01 05", "1B 02 00", "25 01 00", "23 01 00", "31 01 00", "1C 02 00", "1F 50 00")
        for (m in everything) say("04 00 04 00 09 00 $m 00 00")
        val buds = listOf("airpods-hold-left", "airpods-hold-right", "airpods-one", "airpods-swipe", "airpods-swipe-wait", "airpods-tone", "airpods-case")
        assertEquals(buds, s.extras.map { it.id }); assertEquals(listOf(1, 1), listOf(extra("airpods-swipe-wait").value, extra("airpods-case").value))
        // Known by their single battery, or by the number of their model.
        say("04 00 04 00 04 00 01 01 01 41 02 01"); assertEquals(listOf("airpods-tone", "airpods-crown"), s.extras.map { it.id })
        s = s.copy(single = null); say(FakeAirPods.INFO.replace("41 33 30 34 38", "41 32 30 39 36"))
        assertEquals("AirPods Max", s.model); assertEquals(listOf("airpods-tone", "airpods-crown"), s.extras.map { it.id })
    }

    @Test fun settingsAreSentAsTheyExpectThem() {
        s = FakeAirPods.shown("").brand!!
        val q = AirPodsControl()
        for (m in listOf("28 01 00", "2E 32 00", "1A 0E 00", "16 01 05", "1B 02 00", "1F 50 00", "17 00 00", "1C 02 00", "0D 04 00")) FakeOnePlusBuds.hex("04 00 04 00 09 00 $m 00 00").let { q.receive(it, it.size, s) }
        fun sent(id: String, v: Int) = q.setExtra(id, v, s).map(::hex).map { it.removePrefix("04 00 04 00 09 00 ").removeSuffix(" 00 00") }
        assertEquals(listOf("28 02 00"), sent(AirPodsControl.X_TALK, 0)); assertEquals(listOf("28 01 00"), sent(AirPodsControl.X_TALK, 1))
        assertEquals(listOf("2E 64 00"), sent(AirPodsControl.X_BLEND, 2)); assertEquals(listOf("2E 00 00"), sent(AirPodsControl.X_BLEND, 0))
        // Off and ANC, the first and the third on screen.
        assertEquals(listOf("1A 03 00"), sent(AirPodsControl.X_CYCLE, 0b0101)); assertEquals(listOf("1A 0C 00"), sent(AirPodsControl.X_CYCLE, 0b1010))
        assertEquals("one is no choice", emptyList<String>(), sent(AirPodsControl.X_CYCLE, 0b0100))
        // Both sides travel together: the other one stays as it was.
        assertEquals(listOf("16 01 01"), sent("airpods-hold-left", 0)); assertEquals(listOf("16 05 01"), sent("airpods-hold-right", 1))
        assertEquals(listOf("1B 01 00"), sent("airpods-one", 1))
        assertEquals(listOf("1F 1E 00"), sent("airpods-tone", 0)); assertEquals(listOf("17 02 00"), sent("airpods-press", 2))
        assertEquals(listOf("1C 01 00"), sent("airpods-crown", 1))
        assertEquals("never reported", emptyList<String>(), sent("airpods-personal", 1))
        assertEquals(emptyList<String>(), sent("airpods-press", 3)); assertEquals(emptyList<String>(), sent("no such", 1))
    }

    @Test fun talkingIsNoticed() {
        for ((level, on) in listOf(1 to true, 2 to true, 3 to false, 1 to true, 6 to false, 9 to false)) {
            say("04 00 04 00 4B 00 02 00 01 %02X".format(level)); assertEquals("$level", on, s.talking)
        }
        assertFalse(s.copy(talking = true).unheard().talking)
    }

    @Test fun modelAndFirmwareAreReadAndNothingElse() {
        say(FakeAirPods.INFO)
        assertEquals("AirPods Pro 2 (USB-C)", s.model); assertEquals("61.1868040002000000.2713", s.firmware)
        assertFalse("$s", FakeAirPods.SERIAL in "$s")
        for (n in 6..FakeOnePlusBuds.hex(FakeAirPods.INFO).size) FakeOnePlusBuds.hex(FakeAirPods.INFO).copyOf(n).let { AirPodsControl().receive(it, it.size, BrandState()) }
    }

    @Test fun theLogKeepsNoSerialNumbers() {
        fun hidden(m: String) = FakeOnePlusBuds.hex(m).let { p.hidden(it, it.size) }
        for (m in listOf(FakeAirPods.BATTERY, FakeAirPods.IN_EARS, FakeAirPods.ANC, "01 00 04 00 00 00", "04 00 04 00 4B 00 02 00 01 01")) assertNull(m, hidden(m))
        val info = FakeOnePlusBuds.hex(FakeAirPods.INFO).size
        assertEquals("AirPods message 1D ($info bytes, not kept)", hidden(FakeAirPods.INFO))
        assertNotNull("together with a harmless one", hidden(FakeAirPods.BATTERY + " " + FakeAirPods.INFO))
        assertNotNull("other devices", hidden("04 00 04 00 2E 00 01 AA BB CC DD EE FF"))
        assertNotNull("the rest of a long one", hidden("41 42 43 44 45 46 47 48"))
    }

    @Test fun severalMessagesAtOnce() {
        say(FakeAirPods.BATTERY + FakeAirPods.IN_EARS + FakeAirPods.ANC + FakeAirPods.INFO + FakeAirPods.TALK_ON)
        assertEquals(listOf(99, true, NoiseMode.ANC, "AirPods Pro 2 (USB-C)", 1), listOf(s.left, s.leftInEar, s.noise, s.model, extra(AirPodsControl.X_TALK).value))
    }

    // Telling them apart

    @Test fun everyModelIsItsOwn() {
        val codes = AppleModel.entries.mapNotNull { it.code }
        assertEquals(codes.size, codes.toSet().size)
        assertEquals(AppleModel.entries.size, AppleModel.entries.map { it.title }.toSet().size)
        assertEquals(AppleModel.PRO_2, AppleModel.ofNumber("A2931")); assertNull(AppleModel.ofNumber("A0000")); assertNull(AppleModel.ofTitle(null))
        for (m in AppleModel.entries) assertTrue(m.title, AirPodsParser.matches(m.title) && m.fits(m.title))
    }

    @Test fun aNameLeavesOnlySomeModels() {
        fun fitting(name: String) = AppleModel.entries.filter { it.fits(name) }.map { it.title }
        assertEquals(listOf("AirPods Pro", "AirPods Pro 2", "AirPods Pro 2 (USB-C)", "AirPods Pro 3"), fitting("Alex’s AirPods Pro"))
        assertEquals(listOf("AirPods Max", "AirPods Max (USB-C)", "AirPods Max 2"), fitting("AirPods Max"))
        assertEquals(6, fitting("Alex's AirPods").size)
        assertEquals(listOf("Beats Studio Buds"), fitting("Beats Studio Buds")); assertTrue("Beats Studio Buds +" in fitting("Beats Studio Buds +"))
        assertEquals(emptyList<String>(), fitting("Earbuds"))
    }

    private fun status(model: AppleModel, level: Int = 80) = AirPodsParser.Status(model.code!!, level, level, null, null, false, false, false, null, null)

    @Test fun broadcastsSettleTheModelOnlyAfterMany() {
        val h = Headset("", "AirPods Pro", battery = 80)
        val g = AppleModelGuess()
        fun say(m: AppleModel, n: Int, level: Int = 80, to: Headset = h) = (1..n).map { g.add(status(m, level), to) }.last()
        assertNull(say(AppleModel.PRO_2, AppleModelGuess.ENOUGH - 1)); assertEquals("AirPods Pro 2", say(AppleModel.PRO_2, 1))
        assertNull("someone else's", say(AppleModel.PRO_3, 1)); assertNull(say(AppleModel.PRO_2, 5))
        assertNull("not an AirPods Pro", say(AppleModel.AIRPODS_4, 50))
        assertNull("another battery level", say(AppleModel.PRO_1, 50, level = 30))
        assertEquals("AirPods Pro", say(AppleModel.PRO_1, 50, level = 30, to = h.copy(battery = null)))
    }

    // The phone

    @Test fun phonesKnownToOpenIt() {
        assertTrue(ClassicL2cap.works(37, "samsung", "2026-06-05"))
        assertTrue(ClassicL2cap.works(36, "Google", "2026-03-05")); assertFalse(ClassicL2cap.works(36, "Google", "2026-02-05"))
        for (m in listOf("OnePlus", "OPPO", "realme")) { assertTrue(m, ClassicL2cap.works(36, m, "2025-11-01")); assertFalse(m, ClassicL2cap.works(35, m, "2025-11-01")) }
        assertFalse(ClassicL2cap.works(36, "samsung", "2026-06-05")); assertFalse(ClassicL2cap.works(28, "Google", "2020-01-01"))
    }

    @Test fun theyAreFoundByNameOrService() {
        fun first(name: String, vararg u: java.util.UUID, l2cap: Boolean = true) = Brands.candidates(name, u.toList(), l2cap).firstOrNull()?.invoke()?.name
        assertEquals(AirPodsControl.NAME, first("Alex's AirPods")); assertEquals(AirPodsControl.NAME, first("Banana", AirPodsControl.SERVICE))
        assertNull(first("Banana")); assertNull(first("AirPods", AirPodsControl.SERVICE, l2cap = false))
    }
}
