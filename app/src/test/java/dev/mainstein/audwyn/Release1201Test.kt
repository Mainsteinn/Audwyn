package dev.mainstein.audwyn

import android.bluetooth.BluetoothProfile
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.mainstein.audwyn.audio.Bands
import dev.mainstein.audwyn.audio.EqCurve
import dev.mainstein.audwyn.audio.EqFilter
import dev.mainstein.audwyn.audio.EqOutput
import dev.mainstein.audwyn.audio.FilterType
import dev.mainstein.audwyn.audio.Target
import dev.mainstein.audwyn.bt.BrandState
import dev.mainstein.audwyn.bt.Headset
import dev.mainstein.audwyn.bt.HeadsetMonitor
import dev.mainstein.audwyn.bt.RetryPlan
import dev.mainstein.audwyn.bt.XiaomiBuds
import dev.mainstein.audwyn.data.DeviceProfile
import dev.mainstein.audwyn.ui.AppTheme
import dev.mainstein.audwyn.ui.AudwynTheme
import dev.mainstein.audwyn.ui.FilterList
import dev.mainstein.audwyn.ui.capitals
import dev.mainstein.audwyn.widget.shownName
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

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

    private var curve by mutableStateOf(EqCurve.FLAT)
    private var open by mutableIntStateOf(0)
    private var shown by mutableStateOf(true)

    /** A list of filters with these gains, the first one open and 4.5 typed into its gain, without Done. */
    private fun typing(vararg gains: Float) {
        curve = EqCurve(0f, gains.mapIndexed { i, g -> EqFilter(FilterType.PEAK, 1000f * (i + 1), g, 1f) })
        compose.setContent {
            AudwynTheme(false, AppTheme.OLED) {
                Column(Modifier.verticalScroll(rememberScrollState())) { if (shown) FilterList(curve, 12f, open, { open = it }, false, {}) { curve = it } }
            }
        }
        field(R.string.gain).performTextReplacement("4.5")
        compose.waitForIdle()
    }
    private fun gains(): List<Pair<Float, Float>> { compose.waitForIdle(); return curve.filters.map { it.freq to it.gain } }
    private fun tap(name: Int, at: Int = 0) = compose.onAllNodesWithContentDescription(app.getString(name))[at].performScrollTo().performClick()

    @Test fun clearingWhileTypingClears() {
        typing(2f, 3f)
        compose.onNodeWithText(app.getString(R.string.clear)).performClick()
        assertEquals(emptyList<Any>(), gains())
    }

    @Test fun aDeletedFilterStaysDeleted() {
        typing(2f)
        tap(R.string.remove_filter)
        assertEquals(emptyList<Any>(), gains())
    }

    @Test fun theNextFilterDoesNotGetTheNumber() {
        typing(2f, 2f)
        tap(R.string.remove_filter)
        assertEquals(listOf(2000f to 2f), gains())
    }

    @Test fun deletingAnotherFilterKeepsTheNumber() {
        typing(2f, 3f)
        tap(R.string.remove_filter, 1)
        assertEquals(listOf(1000f to 4.5f), gains())
    }

    @Test fun aStepStartsFromTheNumber() {
        typing(2f)
        compose.onNodeWithContentDescription(app.getString(R.string.increase_1, app.getString(R.string.gain))).performScrollTo().performClick()
        assertEquals(listOf(1000f to 4.6f), gains())
        // Back to what the field said before: it must not go on showing the number typed.
        field(R.string.gain).performTextReplacement("4.5")
        compose.onNodeWithContentDescription(app.getString(R.string.increase_1, app.getString(R.string.gain))).performClick()
        assertEquals(listOf(1000f to 4.6f), gains())
        field(R.string.gain).assert(hasText("4.6"))
    }

    @Test fun anotherPresetDropsTheNumber() {
        typing(2f, 3f)
        val preset = EqCurve(-3f, listOf(EqFilter(FilterType.PEAK, 500f, 2f, 1f)))
        curve = preset
        compose.waitForIdle()
        field(R.string.gain).assert(hasText("2.0"))
        field(R.string.frequency).performClick()
        compose.waitForIdle()
        assertEquals(preset, curve)
    }

    @Test fun leavingThePageKeepsTheNumber() {
        typing(2f, 3f)
        shown = false
        assertEquals(listOf(1000f to 4.5f, 2000f to 3f), gains())
    }

    // Links

    @Test fun aLinkThatKeepsDroppingIsLeftAlone() {
        val plan = RetryPlan()
        // It answers and drops within seconds, as when another app holds the headset.
        assertEquals(listOf(2_000L, 5_000L, 15_000L, null, null), List(5) { plan.next(3_000) })
        // One that held for a while gets all of its tries again.
        assertEquals(listOf(2_000L, 5_000L), listOf(plan.next(RetryPlan.STEADY_MS), plan.next(0)))
        assertEquals(2_000L, plan.next(10 * RetryPlan.STEADY_MS))
    }

    @Test fun aHeadsetGoesWithBluetooth() {
        shadowOf(app).grantPermissions(android.Manifest.permission.BLUETOOTH_CONNECT)
        val monitor = HeadsetMonitor(app)
        monitor.start(); shadowOf(android.os.Looper.getMainLooper()).idle()
        val device = android.bluetooth.BluetoothAdapter.getDefaultAdapter().getRemoteDevice("AA:BB:CC:DD:EE:21").also { shadowOf(it).setName("Buds") }
        val proxy = java.lang.reflect.Proxy.newProxyInstance(javaClass.classLoader, arrayOf(BluetoothProfile::class.java)) { _, m, _ -> if (m.name == "getConnectedDevices") listOf(device) else null } as BluetoothProfile
        val listener = HeadsetMonitor::class.java.getDeclaredField("proxies").apply { isAccessible = true }.get(monitor) as BluetoothProfile.ServiceListener
        listener.onServiceConnected(BluetoothProfile.A2DP, proxy)
        assertEquals("Buds", monitor.headset.value?.name)
        listener.onServiceDisconnected(BluetoothProfile.A2DP)
        assertNull(monitor.headset.value)
        assertTrue(monitor.connected.value.isEmpty())
        monitor.stop()
        // Late news after the end starts nothing.
        listener.onServiceDisconnected(BluetoothProfile.A2DP)
        assertNull(monitor.headset.value)
    }

    // Names and languages

    @Test fun theWidgetNamesWiredHeadphones() {
        val jack = Target("wired:jack", "Wired headphones", true)
        val mine = mapOf("wired:jack" to DeviceProfile(name = "Wired headphones", nickname = "Studio"))
        assertNull(shownName(null, null, mine))
        assertEquals("Studio", shownName(null, jack, mine))
        assertEquals(app.getString(R.string.wired_headphones), shownName(null, jack, emptyMap()))
        assertEquals("Buds", shownName(Headset("AA", "Buds"), jack, mine))
    }

    @Test fun capitalsFollowTheLanguage() {
        assertEquals("DİNLEME", capitals("Dinleme", java.util.Locale.forLanguageTag("tr-TR")))
        assertEquals("LISTENING", capitals("Listening", java.util.Locale.ENGLISH))
        // Azerbaijani has the dotted İ too, but reads Audwyn in English.
        assertEquals("LISTENING", capitals("Listening", java.util.Locale.forLanguageTag("az")))
    }

    @Test fun anotherLanguageReachesTheNotification() {
        shadowOf(app).grantPermissions(android.Manifest.permission.BLUETOOTH_CONNECT, android.Manifest.permission.POST_NOTIFICATIONS)
        val c = Core.get(app)
        val service = Robolectric.buildService(dev.mainstein.audwyn.service.AudwynService::class.java).create()
        val nm = app.getSystemService(android.app.NotificationManager::class.java)
        fun text(): String {
            repeat(5) { shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(20) }
            return shadowOf(nm).getNotification(1).extras.getCharSequence(android.app.Notification.EXTRA_TEXT).toString()
        }
        try {
            c.monitor.showForTest(Headset("AA", "Buds", brand = BrandState(left = 60, right = 60, case = 50)))
            assertTrue(text(), text().contains("Case 50%"))
            RuntimeEnvironment.setQualifiers("+tr")
            app.onConfigurationChanged(app.resources.configuration)
            assertTrue(text(), text().contains("Kutu"))
            assertEquals(app.getString(R.string.channel_battery_status), nm.getNotificationChannel("battery_status").name.toString())
        } finally {
            c.monitor.showForTest(null); service.destroy()
            RuntimeEnvironment.setQualifiers("+en"); app.onConfigurationChanged(app.resources.configuration)
        }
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
