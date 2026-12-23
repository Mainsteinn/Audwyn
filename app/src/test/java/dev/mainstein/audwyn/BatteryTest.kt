package dev.mainstein.audwyn

import dev.mainstein.audwyn.bt.BrandState
import dev.mainstein.audwyn.bt.Headset
import dev.mainstein.audwyn.data.BatteryMath
import dev.mainstein.audwyn.data.BatterySample
import dev.mainstein.audwyn.service.LowBatteryWatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryTest {
    private fun buds(l: Int?, r: Int?, charging: Boolean = false) =
        Headset("AA:BB:CC:DD:EE:FF", "Buds", brand = BrandState(left = l, right = r, case = 90, leftCharging = charging, rightCharging = charging))

    @Test fun levelIsTheLowerEarbudNotTheCase() {
        assertEquals(40 to 3, BatteryMath.reading(buds(60, 40)))
        assertEquals(60 to 1, BatteryMath.reading(buds(60, null)))
        assertEquals(40 to 2, BatteryMath.reading(buds(null, 40)))
        assertEquals(70 to 0, BatteryMath.reading(Headset("a", "x", battery = 70)))
        assertEquals(74 to 4, BatteryMath.reading(Headset("a", "x", battery = 70, brand = BrandState(single = 74))))
        assertNull(BatteryMath.reading(Headset("a", "x")))
        // Android's rounded number isn't written down while the headset's own is about to come.
        assertNull(BatteryMath.reading(Headset("a", "x", battery = 70, linking = true)))
    }

    @Test fun onlyTheSameEarbudsAreCompared() {
        // Both in for half an hour, the left one alone for ten minutes, then both again: 1 % every 3 minutes all along.
        val both = (0..10).map { BatterySample(it * 180L, 60 - it, 3) }
        val left = (11..13).map { BatterySample(it * 180L, 80 - it, 1) }
        val again = (14..20).map { BatterySample(it * 180L, 60 - it, 3) }
        assertTrue(BatteryMath.minutesLeft(both + left + again, 3600)!! in 115..125)
        // The left one has only just been alone: too early to say.
        assertNull(BatteryMath.minutesLeft(both + left, 13 * 180L))
        // What Android read while the controls were away doesn't end the run either.
        assertTrue(BatteryMath.minutesLeft(both + BatterySample(1900, 40) + again, 3600)!! in 115..125)
        // A change of earbuds is written down at once, even at the same level.
        assertEquals(2, BatteryMath.add(listOf(BatterySample(0, 60, 3)), 10, 60, 1).size)
    }

    @Test fun samplesAreThinnedAndBounded() {
        var s = emptyList<BatterySample>()
        s = BatteryMath.add(s, 1000, 80)
        assertSame(s, BatteryMath.add(s, 1100, 80))
        assertEquals(2, BatteryMath.add(s, 1100, 79).size)
        assertEquals(2, BatteryMath.add(s, 1700, 80).size)
        // Old readings fall away.
        s = BatteryMath.add(s, 1000 + BatteryMath.KEEP_SECONDS + 10, 50)
        assertEquals(1, s.size)
        // A clock that went back a little is ignored.
        val last = s.last().t
        assertSame(s, BatteryMath.add(s, last - 30, 40))
        // One that was days ahead must not stop the history until that day comes.
        val ahead = listOf(BatterySample(500, 90), BatterySample(900_000, 85), BatterySample(900_600, 85))
        assertEquals(listOf(BatterySample(500, 90), BatterySample(1500, 80)), BatteryMath.add(ahead, 1500, 80))
    }

    @Test fun estimateFollowsTheCurrentDischarge() {
        // 1 % every 3 minutes from 90 % → at 70 % about 210 minutes remain.
        val s = (0..20).map { BatterySample(it * 180L, 90 - it) }
        val m = BatteryMath.minutesLeft(s, 20 * 180L)
        assertNotNull(m); assertTrue(m!! in 205..215)
        // Charging since then: no estimate.
        assertNull(BatteryMath.minutesLeft(s + BatterySample(21 * 180L, 80), 21 * 180L))
        // Too little data.
        assertNull(BatteryMath.minutesLeft(s.take(3), 360))
        // An hour-long gap (headset off) breaks the run.
        val gap = listOf(BatterySample(0, 90), BatterySample(600, 88), BatterySample(8000, 80), BatterySample(8600, 78))
        assertNull(BatteryMath.minutesLeft(gap, 8600))
    }

    @Test fun lowBatteryWarnsOncePerStage() {
        val w = LowBatteryWatch()
        assertTrue(w.check(buds(50, 50), 20).isEmpty())
        assertEquals(listOf(R.string.right_earbud to 19), w.check(buds(50, 19), 20))
        assertTrue(w.check(buds(50, 18), 20).isEmpty())
        assertEquals(listOf(R.string.right_earbud to 10), w.check(buds(45, 10), 20))
        assertTrue(w.check(buds(45, 9), 20).isEmpty())
        // Charging resets it; the next discharge warns again.
        assertTrue(w.check(buds(45, 9, charging = true), 20).isEmpty())
        assertEquals(listOf(R.string.left_earbud to 15, R.string.right_earbud to 15), w.check(buds(15, 15), 20))
        // Another headset starts fresh.
        assertEquals(listOf(R.string.headset to 12), w.check(Headset("11:22:33:44:55:66", "Cans", battery = 12), 20))
    }
}
