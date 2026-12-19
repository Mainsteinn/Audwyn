package dev.mainstein.tunelace

import dev.mainstein.tunelace.audio.EqCurve
import dev.mainstein.tunelace.audio.EqFilter
import dev.mainstein.tunelace.audio.EqText
import dev.mainstein.tunelace.audio.FilterType
import dev.mainstein.tunelace.audio.Tone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EqTextTest {
    private val autoEq = """
        Preamp: -6.2 dB
        Filter 1: ON LSC Fc 105 Hz Gain 5.4 dB Q 0.70
        Filter 2: ON PK Fc 68 Hz Gain -4.8 dB Q 0.27
        Filter 3: OFF PK Fc 1000 Hz Gain 9 dB Q 1
        Filter 4: ON HSC Fc 10000 Hz Gain -2.0 dB Q 0.70
        Filter: ON PK Fc 3000 Hz Gain 2 dB
    """.trimIndent()

    @Test fun readsAutoEqParametric() {
        val c = EqText.parse(autoEq)!!
        assertEquals(-6.2f, c.preamp, 0.01f)
        assertEquals(listOf(FilterType.LOW_SHELF, FilterType.PEAK, FilterType.PEAK, FilterType.HIGH_SHELF, FilterType.PEAK), c.filters.map { it.type })
        assertEquals(105f, c.filters[0].freq); assertEquals(1f, c.filters[4].q)
        // An OFF filter is kept but bypassed, so it adds nothing to the response.
        assertEquals(listOf(true, true, false, true, true), c.filters.map { it.on })
        assertEquals(0.0, c.filters[2].responseDb(1000.0), 1e-9)
    }

    @Test fun roundTrips() {
        val c = EqText.parse(autoEq)!!
        val again = EqText.parse(EqText.toParametric(c))!!
        assertEquals(c.filters.size, again.filters.size)
        c.filters.zip(again.filters).forEach { (a, b) -> assertEquals(a.type, b.type); assertEquals(a.on, b.on); assertEquals(a.gain, b.gain, 0.06f); assertEquals(a.q, b.q, 0.006f) }
    }

    @Test fun rejectsAndClampsHostileText() {
        assertNull(EqText.parse("hello"))
        assertNull(EqText.parse("x".repeat(EqText.MAX_CHARS + 1)))
        val c = EqText.parse("Preamp: NaN dB\nFilter 1: ON PK Fc 999999 Hz Gain 500 dB Q 0.0001\nFilter 2: ON PK Fc 100 Hz Gain 1 dB Q 0")!!
        assertEquals(1, c.filters.size)
        assertEquals(20000f, c.filters[0].freq); assertEquals(24f, c.filters[0].gain); assertEquals(0.1f, c.filters[0].q)
        val many = (1..50).joinToString("\n") { "Filter $it: ON PK Fc 1000 Hz Gain 1 dB Q 1" }
        assertEquals(EqCurve.MAX_FILTERS, EqText.parse(many)!!.filters.size)
    }

    @Test fun graphicHas127Points() {
        val g = EqText.toGraphic(EqCurve(-3f, listOf(EqFilter(FilterType.PEAK, 1000f, 6f, 1f))))
        assertTrue(g.startsWith("GraphicEQ: 20 -3.0; "))
        assertEquals(127, g.removePrefix("GraphicEQ: ").split("; ").size)
    }

    @Test fun toneAddsShelvesAndHeadroom() {
        assertEquals(EqCurve.FLAT, Tone.apply(EqCurve.FLAT, 0f, 0f))
        val t = Tone.apply(EqCurve.FLAT, 4f, -2f)
        assertEquals(-4f, t.preamp)
        assertTrue(t.responseDb(30.0) > 3.5)
        assertTrue(t.responseDb(16000.0) < -1.5)
        assertEquals(6f, Tone.apply(EqCurve.FLAT, 50f, 0f).filters[0].gain)
    }
}
