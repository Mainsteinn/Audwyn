package dev.mainstein.tunelace

import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.mainstein.tunelace.bt.BrandState
import dev.mainstein.tunelace.bt.LinkLog
import dev.mainstein.tunelace.bt.QualcommGaia
import dev.mainstein.tunelace.bt.QualcommGaia.Companion.T_RESPONSE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReviewFixesTest {
    private fun checked(f: ByteArray, good: Boolean): ByteArray {
        val c = f.copyOf(f.size + 1)
        c[2] = (c[2].toInt() or 0x01).toByte()
        var x = 0
        for (i in 0 until c.size - 1) x = x xor c[i].toInt()
        c[c.size - 1] = (if (good) x else x xor 0x55).toByte()
        return c
    }

    @Test fun gaiaChecksumIsVerified() {
        val f = QualcommGaia.frame(13, 1, byteArrayOf(1, 80), T_RESPONSE)
        assertNull(QualcommGaia().receive(checked(f, false), f.size + 1, BrandState()).second?.left)
        assertEquals(80, QualcommGaia().receive(checked(f, true), f.size + 1, BrandState()).second?.left)
    }

    @Test fun addressHiddenAcrossTheCut() {
        val log = LinkLog()
        log.reset("A1:B2:C3:D4:E5:F6")
        val msg = ByteArray(70) + byteArrayOf()
        val addr = byteArrayOf(0xA1.toByte(), 0xB2.toByte(), 0xC3.toByte(), 0xD4.toByte(), 0xE5.toByte(), 0xF6.toByte())
        addr.copyInto(msg, 60)
        log.received(msg, msg.size)
        // An address split over two reads.
        log.received(byteArrayOf(9, 9, 0xA1.toByte(), 0xB2.toByte(), 0xC3.toByte()), 5)
        val text = log.snapshot().joinToString("\n")
        assertFalse(text, text.contains("A1 B2"))
        assertFalse(text, text.contains("A1"))
        assertFalse(text, text.contains(","))
    }
}
