package dev.mainstein.audwyn

import android.bluetooth.BluetoothAdapter
import android.os.HandlerThread
import dev.mainstein.audwyn.audio.Bands
import dev.mainstein.audwyn.audio.EqCurve
import dev.mainstein.audwyn.audio.EqFilter
import dev.mainstein.audwyn.audio.FilterType
import dev.mainstein.audwyn.audio.Tone
import dev.mainstein.audwyn.bt.BrandState
import dev.mainstein.audwyn.bt.CodecInfo
import dev.mainstein.audwyn.bt.GattLink
import dev.mainstein.audwyn.bt.Headset
import dev.mainstein.audwyn.bt.JblProtocol4
import dev.mainstein.audwyn.bt.LinkLog
import dev.mainstein.audwyn.bt.NoiseMode
import dev.mainstein.audwyn.data.AutoEqDb
import dev.mainstein.audwyn.data.BatteryMath
import dev.mainstein.audwyn.data.BatterySample
import dev.mainstein.audwyn.data.HearingProfile
import dev.mainstein.audwyn.service.LowBatteryWatch
import dev.mainstein.audwyn.service.ListeningService
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Release1181Test {
    @Test fun timeLeftWorksAfterABreak() {
        val before = listOf(BatterySample(0, 90), BatterySample(600, 88))
        val run = (0..10).map { BatterySample(20_000L + it * 300, 80 - it) }
        assertNotNull(BatteryMath.minutesLeft(before + run, 23_000))
    }

    @Test fun lowBatteryWarnsWhenAlertsAreTurnedOnLate() {
        val h = Headset("AA:BB:CC:DD:EE:FF", "Buds", battery = 15)
        val w = LowBatteryWatch()
        assertEquals(1, w.check(h, 20).size)
        assertEquals(0, w.check(h, 20).size)
        w.reset()
        assertEquals(1, w.check(h, 20).size)
    }

    /** A JBL notification with one-byte tags. */
    private fun jbl(vararg tags: Pair<Int, Int>): ByteArray {
        val body = byteArrayOf(0, 0) + tags.flatMap { (t, v) -> listOf(t.toByte(), 0, 1, 0, v.toByte()) }.toByteArray()
        return byteArrayOf(0, 0xDD.toByte(), 3, 0, 1, 0, body.size.toByte(), 0) + body
    }

    @Test fun jblPartialUpdates() {
        val p = JblProtocol4()
        fun BrandState.feed(m: ByteArray) = p.receive(m, m.size, this).second!!
        var s = p.initialState.feed(jbl(0x0D to 80, 0x0E to 70, 0x18 to 0xFF, 0x19 to 0x7F))
        assertEquals(NoiseMode.ANC, s.noise)
        s = s.feed(jbl(0x0D to 60))
        assertEquals(60, s.left); assertEquals(70, s.right); assertNull(s.single)
        // Only the ambient tag, still off: ANC stays on.
        s = s.feed(jbl(0x19 to 0x7F))
        assertEquals(NoiseMode.ANC, s.noise)
        s = s.feed(jbl(0x18 to 0x7F))
        assertEquals(NoiseMode.OFF, s.noise)
    }

    @Test fun jblModesExcludeEachOther() {
        val p = JblProtocol4()
        fun BrandState.feed(m: ByteArray) = p.receive(m, m.size, this).second!!
        var s = p.initialState.feed(jbl(0x18 to 0xFF, 0x19 to 0x7F))
        assertEquals(NoiseMode.ANC, s.noise)
        // Switched on the headset, which reports only the tag that turned on.
        s = s.feed(jbl(0x19 to 0xFF))
        assertEquals(NoiseMode.TRANSPARENCY, s.noise)
        s = s.feed(jbl(0x18 to 0xFF))
        assertEquals(NoiseMode.ANC, s.noise)
        s = s.feed(jbl(0x18 to 0x7F))
        assertEquals(NoiseMode.OFF, s.noise)
    }

    @Test fun jblWithoutAncDoesNotGainIt() {
        val p = JblProtocol4()
        val m = jbl(0x1A to 0xFF)
        val s = p.receive(m, m.size, p.initialState).second!!
        assertEquals(NoiseMode.TRANSPARENCY, s.noise)
        assertFalse(NoiseMode.ANC in s.noiseModes)
    }

    private fun field(o: Any, name: String) = o.javaClass.getDeclaredField(name).apply { isAccessible = true }

    private fun gattLink(status: MutableList<String> = ArrayList()): GattLink {
        val device = BluetoothAdapter.getDefaultAdapter().getRemoteDevice("AA:BB:CC:DD:EE:FF")
        return GattLink(RuntimeEnvironment.getApplication(), device, emptyList(), { text, _ -> status += text }, {}, LinkLog())
    }

    @Test fun lostLinkEndsItsThread() {
        val status = ArrayList<String>()
        val link = gattLink(status)
        val thread = field(link, "thread").get(link) as HandlerThread
        field(link, "retry").setInt(link, 3)
        link.javaClass.getDeclaredMethod("drop").apply { isAccessible = true }.invoke(link)
        thread.join(2_000)
        assertFalse(thread.isAlive)
        assertEquals(listOf("Bluetooth LE: connection lost"), status)
        // Closing what has already ended is harmless.
        link.close()
    }

    @Test fun closedLinkEndsItsThread() {
        val link = gattLink()
        val thread = field(link, "thread").get(link) as HandlerThread
        link.close()
        link.close()
        thread.join(2_000)
        assertFalse(thread.isAlive)
    }

    @Test fun ldacRateOnlyWhenReported() {
        assertNull(CodecInfo(4, 0x8, 0x4, 0).kbps)
        assertEquals(990, CodecInfo(4, 0x8, 0x4, 1000).kbps)
        assertEquals(909, CodecInfo(4, 0x1, 0x4, 1000).kbps)
        assertNull(CodecInfo(4, 0x8, 0x4, 1003).kbps)
    }

    @Test fun addressesNeverReachTheReport() {
        val log = LinkLog().apply { full = true; reset("A1:B2:C3:D4:E5:F6") }
        log.event("Headset: A1:B2:C3:D4:E5:F6")
        for (t in listOf("id=A1:B2:C3:D4:E5:F6;", "id=a1b2c3d4e5f6;")) t.encodeToByteArray().let { log.received(it, it.size) }
        val text = log.snapshot().joinToString("\n")
        assertFalse(text.contains("A1:B2", ignoreCase = true))
        assertFalse(text, text.contains("41 31") || text.contains("61 31"))
        assertTrue(text.contains("69 64 3D"))
        assertEquals("WF-1000XM5", LinkLog.withoutAddresses("WF-1000XM5"))
    }

    @Test fun oversizedPresetDoesNotShiftTheNext() {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).apply {
            write("TLEQ".toByteArray()); writeByte(1)
            writeShort(1); writeByte(1); write("s".toByteArray())
            writeInt(2)
            for ((name, n) in listOf("Big" to 25, "Next" to 1)) {
                writeByte(name.length); write(name.toByteArray()); writeShort(0); writeByte(0); writeShort(-10); writeByte(n)
                repeat(n) { writeByte(0); writeShort(1000); writeShort(30); writeShort(100) }
            }
        }
        val db = AutoEqDb.parse(out.toByteArray().inputStream())
        assertEquals(EqCurve.MAX_FILTERS, db.find("Big")!!.curve.filters.size)
        assertEquals(1, db.find("Next")!!.curve.filters.size)
    }

    @Test fun badNumbersStayOut() {
        assertEquals(EqCurve.FLAT, Tone.apply(EqCurve.FLAT, Float.NaN, Float.NaN))
        assertFalse(HearingProfile(listOf(0f, 1000f), listOf(0f, 0f), listOf(0f, 0f)).isValid)
    }

    @Test fun cachedFilterMatchesAFreshOne() {
        val f = EqFilter(FilterType.PEAK, 1000f, 6f, 1f)
        assertEquals(6.0, f.responseDb(1000.0), 1e-6)
        val g = f.copy(gain = -3f)
        assertEquals(-3.0, g.responseDb(1000.0), 1e-6)
        assertEquals(EqFilter(FilterType.PEAK, 1000f, 6f, 1f), f)
        assertFalse(Json.encodeToString(EqFilter.serializer(), f).contains("biquad"))
        assertEquals(24f, Bands.gains(EqCurve(0f, listOf(f)), FloatArray(Bands.COUNT) { 30f })[0])
    }

    @Test fun shortListenerNameCounts() {
        val c = RuntimeEnvironment.getApplication()
        for (v in listOf("dev.mainstein.audwyn/.service.ListeningService", "a.b/c.D:dev.mainstein.audwyn/dev.mainstein.audwyn.service.ListeningService")) {
            android.provider.Settings.Secure.putString(c.contentResolver, "enabled_notification_listeners", v)
            assertTrue(v, ListeningService.granted(c))
        }
        android.provider.Settings.Secure.putString(c.contentResolver, "enabled_notification_listeners", "a.b/c.D")
        assertFalse(ListeningService.granted(c))
    }
}
