package dev.mainstein.audwyn

import android.bluetooth.BluetoothProfile
import android.media.AudioManager
import android.media.audiofx.DynamicsProcessing
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.mainstein.audwyn.audio.EqCurve
import dev.mainstein.audwyn.audio.EqEngine
import dev.mainstein.audwyn.audio.EqOutput
import dev.mainstein.audwyn.audio.EqText
import dev.mainstein.audwyn.audio.MicTest
import dev.mainstein.audwyn.bt.BrandState
import dev.mainstein.audwyn.bt.Brands
import dev.mainstein.audwyn.bt.Headset
import dev.mainstein.audwyn.bt.HeadsetMonitor
import dev.mainstein.audwyn.data.AppState
import dev.mainstein.audwyn.data.Backup
import dev.mainstein.audwyn.data.DeviceProfile
import dev.mainstein.audwyn.data.JsonStore
import dev.mainstein.audwyn.data.ListeningMath
import dev.mainstein.audwyn.data.PresetRef
import dev.mainstein.audwyn.service.LowBatteryWatch
import dev.mainstein.audwyn.ui.AppTheme
import dev.mainstein.audwyn.ui.AudwynTheme
import dev.mainstein.audwyn.ui.HearingTestPage
import dev.mainstein.audwyn.ui.SettingsPage
import dev.mainstein.audwyn.ui.SettingsScreen
import dev.mainstein.audwyn.ui.SoundCheckCard
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** What the third, fourth and fifth look at 1.20.1 found. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w400dp-h860dp-xxhdpi")
class Review1201Test {
    @get:Rule val compose = createComposeRule()
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val main = shadowOf(android.os.Looper.getMainLooper())

    // What is kept

    @Test fun oneLowBatteryWarnsOnce() {
        val w = LowBatteryWatch()
        val h = Headset("A", "Buds", battery = 18)
        val buds = h.copy(brand = BrandState(left = 18, right = 60))
        assertEquals(listOf(R.string.headset to 18), w.check(h, 20))
        // The same battery, now told apart by the earbuds themselves, and back when their link drops.
        assertTrue(w.check(buds, 20).isEmpty())
        assertTrue(w.check(h, 20).isEmpty())
        // Lower still is news again, and only once.
        assertEquals(listOf(R.string.left_earbud to 9), w.check(h.copy(brand = BrandState(left = 9, right = 55)), 20))
        assertTrue(w.check(h.copy(battery = 9), 20).isEmpty())
        // The other earbud had been fine all along.
        assertEquals(listOf(R.string.right_earbud to 20), LowBatteryWatch().run { check(buds, 20); check(h.copy(brand = BrandState(left = 17, right = 20)), 20) })
        // Another headset in between changes nothing.
        w.check(Headset("B", "Other", battery = 90), 20)
        assertTrue(w.check(h.copy(battery = 9), 20).isEmpty())
        // Charged and low once more.
        w.check(h.copy(battery = 80), 20)
        assertEquals(listOf(R.string.headset to 19), w.check(h.copy(battery = 19), 20))
    }

    @Test fun aLongUsbNameSurvivesABackup() {
        val key = "wired:usb:" + "x".repeat(60)
        val back = Backup.restore(Backup.export(AppState(devices = mapOf(key to DeviceProfile(name = "DAC", bass = 3f)))))
        assertEquals(3f, back!!.devices[key]!!.bass)
    }

    @Test fun aClockSetBackKeepsTheDays() {
        val days = (1L..30L).fold(emptyList<dev.mainstein.audwyn.data.ListeningDay>()) { l, d -> ListeningMath.add(l, 20_000 + d, "a", "h", 60) }
        val wrong = ListeningMath.add(days, 10, "a", "h", 60)
        assertEquals(31, wrong.size)
        // Right again: the days are all there and the wrong one is gone.
        assertEquals(days.map { it.day }, ListeningMath.add(wrong, 20_030, "a", "h", 5).map { it.day })
        // However wrong the clock is, the list stays short.
        assertEquals(ListeningMath.KEEP_DAYS * 2, (200L downTo 1L).fold(days) { l, d -> ListeningMath.add(l, d * 40, "a", "h", 60) }.size)
    }

