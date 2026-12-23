package dev.mainstein.audwyn

import dev.mainstein.audwyn.audio.EqCurve
import dev.mainstein.audwyn.audio.EqFilter
import dev.mainstein.audwyn.audio.FilterType
import dev.mainstein.audwyn.data.AppState
import dev.mainstein.audwyn.data.Backup
import dev.mainstein.audwyn.data.DeviceProfile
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
        assertEquals(s.copy(onboarded = true, schema = dev.mainstein.audwyn.data.AppState.SCHEMA), back)
    }

    @Test fun theLastBackupIsThisPhonesOwn() {
        val text = Backup.export(AppState(lastBackup = 1_700_000_000_000))
        assertTrue("lastBackup" !in text)
        assertEquals(0L, Backup.restore(text)!!.lastBackup)
        assertEquals(42L, Backup.restore(text, AppState(lastBackup = 42))!!.lastBackup)
        assertEquals(42L, Backup.restore(text.replace("\"state\": {", "\"state\": { \"lastBackup\": 7,"), AppState(lastBackup = 42))!!.lastBackup)
    }

    @Test fun rejectsForeignAndHostileFiles() {
        assertNull(Backup.restore("{}"))
        assertNull(Backup.restore("not json"))
        assertNull(Backup.restore("x".repeat(Backup.MAX_BYTES + 1)))
        val hostile = """{"format":"audwyn-settings","state":{"lowBatteryLevel":-4,"devices":{"AA":{"bass":99,"custom":{"preamp":-99,"filters":[{"type":"PEAK","freq":1e9,"gain":-500,"q":0}]}}},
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
        val h = dev.mainstein.audwyn.data.HearingProfile(listOf(2000f, 1000f), listOf(0f, 10f), listOf(0f, 10f))
        org.junit.Assert.assertFalse(h.isValid)
        org.junit.Assert.assertEquals(0f, h.correction(h.left).max(), 0f)
    }

    @org.junit.Test fun appNoiseKeepsBoundedSessions() {
        var mode: dev.mainstein.audwyn.bt.NoiseMode? = dev.mainstein.audwyn.bt.NoiseMode.OFF
        val a = dev.mainstein.audwyn.audio.AppNoise({ mode = it }, { mode }, { dev.mainstein.audwyn.bt.NoiseMode.ANC }, { dev.mainstein.audwyn.bt.NoiseMode.entries })
        repeat(1000) { a.opened(it + 1, "app") }
        org.junit.Assert.assertEquals(dev.mainstein.audwyn.bt.NoiseMode.ANC, mode)
        (1..1000).forEach { a.closed(it) }; a.settle()
        org.junit.Assert.assertEquals(dev.mainstein.audwyn.bt.NoiseMode.OFF, mode)
    }
}
