package dev.mainstein.tunelace

import dev.mainstein.tunelace.audio.EqCurve
import dev.mainstein.tunelace.audio.EqFilter
import dev.mainstein.tunelace.audio.FilterType
import dev.mainstein.tunelace.audio.GraphicEq
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class GraphicEqTest {
    @Test fun bandCurvesEditExactly() {
        val g = floatArrayOf(6f, 5f, 3.5f, 1.5f, 0f, 0f, -1f, 2f, 3.5f, 4f)
        val c = GraphicEq.curve(g)
        assertArrayEquals(g, GraphicEq.exact(c), 0f)
        assertArrayEquals(g, GraphicEq.gainsOf(c), 0f)
        assertNull(GraphicEq.exact(EqCurve(0f, listOf(EqFilter(FilterType.PEAK, 1000f, 3f, 1f)))))
    }

    @Test fun otherCurvesAreFittedClosely() {
        val shelf = EqCurve(0f, listOf(EqFilter(FilterType.LOW_SHELF, 105f, 6f, 0.7f), EqFilter(FilterType.HIGH_SHELF, 8000f, -3f, 0.7f)))
        val fitted = GraphicEq.curve(GraphicEq.gainsOf(shelf))
        for (f in GraphicEq.FREQS) assertTrue("$f Hz", abs(fitted.responseDb(f.toDouble()) - shelf.responseDb(f.toDouble())) < 1.0)
    }

    @Test fun templatesAreValid() {
        assertEquals(10, GraphicEq.TEMPLATES.size)
        GraphicEq.TEMPLATES.forEach { (_, g) -> assertEquals(10, g.size); assertTrue(g.all { it in -GraphicEq.RANGE..GraphicEq.RANGE }) }
    }
}
