package dev.mainstein.tunelace

import dev.mainstein.tunelace.audio.EqCurve
import dev.mainstein.tunelace.audio.EqText
import dev.mainstein.tunelace.audio.GraphicEq
import dev.mainstein.tunelace.data.AppState
import dev.mainstein.tunelace.data.Backup
import dev.mainstein.tunelace.data.DeviceProfile
import dev.mainstein.tunelace.data.PresetKind
import dev.mainstein.tunelace.data.PresetRef
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class Release110Test {
    @Test fun graphicEqImportFollowsThePoints() {
        val text = "GraphicEQ: 20 6; 100 6; 200 3; 400 0; 1000 0; 3000 -2; 6000 0; 10000 2; 20000 2"
        val c = assertNotNull(EqText.parse(text)).let { EqText.parse(text)!! }
        assertTrue(c.filters.size <= EqCurve.MAX_FILTERS)
        for ((f, g) in listOf(60.0 to 6.0, 1000.0 to 0.0, 3000.0 to -2.0, 12000.0 to 2.0)) {
            assertTrue("$f Hz: ${c.responseDb(f)}", abs(c.responseDb(f) - g) < 1.5)
        }
        assertTrue(c.preamp <= -5f)
        // Round trip with the exporter.
        val back = EqText.parse(EqText.toGraphic(GraphicEq.curve(floatArrayOf(4f, 3f, 1f, 0f, 0f, 0f, 0f, 1f, 2f, 2f))))
        assertNotNull(back)
    }

    @Test fun garbageGraphicEqIsRejected() {
        assertNull(EqText.parseGraphic("GraphicEQ: x y; NaN 3"))
        assertNull(EqText.parseGraphic("GraphicEQ: 1000 3"))
    }

    @Test fun oldSettingsUpgradeAndKeepTheirValues() {
        val json = Json { ignoreUnknownKeys = true }
        val old = json.decodeFromString(AppState.serializer(), """{"perAppEq":true}""")
        assertEquals(1, old.schema)
        val up = old.upgraded()
        assertEquals(AppState.SCHEMA, up.schema)
        assertTrue(up.perAppEq)
        assertTrue(up.saved.isEmpty())
    }

    @Test fun backupBoundsNewFields() {
        val s = AppState(
            devices = mapOf("A" to DeviceProfile(balance = 99f, preset = PresetRef(PresetKind.SAVED, "Gym"))),
            saved = (1..50).associate { "Preset $it".padEnd(80, 'x') to EqCurve.FLAT },
        )
        val r = Backup.restore(Backup.export(s))!!
        assertEquals(AppState.BALANCE, r.devices["A"]!!.balance)
        assertEquals(AppState.MAX_SAVED, r.saved.size)
        assertTrue(r.saved.keys.all { it.length <= 40 })
        assertEquals(AppState.SCHEMA, r.schema)
    }
}

class Release1101Test {
    @Test fun bakedPreampGoesToPreamp() {
        val c = EqText.parseGraphic("GraphicEQ: 20 -2; 100 -2; 1000 -6; 10000 -6; 20000 -6")!!
        org.junit.Assert.assertTrue(c.preamp <= -1.5f)
        org.junit.Assert.assertTrue(kotlin.math.abs(c.responseDb(50.0)) < 1.0)
    }
}
