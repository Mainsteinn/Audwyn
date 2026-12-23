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
        assertEquals(40, BatteryMath.levelOf(buds(60, 40)))
        assertEquals(70, BatteryMath.levelOf(Headset("a", "x", battery = 70)))
        assertNull(BatteryMath.levelOf(Headset("a", "x")))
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
