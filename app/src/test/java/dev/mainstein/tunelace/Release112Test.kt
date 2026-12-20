package dev.mainstein.tunelace

import dev.mainstein.tunelace.audio.EqCurve
import dev.mainstein.tunelace.audio.EqFilter
import dev.mainstein.tunelace.audio.FilterType
import dev.mainstein.tunelace.bt.HuaweiBuds
import dev.mainstein.tunelace.data.AppState
import dev.mainstein.tunelace.data.AutoEqDb
import dev.mainstein.tunelace.data.Backup
import dev.mainstein.tunelace.data.DeviceProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Release112Test {
    @Test fun strengthScalesTheCurve() {
        val c = EqCurve(-6f, listOf(EqFilter(FilterType.PEAK, 1000f, 6f, 1f), EqFilter(FilterType.LOW_SHELF, 100f, -4f, 0.7f)))
        val half = c.scaled(0.5f)
        assertEquals(-3f, half.preamp, 1e-4f)
        assertEquals(3f, half.filters[0].gain, 1e-4f)
        assertEquals(-2f, half.filters[1].gain, 1e-4f)
        assertEquals(1000f, half.filters[0].freq)
        assertEquals(c, c.scaled(1f))
        assertEquals(c, c.scaled(Float.NaN))
        assertEquals(0f, c.scaled(-1f).filters[0].gain, 0f)
    }

    @Test fun otherMeasurementsLoad() {
        val main = File("src/main/assets/autoeq.bin").inputStream().use(AutoEqDb::parse)
        val alt = File("src/main/assets/autoeq-alt.bin").inputStream().use(AutoEqDb::parse)
        assertTrue(alt.entries.size > 1000)
        val names = main.entries.map { it.name }.toHashSet()
        assertTrue(alt.entries.all { it.name in names })
        val db = AutoEqDb(main.entries, alt.entries)
        val e = alt.entries.first()
        val variants = db.variants(e.name)
        assertTrue(variants.size >= 2)
        assertEquals(main.find(e.name), variants.first())
        assertEquals(e.source, db.find(e.name, e.source)?.source)
        // An unknown source falls back to the recommended measurement.
        assertEquals(main.find(e.name), db.find(e.name, "nobody"))
    }

    @Test fun huaweiIgnoresUnknownWearValues() {
        val p = HuaweiBuds()
        var s = p.initialState
        for (b in HuaweiBuds.packet(HuaweiBuds.CMD_NOISE_CHANGED, listOf(8 to byteArrayOf(2)))) {
            p.receive(byteArrayOf(b), 1, s).second?.let { s = it }
        }
        assertNull(s.inEar)
    }

    @Test fun backupBoundsNewFields() {
        val bad = AppState(devices = mapOf("a" to DeviceProfile(strength = 7f, connectVolume = 400, measurement = "x".repeat(500))))
        val d = Backup.sanitize(bad).devices.getValue("a")
        assertEquals(1f, d.strength, 0f)
        assertEquals(100, d.connectVolume)
        assertEquals(100, d.measurement?.length)
    }
}
