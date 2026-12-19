package dev.mainstein.tunelace

import dev.mainstein.tunelace.bt.BrandState
import dev.mainstein.tunelace.bt.SamsungBuds
import dev.mainstein.tunelace.service.EarPause
import dev.mainstein.tunelace.service.EarPause.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EarPauseTest {
    private val a = "AA:BB:CC:DD:EE:FF"

    @Test fun pausesWhenOutAndResumesOnlyWhatItPaused() {
        val w = EarPause()
        assertEquals(Action.NONE, w.update(a, true, true, true, 0))
        assertEquals(Action.PAUSE, w.update(a, false, true, true, 1000))
        assertEquals(Action.PLAY, w.update(a, true, true, false, 5000))
        // Taken out while nothing plays: nothing to pause, so nothing to resume later.
        assertEquals(Action.NONE, w.update(a, false, true, false, 6000))
        assertEquals(Action.NONE, w.update(a, true, true, false, 7000))
    }

    @Test fun noResumeAfterLongBreakOrWhenDisabled() {
        val w = EarPause()
        w.update(a, true, true, true, 0)
        assertEquals(Action.PAUSE, w.update(a, false, true, true, 0))
        assertEquals(Action.NONE, w.update(a, true, true, false, EarPause.RESUME_WINDOW_MS + 1))
        val off = EarPause()
        off.update(a, true, false, true, 0)
        assertEquals(Action.NONE, off.update(a, false, false, true, 1))
    }

    @Test fun firstReadingAndUnknownNeverAct() {
        val w = EarPause()
        assertEquals(Action.NONE, w.update(a, false, true, true, 0))
        assertEquals(Action.NONE, w.update(a, null, true, true, 1))
        assertEquals(Action.NONE, w.update("11:22:33:44:55:66", false, true, true, 2))
    }

    @Test fun inEarSummary() {
        assertNull(BrandState().inEar)
        assertEquals(true, BrandState(leftInEar = false, rightInEar = true).inEar)
        assertEquals(false, BrandState(leftInEar = false, rightInEar = null).inEar)
    }

    @Test fun galaxyBudsPlacement() {
        val buds = SamsungBuds(SamsungBuds.modelFor("Galaxy Buds2 Pro")!!)
        // STATUS_UPDATED: revision, left %, right %, coupled, main, placement (left wearing, right in case), case %.
        val frame = buds.encode(96, byteArrayOf(1, 80, 70, 1, 0, 0x13, 50, 0))
        val s = buds.receive(frame, frame.size, buds.initialState).second!!
        assertEquals(true, s.leftInEar); assertEquals(false, s.rightInEar); assertEquals(80, s.left)
        val legacy = SamsungBuds(SamsungBuds.modelFor("Galaxy Buds (1234)")!!)
        val f2 = legacy.encode(96, byteArrayOf(1, 80, 70, 1, 0, 16))
        val s2 = legacy.receive(f2, f2.size, legacy.initialState).second!!
        assertEquals(true, s2.leftInEar); assertEquals(false, s2.rightInEar)
    }
}
