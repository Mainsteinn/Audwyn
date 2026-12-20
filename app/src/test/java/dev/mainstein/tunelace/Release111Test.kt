package dev.mainstein.tunelace

import android.media.AudioDeviceInfo
import dev.mainstein.tunelace.audio.EqCurve
import dev.mainstein.tunelace.audio.EqFilter
import dev.mainstein.tunelace.audio.EqText
import dev.mainstein.tunelace.audio.FilterType
import dev.mainstein.tunelace.audio.Loudness
import dev.mainstein.tunelace.audio.WiredWatch
import dev.mainstein.tunelace.bt.BrandState
import dev.mainstein.tunelace.bt.Headset
import dev.mainstein.tunelace.service.LowBatteryWatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class Release111Test {
    @Test fun wiredTargets() {
        assertEquals("wired:jack", WiredWatch.of(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, "x")?.key)
        val usb = WiredWatch.of(AudioDeviceInfo.TYPE_USB_HEADSET, " FiiO KA3 ")!!
        assertEquals("wired:usb:fiio ka3", usb.key)
        assertEquals("FiiO KA3", usb.name)
        assertEquals("USB audio", WiredWatch.of(AudioDeviceInfo.TYPE_USB_DEVICE, "  ")?.name)
        assertNull(WiredWatch.of(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, "Speaker"))
        assertTrue(WiredWatch.isWired(usb.key))
    }

    @Test fun loudnessGrowsAsVolumeFalls() {
        assertEquals(0f to 0f, Loudness.gains(1f))
        assertEquals(0f to 0f, Loudness.gains(Loudness.FULL))
        assertEquals(Loudness.MAX_BASS to Loudness.MAX_TREBLE, Loudness.gains(0f))
        val (mid, _) = Loudness.gains(0.3f)
        assertTrue(mid > 0f && mid < Loudness.MAX_BASS)
        assertEquals(0f to 0f, Loudness.gains(Float.NaN))
        val c = Loudness.apply(EqCurve.FLAT, 0f)
        assertTrue(c.responseDb(40.0) > 4.0)
        assertTrue(abs(c.responseDb(1000.0)) < 1.0)
        assertEquals(EqCurve.FLAT, Loudness.apply(EqCurve.FLAT, 0.9f))
    }

    @Test fun caseAlertOnlyWhenAsked() {
        val h = Headset("AA:BB:CC:DD:EE:FF", "Buds", brand = BrandState(left = 80, right = 80, case = 12))
        assertTrue(LowBatteryWatch().check(h, 20).isEmpty())
        assertEquals(listOf("Case" to 12), LowBatteryWatch().check(h, 20, case = true))
    }

    @Test fun profileTextImportsBack() {
        val curve = EqCurve(-3f, listOf(EqFilter(FilterType.PEAK, 1000f, 3f, 1.2f), EqFilter(FilterType.LOW_SHELF, 105f, 2f, 0.71f)))
        val text = EqText.profileText("My\nBuds", "Model X", "Custom", 2f, 0f, -1.5f, curve)
        assertTrue(text.startsWith("# Tunelace sound profile"))
        assertTrue(text.contains("# Headset: My Buds"))
        assertTrue(text.contains("balance left 1.5 dB"))
        val back = EqText.parse(text)!!
        assertEquals(2, back.filters.size)
        assertEquals(-3f, back.preamp, 0.01f)
    }
}
