package dev.mainstein.audwyn

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.mainstein.audwyn.audio.Bands
import dev.mainstein.audwyn.audio.EqCurve
import dev.mainstein.audwyn.audio.EqFilter
import dev.mainstein.audwyn.audio.EqOutput
import dev.mainstein.audwyn.audio.FilterType
import dev.mainstein.audwyn.bt.BrandState
import dev.mainstein.audwyn.bt.Headset
import dev.mainstein.audwyn.bt.XiaomiBuds
import dev.mainstein.audwyn.ui.AppTheme
import dev.mainstein.audwyn.ui.AudwynTheme
import dev.mainstein.audwyn.ui.FilterList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** What the review of 1.20.0 found. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w400dp-h860dp-xxhdpi")
class Release1201Test {
    @get:Rule val compose = createComposeRule()
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()

    private fun out(db: Float, preamp: Float, night: Boolean = false) =
        EqOutput(true, preamp, FloatArray(Bands.COUNT) { db }, FloatArray(Bands.COUNT) { db + 1 }, night)

    // Global mode

    @Test fun theMixAndTheAppPlayTheEqOnce() {
        val mix = out(3f, -4f, night = true)
        // The headset's preset is in the mix already.
        assertFalse(out(3f, -4f, night = true).over(mix).enabled)
        // An app with its own preset plays the difference, and leaves the dynamics to the mix.
        val own = out(-2f, -1f, night = true)
        val rest = own.over(mix)
        assertTrue(rest.enabled)
        assertFalse(rest.nightMode || rest.limiting)
        assertEquals(own.preamp, rest.preamp + mix.preamp, 1e-4f)
        for (i in 0 until Bands.COUNT) {
            assertEquals(own.left[i], rest.left[i] + mix.left[i], 1e-4f)
            assertEquals(own.right[i], rest.right[i] + mix.right[i], 1e-4f)
        }
        // Nothing is playing on the mix: the app needs all of it.
        assertSame(own, own.over(EqOutput.OFF))
        assertSame(EqOutput.OFF, EqOutput.OFF.over(mix))
        // Android 9 stops the mix for an app that has an effect of its own.
        assertSame(own, own.over(mix, mixGoesOn = false))
        assertFalse(mix.over(mix, mixGoesOn = false).enabled)
    }

    // Headset protocols

    @Test fun aFloodOfSmallFramesGetsFewReplies() {
        val x = XiaomiBuds(java.security.SecureRandom())
        val frame = XiaomiBuds.frame(0xC0, 0x51, null, 8, byteArrayOf(1, 0))
        val flood = ByteArray(frame.size * 100) { frame[it % frame.size] }
        assertEquals(32, x.receive(flood, flood.size, x.initialState).first.size)
        // The next data is answered as usual.
        assertEquals(3, x.receive(frame, frame.size, x.initialState).first.size)
    }

    // Typing a value

    private fun gainField(gain: Float): Pair<() -> EqCurve, () -> Int> {
        var curve by mutableStateOf(EqCurve(0f, listOf(EqFilter(FilterType.PEAK, 1000f, gain, 1f))))
        var edits = 0
        compose.setContent {
            AudwynTheme(false, AppTheme.OLED) { FilterList(curve, 12f, 0, {}, false, {}) { curve = it; edits++ } }
        }
        return { curve } to { edits }
    }

    private fun field(name: Int) = compose.onNode(hasSetTextAction() and hasContentDescription(app.getString(name)))

    @Test fun aTypedValueStays() {
        val (curve, edits) = gainField(2f)
        field(R.string.gain).performTextReplacement("4.5")
        field(R.string.gain).performImeAction()
        compose.waitForIdle()
        assertEquals(4.5f, curve().filters[0].gain, 0f)
        assertEquals(1, edits())
    }

    @Test fun lookingAtAFieldChangesNothing() {
        val (curve, edits) = gainField(2.34f)
        field(R.string.gain).performClick()
        field(R.string.frequency).performClick()
        field(R.string.preamp).performClick()
        compose.waitForIdle()
        assertEquals(0, edits())
        assertEquals(2.34f, curve().filters[0].gain, 0f)
    }

    // Battery

    @Test fun aLevelThatHoldsIsStillWrittenDown() {
        val c = Core.get(app)
        val key = "AA:12:01"
        fun count() = c.batteryHistory.all.value[key].orEmpty().size
        fun pass(minutes: Long) = shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMinutes(minutes))
        try {
            c.batteryHistory.forget(key)
            c.monitor.showForTest(Headset(key, "Buds", battery = 80))
            pass(0)
            assertEquals(1, count())
            // The wall clock stands still here, so see that the reading comes round, not that the sample is kept.
            c.batteryHistory.forget(key)
            pass(11)
            assertEquals(1, count())
            // No headset: no more readings.
            c.monitor.showForTest(null); pass(0)
            c.batteryHistory.forget(key)
            pass(30)
            assertEquals(0, count())
        } finally { c.monitor.showForTest(null); c.batteryHistory.forget(key) }
    }

    @Test fun oneEarbudIsShownOnce() {
        shadowOf(app).grantPermissions(android.Manifest.permission.BLUETOOTH_CONNECT, android.Manifest.permission.POST_NOTIFICATIONS)
        val c = Core.get(app)
        val service = Robolectric.buildService(dev.mainstein.audwyn.service.AudwynService::class.java).create()
        try {
            c.monitor.showForTest(Headset("AA", "Buds", battery = 63, brand = BrandState(right = 63)))
            repeat(5) { shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(20) }
            val n = shadowOf(app.getSystemService(android.app.NotificationManager::class.java)).getNotification(1)
            val text = n.extras.getCharSequence(android.app.Notification.EXTRA_TEXT).toString()
            assertEquals(text, 1, Regex("63").findAll(text).count())
        } finally { c.monitor.showForTest(null); service.destroy() }
    }
}
