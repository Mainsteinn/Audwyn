package dev.mainstein.tunelace

import dev.mainstein.tunelace.bt.BrandState
import dev.mainstein.tunelace.bt.NoiseMode
import dev.mainstein.tunelace.bt.XiaomiAuth
import dev.mainstein.tunelace.bt.XiaomiBuds
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VendorProtocolTest {
    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test fun xiaomiAuthMatchesKnownVector() {
        val challenge = ByteArray(16) { (it * 17 + 3).toByte() }
        assertArrayEquals(hex("feceaaf3744327d6bd63d780c6cda273"), XiaomiAuth.respond(challenge))
    }

    @Test fun xiaomiHandshakeBatteryAndNoise() {
        val x = XiaomiBuds(java.security.SecureRandom())
        var s = x.initialState
        fun feed(f: ByteArray): List<ByteArray> { val (out, n) = x.receive(f, f.size, s); if (n != null) s = n; return out }
        // Earbuds challenge us; we must answer with the transform of their bytes.
        val challenge = ByteArray(16) { (it * 17 + 3).toByte() }
        val reply = feed(XiaomiBuds.frame(0xC0, 0x50, null, 7, byteArrayOf(1) + challenge)).single()
        assertArrayEquals(XiaomiBuds.frame(0x04, 0x50, 0, 7, byteArrayOf(1) + XiaomiAuth.respond(challenge)), reply)
        // Their confirm makes us ask for device info.
        assertEquals(3, feed(XiaomiBuds.frame(0xC0, 0x51, null, 8, byteArrayOf(1, 0))).size)
        // Device info: tag 7 = left 90, right 85 (charging), case unknown.
        feed(XiaomiBuds.frame(0x04, 0x02, 0, 0, byteArrayOf(4, 7, 90, (0x80 or 85).toByte(), -1)))
        assertEquals(90, s.left); assertEquals(85, s.right); assertEquals(null, s.case); assertTrue(s.rightCharging)
        // Status report with case battery and transparency; it must be acknowledged.
        val ack = feed(XiaomiBuds.frame(0xC7, 0x0E, null, 9, byteArrayOf(4, 0, 90, 85, 60, 2, 4, 2)))
        assertEquals(60, s.case); assertEquals(NoiseMode.TRANSPARENCY, s.noise)
        assertArrayEquals(XiaomiBuds.frame(0x04, 0x0E, 0, 9, byteArrayOf()), ack.single())
        assertEquals(1, x.setNoise(NoiseMode.ANC, s).single().let { it[it.size - 2].toInt() })
    }
}
