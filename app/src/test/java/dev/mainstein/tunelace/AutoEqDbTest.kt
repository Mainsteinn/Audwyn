package dev.mainstein.tunelace

import dev.mainstein.tunelace.data.AutoEqDb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File

class AutoEqDbTest {
    companion object {
        lateinit var db: AutoEqDb

        @BeforeClass @JvmStatic
        fun load() { db = File("src/main/assets/autoeq.bin").inputStream().use(AutoEqDb::parse) }
    }

    @Test fun loadsAllModels() {
        assertTrue(db.entries.size > 5000)
        assertTrue(db.entries.all { it.curve.filters.isNotEmpty() && it.curve.preamp <= 0f })
    }

    @Test fun matchesBluetoothNames() {
        assertEquals("Sony WF-1000XM5", db.match("WF-1000XM5")?.name)
        assertEquals("Sony WH-1000XM4", db.match("LE_WH-1000XM4")?.name)
        assertEquals("Samsung Galaxy Buds2 Pro", db.match("Galaxy Buds2 Pro (1A2B)")?.name)
        assertEquals("Moondrop Space Travel", db.match("MOONDROP Space Travel")?.name)
        assertEquals("Redmi Buds 6 Pro (ANC on)", db.match("Redmi Buds 6 Pro")?.name)
        assertEquals("Sennheiser Momentum 4 Wireless", db.match("MOMENTUM 4")?.name)
    }

    @Test fun ignoresUnrelatedNames() {
        assertNull(db.match("Car Audio"))
        assertNull(db.match("JBL"))
    }

    @Test fun searchFindsBrandAndModel() {
        assertTrue(db.search("moondrop chu").any { it.name == "Moondrop Chu 2" })
    }
}
