package dev.mainstein.tunelace

import dev.mainstein.tunelace.audio.Bands
import dev.mainstein.tunelace.audio.EqCurve
import dev.mainstein.tunelace.audio.EqFilter
import dev.mainstein.tunelace.audio.FilterType
import dev.mainstein.tunelace.data.HearingProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EqMathTest {
    @Test fun peakHitsItsGainAtCentre() {
        val f = EqFilter(FilterType.PEAK, 1000f, 6f, 1f)
        assertEquals(6.0, f.responseDb(1000.0), 0.05)
        assertEquals(0.0, f.responseDb(20.0), 0.1)
    }

    @Test fun shelvesReachFullGainAtTheirEnd() {
        assertEquals(5.0, EqFilter(FilterType.LOW_SHELF, 100f, 5f, 0.7f).responseDb(20.0), 0.3)
        assertEquals(-4.0, EqFilter(FilterType.HIGH_SHELF, 8000f, -4f, 0.7f).responseDb(19000.0), 0.4)
    }

    @Test fun sanitizeClampsGarbage() {
        val s = EqFilter(FilterType.PEAK, 1e9f, 99f, 0f).sanitized()
        assertEquals(20000f, s.freq); assertEquals(24f, s.gain); assertEquals(0.1f, s.q)
        assertTrue(EqCurve(-100f, List(50) { s }).sanitized().filters.size == EqCurve.MAX_FILTERS)
    }

    @Test fun bandsAreAscendingAndCoverTheRange() {
        assertTrue(Bands.cutoffs.toList().zipWithNext().all { (a, b) -> b > a })
        assertEquals(20000f, Bands.cutoffs.last(), 1f)
    }

    @Test fun hearingCorrectionIsHalfTheLossAndCapped() {
        val hp = HearingProfile(listOf(250f, 1000f, 8000f), listOf(0f, 0f, 30f), listOf(0f, 0f, 8f))
        assertEquals(10f, hp.correction(hp.left).last(), 0.01f)
        assertEquals(4f, hp.correction(hp.right).last(), 0.01f)
        assertEquals(0f, hp.correction(hp.left).first(), 0.01f)
    }
}