    private fun store(f: File) = JsonStore(f, AppState.serializer(), "t", empty = { AppState(pulsedTone = false) }, clean = { it.upgraded() })

    @Test @Config(sdk = [28]) fun anInterruptedSaveIsReadFromItsCopy() {
        val f = File(app.filesDir, "interrupted.json")
        File(f.path + ".bak").writeText("""{"lowBatteryLevel":33}""")
        assertFalse(f.exists())
        assertEquals(33, store(f).state.value.lowBatteryLevel)
    }

    @Test fun settingsOfANewerVersionStayReadable() {
        val f = File(app.filesDir, "newer.json")
        f.writeText("""{"schema":9,"lowBatteryLevel":33,"later":[1],"devices":{"A":{"name":"Buds","preset":{"kind":"TOMORROW","name":"x"}}}}""")
        val s = store(f).state.value
        assertEquals(33, s.lowBatteryLevel)
        assertEquals("Buds", s.devices["A"]!!.name)
        // Its number isn't kept, or the step to that version would never run.
        assertEquals(AppState.SCHEMA, s.schema)
        assertEquals(AppState(pulsedTone = false), store(File(app.filesDir, "none.json")).state.value)
    }

    // Names

    @Test fun aRenamedHeadsetIsStillKnown() {
        assertEquals("Galaxy Buds2 Pro", Brands.modelName("Galaxy Buds2 Pro", "Kitchen"))
        assertEquals("Buds", Brands.modelName("Buds", "Buds"))
        assertEquals("Kitchen", Brands.modelName(null, "Kitchen"))
        // Neither says anything: the headset's own. Only the typed one does: that.
        assertEquals("BT-01", Brands.modelName("BT-01", "Kitchen"))
        assertEquals("JBL Tune 760", Brands.modelName("BT-01", "JBL Tune 760"))

        shadowOf(app).grantPermissions(android.Manifest.permission.BLUETOOTH_CONNECT)
        val monitor = HeadsetMonitor(app)
        monitor.start(); main.idle()
        val device = android.bluetooth.BluetoothAdapter.getDefaultAdapter().getRemoteDevice("AA:BB:CC:DD:EE:31")
        shadowOf(device).setName("Galaxy Buds2 Pro"); shadowOf(device).setAlias("Kitchen")
        val proxy = java.lang.reflect.Proxy.newProxyInstance(javaClass.classLoader, arrayOf(BluetoothProfile::class.java)) { _, m, _ -> if (m.name == "getConnectedDevices") listOf(device) else null } as BluetoothProfile
        (HeadsetMonitor::class.java.getDeclaredField("proxies").apply { isAccessible = true }.get(monitor) as BluetoothProfile.ServiceListener).onServiceConnected(BluetoothProfile.A2DP, proxy)
        assertEquals("Kitchen", monitor.headset.value?.name)
        assertEquals("Galaxy Buds2 Pro", monitor.headset.value?.model)
        monitor.stop()
    }

    @Test fun aNameThatComesLateStillFindsTheModel() {
        val c = Core.get(app)
        val key = "AA:12:31"
        // Reading and searching the presets happens in the background, which takes its time on a busy machine.
        fun settle(done: () -> Boolean) { repeat(1500) { main.idle(); if (done()) return; Thread.sleep(20) }; error("Nothing came") }
        try {
            c.loadDb(); settle { c.db.value != null }
            c.monitor.showForTest(Headset(key, key)); repeat(5) { main.idle(); Thread.sleep(20) }
            assertNull(c.store.state.value.devices[key])
            // As an earlier version left it.
            c.store.updateDevice(key) { DeviceProfile(name = key, bass = 2f) }; main.idle()
            c.monitor.showForTest(Headset(key, "Kitchen", model = "WF-1000XM5"))
            settle { c.store.state.value.devices[key]?.model != null }
            val p = c.store.state.value.devices[key]!!
            assertEquals("Kitchen", p.name)
            assertTrue(p.model!!, p.model!!.contains("WF-1000XM5"))
            assertEquals(2f, p.bass)
        } finally { c.monitor.showForTest(null); c.reset(key); main.idle() }
    }

    // What Android allows

