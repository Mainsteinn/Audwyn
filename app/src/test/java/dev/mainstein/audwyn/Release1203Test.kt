package dev.mainstein.audwyn

import android.bluetooth.BluetoothAdapter
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.mainstein.audwyn.audio.EqCurve
import dev.mainstein.audwyn.audio.EqFilter
import dev.mainstein.audwyn.audio.FilterType
import dev.mainstein.audwyn.bt.BrandState
import dev.mainstein.audwyn.bt.GattLink
import dev.mainstein.audwyn.bt.Headset
import dev.mainstein.audwyn.bt.LinkLog
import dev.mainstein.audwyn.data.DeviceProfile
import dev.mainstein.audwyn.data.PresetKind
import dev.mainstein.audwyn.data.PresetRef
import dev.mainstein.audwyn.ui.App
import dev.mainstein.audwyn.ui.AppTheme
import dev.mainstein.audwyn.ui.AudwynTheme
import dev.mainstein.audwyn.ui.Tab
import dev.mainstein.audwyn.ui.UndoBar
import dev.mainstein.audwyn.ui.UndoState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** What the seventh look at the app found; the battery after a lost link is in [PhoneTest]. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w400dp-h3000dp-mdpi")
class Release1203Test {
    @get:Rule val compose = createComposeRule()
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val main = shadowOf(android.os.Looper.getMainLooper())
    private val core = Core.get(app)
    private val mine = EqCurve(0f, listOf(EqFilter(FilterType.PEAK, 1000f, 2f, 1f), EqFilter(FilterType.PEAK, 3000f, -4f, 1f)))

    private fun sound(devices: Map<String, DeviceProfile>, connected: Headset?, body: () -> Unit) {
        val before = core.store.state.value
        try {
            core.store.update { it.copy(onboarded = true, disclaimerAccepted = true, basic = false, seenVersion = BuildConfig.VERSION_CODE, devices = devices) }
            core.monitor.showForTest(connected); main.idle()
            compose.setContent { AudwynTheme(false, AppTheme.LIGHT) { App(core, {}, Tab.SOUND, null, null) } }
            body()
        } finally { core.monitor.showForTest(null); core.store.update { before }; main.idle() }
    }
    private fun buttons(id: Int) = compose.onAllNodes(hasText(app.getString(id)) and hasClickAction())

    // Reading and searching the presets happens in the background.
    private fun settle(done: () -> Boolean) { repeat(1500) { main.idle(); compose.waitForIdle(); if (done()) return; Thread.sleep(20) }; error("Nothing came") }

    @Test fun aModelGoesToTheHeadsetItWasLookedUpFor() {
        core.loadDb(); settle { core.db.value != null }
        sound(mapOf("AA:12:71" to DeviceProfile(name = "WF-1000XM5"), "AA:12:72" to DeviceProfile(name = "Other")), null) {
            compose.onNodeWithText("WF-1000XM5").performClick(); compose.waitForIdle()
            compose.onNodeWithText(app.getString(R.string.not_matched_choose_yours)).performClick(); compose.waitForIdle()
            settle { compose.onAllNodes(hasText("Sony WF-1000XM5", substring = true)).fetchSemanticsNodes().isNotEmpty() }
            // Another one connects while the list is open.
            core.monitor.showForTest(Headset("AA:12:72", "Other")); main.idle(); compose.waitForIdle()
            compose.onAllNodes(hasText("Sony WF-1000XM5", substring = true) and hasClickAction())[0].performClick(); compose.waitForIdle()
            assertNull(core.store.state.value.devices["AA:12:72"]!!.model)
            assertTrue(core.store.state.value.devices["AA:12:71"]!!.model!!.contains("WF-1000XM5"))
        }
    }

    @Test fun theMessageUndoesWhatItNames() = sound(mapOf("AA:12:73" to DeviceProfile(name = "Buds", preset = PresetRef(PresetKind.CUSTOM), custom = mine)), Headset("AA:12:73", "Buds")) {
        val curve = { core.store.state.value.devices["AA:12:73"]!!.custom }
        compose.onNode(hasText(app.getString(R.string.advanced)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)).performClick(); compose.waitForIdle()
        buttons(R.string.clear)[0].performClick(); compose.waitForIdle()
        assertEquals(EqCurve.FLAT, curve())
        // A new filter before the message is gone.
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(app.getString(R.string.add_filter)))).performClick(); compose.waitForIdle()
        assertEquals(1, curve().filters.size)
        buttons(R.string.undo)[1].performClick(); compose.waitForIdle()
        assertEquals(mine, curve())
    }

    @Test fun undoIsDoneOnce() {
        val bar = UndoState(); var undone = 0
        compose.setContent { AudwynTheme(false, AppTheme.LIGHT) { UndoBar(bar) } }
        compose.runOnUiThread { bar.show("Gone") { undone++ } }; compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        // The second tap lands while the message fades out.
        repeat(2) { compose.onNodeWithText(app.getString(R.string.undo)).performClick(); compose.mainClock.advanceTimeByFrame(); compose.mainClock.advanceTimeByFrame() }
        assertEquals(1, undone)
    }

    @Test fun aNewLeConnectionStartsWithShortMessages() {
        val device = BluetoothAdapter.getDefaultAdapter().getRemoteDevice("AA:BB:CC:DD:EE:FE")
        val link = GattLink(app, device, emptyList(), {}, {}, LinkLog())
        val mtu = GattLink::class.java.getDeclaredField("mtu").apply { isAccessible = true }
        mtu.setInt(link, 247)
        GattLink::class.java.getDeclaredMethod("connect").apply { isAccessible = true }.invoke(link)
        assertEquals(23, mtu.getInt(link))
        link.close()
    }

    @Test fun theReportSaysWhatBecameOfTheControls() {
        val h = Headset("A", "Buds", link = "HeyTap", brand = BrandState(protocol = "HeyTap"))
        assertEquals("HeyTap", h.control)
        assertEquals("HeyTap: connection lost", h.copy(link = "HeyTap: connection lost").control)
        assertEquals("HeyTap · Bluetooth LE: reconnecting…", h.copy(link = "Bluetooth LE: reconnecting…").control)
        assertEquals("Trying HeyTap…", h.copy(link = "Trying HeyTap…", brand = null).control)
        assertNull(Headset("A", "Buds").control)
    }
}
