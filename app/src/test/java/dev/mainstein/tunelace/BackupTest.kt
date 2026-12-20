package dev.mainstein.tunelace

import dev.mainstein.tunelace.audio.EqCurve
import dev.mainstein.tunelace.audio.EqFilter
import dev.mainstein.tunelace.audio.FilterType
import dev.mainstein.tunelace.data.AppState
import dev.mainstein.tunelace.data.Backup
import dev.mainstein.tunelace.data.DeviceProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupTest {
    @Test fun roundTrips() {
        val s = AppState(
            devices = mapOf("AA" to DeviceProfile(name = "Buds", custom = EqCurve(-3f, listOf(EqFilter(FilterType.PEAK, 1000f, 3f, 1f, on = false))), bass = 2f)),
            lowBatteryLevel = 15, earPause = true,
        )
        val back = Backup.restore(Backup.export(s))!!
        assertEquals(s.copy(onboarded = true, schema = dev.mainstein.tunelace.data.AppState.SCHEMA), back)
    }

    @Test fun rejectsForeignAndHostileFiles() {
        assertNull(Backup.restore("{}"))
        assertNull(Backup.restore("not json"))
        assertNull(Backup.restore("x".repeat(Backup.MAX_BYTES + 1)))
        val hostile = """{"format":"tunelace-settings","state":{"lowBatteryLevel":-4,"devices":{"AA":{"bass":99,"custom":{"preamp":-99,"filters":[{"type":"PEAK","freq":1e9,"gain":-500,"q":0}]}}},
            "hearing":{"freqs":[1000,2000],"left":[1e30,0],"right":[0,0]}}}"""
        val s = Backup.restore(hostile)!!
        assertEquals(5, s.lowBatteryLevel)
        val p = s.devices["AA"]!!
        assertEquals(6f, p.bass)
        assertEquals(EqFilter(FilterType.PEAK, 20000f, -24f, 0.1f), p.custom.filters.single())
        assertEquals(-24f, p.custom.preamp)
        assertTrue(s.hearing.left.all { it <= 100f })
    }
}

class RobustnessTest {
    @org.junit.Test fun unsortedHearingIsIgnored() {
        val h = dev.mainstein.tunelace.data.HearingProfile(listOf(2000f, 1000f), listOf(0f, 10f), listOf(0f, 10f))
        org.junit.Assert.assertFalse(h.isValid)
        org.junit.Assert.assertEquals(0f, h.correction(h.left).max(), 0f)
    }

    @org.junit.Test fun appNoiseKeepsBoundedSessions() {
        var mode: dev.mainstein.tunelace.bt.NoiseMode? = dev.mainstein.tunelace.bt.NoiseMode.OFF
        val a = dev.mainstein.tunelace.audio.AppNoise({ mode = it }, { mode })
        repeat(1000) { a.opened(it + 1, dev.mainstein.tunelace.bt.NoiseMode.ANC) }
        org.junit.Assert.assertEquals(dev.mainstein.tunelace.bt.NoiseMode.ANC, mode)
        (1..1000).forEach { a.closed(it) }
        org.junit.Assert.assertEquals(dev.mainstein.tunelace.bt.NoiseMode.OFF, mode)
    }
}