    @Test fun alertsThatCannotShowSaySo() {
        val c = Core.get(app)
        val nm = shadowOf(app.getSystemService(android.app.NotificationManager::class.java))
        val before = c.store.state.value
        c.store.update { it.copy(lowBatteryAlert = true) }
        val stage = Stage()
        try {
            nm.setNotificationsEnabled(false)
            compose.setContent { CompositionLocalProvider(LocalLifecycleOwner provides stage) { AudwynTheme(false, AppTheme.LIGHT) { SettingsScreen(c, SettingsPage.NOTIFICATIONS) {} } } }
            compose.onNodeWithText(app.getString(R.string.notifications_off)).assertIsDisplayed()
            compose.onNodeWithText(app.getString(R.string.app_settings)).performClick()
            val asked = shadowOf(app).nextStartedActivity
            assertEquals(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS, asked.action)
            // Back from Android's settings, where they were turned on.
            compose.runOnUiThread { stage.lifecycle.currentState = Lifecycle.State.STARTED }
            nm.setNotificationsEnabled(true)
            compose.runOnUiThread { stage.lifecycle.currentState = Lifecycle.State.RESUMED }; compose.waitForIdle()
            compose.onNodeWithText(app.getString(R.string.notifications_off)).assertDoesNotExist()
        } finally { nm.setNotificationsEnabled(true); c.store.update { before } }
    }

    // Sound

    @Test fun textsFromOtherProgramsAreReadWhole() {
        val plain = "Preamp: -6.5 dB\nFilter 1: ON PK Fc 50 Hz Gain -3.5 dB Q 1.41\nFilter 2: ON PK Fc 2310 Hz Gain 2 dB Q 2"
        val want = EqText.parse(plain)
        assertEquals(EqCurve(-6.5f, want!!.filters), want)
        assertEquals(want, EqText.parse("\uFEFF" + plain))
        assertEquals(want, EqText.parse("Preamp: -6,5 dB\nFilter 1: ON PK Fc 50,0 Hz Gain -3,5 dB Q 1,41\nFilter 2: ON PK Fc 2,310 Hz Gain 2,0 dB Q 2,00"))
        assertEquals(want, EqText.parse("Preamp: -6,5 dB\nFilter 1: ON PK Fc 50,0 Hz Gain -3,5 dB Q 1,41\nFilter 2: ON PK Fc 2.310,0 Hz Gain 2,0 dB Q 2,00"))
        assertEquals(want, EqText.parse("Preamp: -6.5 dB\nFilter 1: ON PK Fc 50.0 Hz Gain -3.5 dB Q 1.41\nFilter 2: ON PK Fc 2,310.0 Hz Gain 2.0 dB Q 2.00"))
        val graphic = EqText.parse("GraphicEQ: 20 -3.5; 1000 0; 20000 2.5")
        assertNotNull(graphic)
        assertEquals(graphic, EqText.parse("\uFEFFGraphicEQ: 20 -3,5; 1000 0; 20000 2,5"))
        assertEquals(graphic, EqText.parse("GraphicEQ: 20, -3.5; 1000, 0; 20000, 2.5"))
    }

    @Test fun theMicrophoneTestLeavesACallAlone() {
        val am = app.getSystemService(AudioManager::class.java)
        am.mode = AudioManager.MODE_IN_CALL
        val test = MicTest(app)
        runBlocking { test.run() }
        assertEquals(MicTest.Step.Failed(app.getString(R.string.the_microphone_is_busy)), test.step.value)
        assertEquals(AudioManager.MODE_IN_CALL, am.mode)
    }

    private class Stage : LifecycleOwner {
        override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
    }

