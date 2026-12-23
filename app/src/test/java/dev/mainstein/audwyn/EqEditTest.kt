package dev.mainstein.audwyn

import dev.mainstein.audwyn.audio.EqCurve
import dev.mainstein.audwyn.audio.EqEdit
import dev.mainstein.audwyn.audio.EqFilter
import dev.mainstein.audwyn.audio.FilterType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EqEditTest {
    @Test fun oneValueAtATimeIsASlightEdit() {
        val a = EqCurve(-2f, listOf(EqFilter(FilterType.PEAK, 100f, 1f, 1f), EqFilter(FilterType.PEAK, 1000f, 2f, 1f)))
        fun with(i: Int, f: (EqFilter) -> EqFilter) = a.copy(filters = a.filters.mapIndexed { j, x -> if (i == j) f(x) else x })
        assertTrue(EqEdit.slight(a, a))
        assertTrue(EqEdit.slight(a, a.copy(preamp = -3f)))
        assertTrue(EqEdit.slight(a, with(1) { it.copy(freq = 900f, gain = 3f) }))
        assertFalse(EqEdit.slight(a, with(1) { it.copy(gain = 3f) }.copy(preamp = -3f)))
        assertFalse(EqEdit.slight(a, EqCurve.FLAT))
        assertFalse(EqEdit.slight(a, a.copy(filters = a.filters.reversed())))
    }

    @Test fun frequencyStepsAreFineAndLandOnTheGrid() {
        assertEquals(101f, EqEdit.stepFreq(100f, 1))
        assertEquals(99f, EqEdit.stepFreq(100f, -1))
        assertEquals(199f, EqEdit.stepFreq(200f, -1))
        assertEquals(205f, EqEdit.stepFreq(200f, 1))
        assertEquals(1240f, EqEdit.stepFreq(1234f, 1))
        assertEquals(1230f, EqEdit.stepFreq(1234f, -1))
        assertEquals(20f, EqEdit.stepFreq(20f, -1))
        assertEquals(20000f, EqEdit.stepFreq(20000f, 1))
    }

    @Test fun gainQAndPreampSteps() {
        assertEquals(0.1f, EqEdit.stepGain(0f, 1))
        assertEquals(-3.3f, EqEdit.stepGain(-3.2f, -1))
        assertEquals(24f, EqEdit.stepGain(24f, 1))
        assertEquals(0.72f, EqEdit.stepQ(0.71f, 1), 1e-4f)
        assertEquals(1.99f, EqEdit.stepQ(2f, -1), 1e-4f)
        assertEquals(2.1f, EqEdit.stepQ(2f, 1), 1e-4f)
        assertEquals(0.1f, EqEdit.stepQ(0.1f, -1), 1e-4f)
        assertEquals(0f, EqEdit.stepPreamp(0f, 1))
        assertEquals(-0.1f, EqEdit.stepPreamp(0f, -1))
    }

    @Test fun autoPreampCoversThePeak() {
        val c = EqCurve(0f, listOf(EqFilter(FilterType.PEAK, 1000f, 6f, 1f)))
        assertEquals(-6f, EqEdit.autoPreamp(c), 0.11f)
        assertEquals(0f, EqEdit.autoPreamp(EqCurve(0f, listOf(EqFilter(FilterType.PEAK, 1000f, -6f, 1f)))))
        assertEquals(0f, EqEdit.autoPreamp(EqCurve(0f, listOf(EqFilter(FilterType.PEAK, 1000f, 6f, 1f, on = false)))))
    }

    @Test fun parsesTypedNumbers() {
        assertEquals(2500f, EqEdit.parse("2.5k", allowKilo = true))
        assertEquals(1.5f, EqEdit.parse(" 1,5 "))
        assertEquals(-3f, EqEdit.parse("-3 dB"))
        assertNull(EqEdit.parse("2.5k"))
        assertNull(EqEdit.parse(""))
        assertNull(EqEdit.parse("NaN"))
        assertNull(EqEdit.parse("1e40"))
    }

    @Test fun sanitizeRepairsNaN() {
        val f = EqFilter(FilterType.PEAK, Float.NaN, Float.NaN, Float.NaN).sanitized()
        assertEquals(EqFilter(FilterType.PEAK, 1000f, 0f, 1f), f)
        assertEquals(1.0, EqEdit.octaves(1.41f), 0.01)
    }
}
