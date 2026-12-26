package dev.mainstein.audwyn

import dev.mainstein.audwyn.bt.Brands
import dev.mainstein.audwyn.data.AppState
import dev.mainstein.audwyn.data.AutoEqDb
import dev.mainstein.audwyn.data.Backup
import dev.mainstein.audwyn.data.DeviceProfile
import dev.mainstein.audwyn.data.cleanName
import dev.mainstein.audwyn.data.withoutOwner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File

class Release118Test {
    companion object {
        lateinit var db: AutoEqDb

        @BeforeClass @JvmStatic
        fun load() { db = File("src/main/assets/autoeq.bin").inputStream().use(AutoEqDb::parse) }
    }

    @Test fun ownerNamesAreDropped() {
        assertEquals("Buds2", withoutOwner("Alex adlı kişiye ait Buds2"))
        assertEquals("Buds2 Pro", withoutOwner("Alex's Buds2 Pro"))
        assertEquals("Buds3 Pro", withoutOwner("Buds3 Pro von Lena"))
        assertEquals("Buds FE", withoutOwner("Buds FE de Marie"))
        // Names without an owner stay as they are.
        assertEquals("WF-1000XM5", withoutOwner("WF-1000XM5"))
        // An iPhone names them in its own language, and people have more than one name.
        for (n in listOf("Alex'in AirPods Pro'su", "Alex kullanıcısının AirPods\u00A0Pro’su", "AirPods Pro von Alex Beispiel", "AirPods Pro - Alex", "Alex’s AirPods Pro", "AirPods Pro de Alex"))
            assertEquals(n, "AirPods Pro", withoutOwner(n))
        assertEquals(listOf("AirPods", "AirPods Max", "AirPods Pro 2"), listOf("Alex'in AirPods'u", "AirPods Max di Alex", "AirPods Pro 2").map(::withoutOwner))
        assertEquals("Galaxy Buds2 Pro", withoutOwner("Galaxy Buds2 Pro"))
        assertEquals("Buds2", cleanName("Alex adlı kişiye ait Buds2"))
    }

    @Test fun phoneNamedBudsStillMatchTheirModel() {
        assertEquals("Samsung Galaxy Buds2", db.match("Alex adlı kişiye ait Buds2")?.name?.substringBefore(" (")?.trim())
        assertTrue(db.match("Alex's Buds2 Pro")?.name.orEmpty().startsWith("Samsung Galaxy Buds2 Pro"))
    }

    @Test fun searchIgnoresExtraWords() {
        assertTrue(db.search("Alex adlı kişiye ait Buds2").any { it.name.startsWith("Samsung Galaxy Buds2") })
        assertTrue(db.search("my xm5").any { it.name.contains("XM5") })
    }

    @Test fun shareSettingFollowsThePhoneByDefaultAndSurvivesBackup() {
        assertEquals(null, DeviceProfile().shareLink)
        val text = Backup.export(AppState(devices = mapOf("AA:BB:CC:DD:EE:FF" to DeviceProfile(name = "Galaxy Buds2", shareLink = true))))
        assertEquals(true, Backup.restore(text, AppState())!!.devices["AA:BB:CC:DD:EE:FF"]?.shareLink)
    }

    @Test fun buds2IsFoundWithoutTypingTheBrand() {
        for (q in listOf("Buds2", "Buds 2", "buds 2", "Galaxy Buds 2", "Alex adlı kişiye ait Buds 2", "my Buds 2")) {
            assertTrue(q, db.search(q).take(8).any { it.name.startsWith("Samsung Galaxy Buds2") })
        }
    }

    @Test fun onlyHeadphonesAreControlled() {
        // Headset, hands-free, headphones and an unset class.
        for (c in listOf(0x0404, 0x0408, 0x0418, 0x0400, 0x1F00, null)) assertTrue("$c", Brands.isHeadphones(c))
        // Loudspeaker, portable audio, car audio, set-top box, hi-fi, TV, computer, phone.
        for (c in listOf(0x0414, 0x041C, 0x0420, 0x0424, 0x0428, 0x043C, 0x0104, 0x0204)) assertFalse("$c", Brands.isHeadphones(c))
    }

    @Test fun unknownDevicesGetNoConnectionAttempt() {
        for (n in listOf("Car Multimedia", "BT-RADIO", "My Buds")) {
            assertTrue(n, Brands.candidates(n, emptyList()).isEmpty())
            assertFalse(n, Brands.mayUseGatt(n))
        }
        assertTrue(Brands.mayUseGatt("MOONDROP Space Travel 2"))
        assertTrue(Brands.mayUseGatt("JBL Live Pro 2"))
    }
}