    @Test fun theHearingTestWaitsForItsHeadset() {
        val c = Core.get(app)
        val buds = Headset("AA:12:41", "Buds")
        val stage = Stage()
        try {
            c.monitor.showForTest(buds); main.idle()
            compose.setContent { CompositionLocalProvider(LocalLifecycleOwner provides stage) { AudwynTheme(false, AppTheme.LIGHT) { Column { HearingTestPage(c) {} } } } }
            compose.onNodeWithText(app.getString(R.string.start)).performClick(); compose.waitForIdle()
            assertTrue(c.hearingTest.value)
            c.monitor.showForTest(null); compose.waitForIdle()
            assertFalse(c.hearingTest.value)
            compose.onNodeWithText(app.getString(R.string.test_waits_for_headset)).assertIsDisplayed()
            compose.onNodeWithText(app.getString(R.string.i_hear_it)).assertIsNotEnabled()
            c.monitor.showForTest(buds); compose.waitForIdle()
            assertTrue(c.hearingTest.value)
            // Another app in front, or a dark screen.
            compose.runOnUiThread { stage.lifecycle.currentState = Lifecycle.State.CREATED }
            assertFalse(c.hearingTest.value)
            compose.runOnUiThread { stage.lifecycle.currentState = Lifecycle.State.RESUMED }
            assertTrue(c.hearingTest.value)
        } finally { c.monitor.showForTest(null); main.idle() }
    }

    @Test fun theResultStaysWithItsHeadset() {
        val c = Core.get(app)
        val before = c.store.state.value
        try {
            c.monitor.showForTest(Headset("AA:12:42", "Buds")); main.idle()
            compose.setContent { AudwynTheme(false, AppTheme.LIGHT) { Column { HearingTestPage(c) {} } } }
            compose.onNodeWithText(app.getString(R.string.start)).performClick(); compose.waitForIdle()
            val slider = androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsActions.SetProgress)
            repeat(16) {
                compose.onNode(slider).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(0.5f) }; compose.waitForIdle()
                compose.onNodeWithText(app.getString(R.string.i_hear_it)).performClick(); compose.waitForIdle()
            }
            // Another one took its place before the result was saved.
            c.monitor.showForTest(Headset("AA:12:43", "Other")); compose.waitForIdle()
            compose.onNodeWithText(app.getString(R.string.save_and_apply)).performClick(); compose.waitForIdle()
            assertTrue(c.store.state.value.devices["AA:12:42"]!!.hearing!!.isValid)
            assertNull(c.store.state.value.devices["AA:12:43"]?.hearing)
        } finally { c.monitor.showForTest(null); c.store.update { before }; main.idle() }
    }

    @Test fun aSoundCheckDoesNotComeBackByItself() {
        val c = Core.get(app)
        val stage = Stage()
        compose.setContent { CompositionLocalProvider(LocalLifecycleOwner provides stage) { AudwynTheme(false, AppTheme.LIGHT) { Column { SoundCheckCard(c) } } } }
        compose.onNodeWithText(app.getString(R.string.both)).performClick(); compose.waitForIdle()
        assertTrue(c.soundCheck.value)
        compose.onNodeWithText(app.getString(R.string.right)).performClick(); compose.waitForIdle()
        assertTrue(c.soundCheck.value)
        compose.runOnUiThread { stage.lifecycle.currentState = Lifecycle.State.CREATED }
        assertFalse(c.soundCheck.value)
        compose.runOnUiThread { stage.lifecycle.currentState = Lifecycle.State.RESUMED }; compose.waitForIdle()
        assertFalse(c.soundCheck.value)
    }

    @Test fun theMixIsTakenUpAgainAfterItWasLost() {
        val engine = EqEngine()
        val looper = shadowOf((EqEngine::class.java.getDeclaredField("thread").apply { isAccessible = true }.get(engine) as android.os.HandlerThread).looper)
        val sessions = EqEngine::class.java.getDeclaredField("sessions").apply { isAccessible = true }.get(engine) as Map<*, *>
        fun effect(id: Int) = sessions[id]!!.let { a -> a.javaClass.getDeclaredField("dp").apply { isAccessible = true }.get(a) as DynamicsProcessing }
        engine.resolver = { EqOutput(true, 0f, FloatArray(40), FloatArray(40)) }
        engine.open(0, null); engine.open(7, "a"); looper.idle()
        assertEquals(setOf<Any?>(0, 7), sessions.keys)
        val before = effect(0)
        // As after a crash of Android's audio service: every call on the old effects fails.
        effect(0).release(); effect(7).release()
        engine.refresh(); looper.idle()
        assertEquals(setOf<Any?>(0), sessions.keys)
        assertTrue(effect(0) !== before)
        engine.shutdown()
    }
}
