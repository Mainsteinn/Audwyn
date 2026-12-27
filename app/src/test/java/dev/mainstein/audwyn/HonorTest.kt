package dev.mainstein.audwyn

import dev.mainstein.audwyn.bt.BrandState
import dev.mainstein.audwyn.bt.Brands
import dev.mainstein.audwyn.bt.HuaweiBuds
import dev.mainstein.audwyn.bt.NoiseMode
import dev.mainstein.audwyn.bt.NoiseMode.ANC
import dev.mainstein.audwyn.bt.NoiseMode.OFF
import dev.mainstein.audwyn.bt.NoiseMode.TRANSPARENCY
import dev.mainstein.audwyn.data.AppState
import dev.mainstein.audwyn.data.Backup
import dev.mainstein.audwyn.data.DeviceProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** HONOR earbuds, with everything a pair of Earbuds 3 Pro said and was told while its owner recorded it with 1.20.2. */
class HonorTest {
    private fun hex(s: String) = s.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun ByteArray.text() = joinToString(" ") { "%02X".format(it) }

    private inner class Buds(name: String) {
        val p = Brands.candidates(name, emptyList()).single()()
        var s: BrandState = p.initialState
        fun hear(frame: String) = apply { val b = hex(frame); p.receive(b, b.size, s).second?.let { s = it } }
        fun noise(level: String, mode: String) = hear(HuaweiBuds.packet(0x2B2A, listOf(1 to hex("$level$mode"))).text())
        /** The two bytes that switch to [mode]. */
        fun set(mode: NoiseMode) = p.setNoise(mode, s).first().text().split(" ").drop(8).take(2).joinToString("")
        val ears get() = s.leftInEar to s.rightInEar
    }

    private class Line(val at: Float, val heard: Boolean, val bytes: String)
    private val recorded = javaClass.getResource("/recorded/honor-earbuds-3-pro.txt")!!.readText().trim().lines().map { l ->
        val (at, way, bytes) = l.split(" ", limit = 3); Line(at.toFloat(), way == "<", bytes)
    }

    @Test fun theRecordingEarbudByEarbud() {
        val b = Buds("HONOR Earbuds 3 Pro")
        val heard = recorded.filter { it.heard }
        fun until(at: Float) = heard.filter { it.at <= at }.drop(done).also { done += it.size }.forEach { b.hear(it.bytes) }.let { b }
        until(5f)
        assertEquals(listOf(80, 84, 61), listOf(b.s.left, b.s.right, b.s.case))
        assertEquals("intelligent", ANC to 3, b.s.noise to b.s.noiseStrength)
        assertNull(b.s.inEar)
        until(82f); assertEquals("off tells no strength", OFF to 3, b.s.noise to b.s.noiseStrength)
        until(87f); assertEquals("FF is none", ANC to 3, b.s.noise to b.s.noiseStrength)
        // The left one was taken out first and put back, then the right one.
        until(196.1f); assertEquals(false to null, b.ears); assertFalse("the right one isn't known", b.s.wearTrusted)
        until(200f); assertEquals(false to true, b.ears); assertTrue(b.s.wearTrusted)
        until(219.5f); assertEquals(true to true, b.ears)
        until(232f); assertEquals(true to false, b.ears); assertEquals("one is still in", true, b.s.inEar)
        until(241f); assertEquals(true to true, b.ears)
        until(257f); assertEquals("switched on the earbuds after an FF", ANC to 3, b.s.noise to b.s.noiseStrength)
        until(264f); assertEquals(TRANSPARENCY, b.s.noise)
        // Both into the case.
        until(276f); assertEquals(true to false, b.ears)
        until(279f); assertEquals(false to false, b.ears); assertEquals(false, b.s.inEar)
        until(300f); assertEquals(true to true, b.ears)
    }
    private var done = 0

    @Test fun ourFramesLookLikeTheRecordedOnes() {
        val told = recorded.filter { !it.heard }.map { it.bytes }
        assertEquals(told.take(2), Buds("HONOR Earbuds 3 Pro").p.hello().take(2).map { it.text() })
        // What 1.20.2 sent for ANC, and what it should have been.
        assertTrue("5A 00 07 00 2B 04 01 02 01 FF FF EC" in told)
        assertEquals("5A 00 07 00 2B 04 01 02 01 FF FF EC", HuaweiBuds.packet(0x2B04, listOf(1 to hex("01FF"))).text())
        assertEquals("5A 00 07 00 2B 25 01 00 02 00", Buds("HONOR Earbuds 3 Pro").p.hello()[2].text().substringBeforeLast(" ").substringBeforeLast(" "))
    }

    @Test fun everyModeKeepsTheStrength() {
        for (strength in 0..3) {
            val b = Buds("荣耀Earbuds 3 Pro").noise("0$strength", "01")
            fun all(when_: String) = assertEquals(when_, listOf("000$strength", "020$strength", "010$strength"), listOf(OFF, TRANSPARENCY, ANC).map(b::set))
            all("on")
            b.noise("00", "00"); all("while off they say 0")
            b.noise("00", "02"); all("and in transparency")
            b.noise("FF", "01"); all("an FF of ours")
            b.noise("0F", "01"); all("what became of it")
        }
        // Nothing known, or only the damage that 1.20.2 did: the one that adapts by itself, never another FF.
        assertEquals("0103", Buds("HONOR Earbuds 3 Pro").noise("00", "00").set(ANC))
        assertEquals("0103", Buds("HONOR Earbuds 3 Pro").noise("FF", "01").set(ANC))
    }

    @Test fun onlyWhatIsKnownChanges() {
        // Huawei's keep their strength by themselves when they get an FF.
        val huawei = Buds("HUAWEI FreeBuds Pro 3").noise("02", "01")
        assertEquals(listOf("0000", "02FF", "01FF"), listOf(OFF, TRANSPARENCY, ANC).map(huawei::set))
        assertNull(huawei.s.noiseStrength); assertEquals(2, huawei.p.hello().size)
        // Other earbuds of HONOR get what they said themselves, and until then what they always got.
        val other = Buds("HONOR Earbuds X5 Pro").noise("00", "00")
        assertEquals(listOf("0000", "02FF", "01FF"), listOf(OFF, TRANSPARENCY, ANC).map(other::set))
        assertEquals("0102", other.noise("02", "01").set(ANC)); assertEquals(2, other.p.hello().size)
        other.hear(HuaweiBuds.packet(0x2B03, listOf(8 to hex("00"), 9 to hex("00"))).text())
        assertEquals(false, other.s.inEar); assertFalse("nobody confirmed theirs", other.s.wearTrusted)
    }

    @Test fun bothEarsAreReadAtOnce() {
        val b = Buds("HONOR Earbuds 3 Pro")
        b.hear(HuaweiBuds.packet(0x2B25, listOf(1 to hex("00"), 2 to hex("01"))).text())
        assertEquals(false to true, b.ears); assertTrue(b.s.wearTrusted)
        b.hear(HuaweiBuds.packet(0x2B25, listOf(1 to hex("07"), 2 to hex("0100"))).text())
        assertEquals("nonsense changes nothing", false to true, b.ears)
    }

    @Test fun theStrengthSurvivesABackupButNotNonsense() {
        fun restored(v: Int) = Backup.restore(Backup.export(AppState(devices = mapOf("a" to DeviceProfile(name = "Buds", noiseStrength = v)))))!!.devices.getValue("a").noiseStrength
        assertEquals(2, restored(2)); assertNull(restored(255)); assertNull(restored(-1))
    }
}
