package dev.mainstein.audwyn

import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.service.quicksettings.Tile
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.mainstein.audwyn.bt.AirPodsParser
import dev.mainstein.audwyn.bt.BrandState
import dev.mainstein.audwyn.bt.Headset
import dev.mainstein.audwyn.bt.HeadsetMonitor
import dev.mainstein.audwyn.bt.MakerApps
import dev.mainstein.audwyn.bt.NoiseMode
import dev.mainstein.audwyn.bt.OppoBuds
import dev.mainstein.audwyn.data.AppState
import dev.mainstein.audwyn.data.Backup
import dev.mainstein.audwyn.data.DeviceProfile
import dev.mainstein.audwyn.service.NoiseTileService
import dev.mainstein.audwyn.ui.App
import dev.mainstein.audwyn.ui.AppTheme
import dev.mainstein.audwyn.ui.AudwynTheme
import dev.mainstein.audwyn.ui.MainActivity
import dev.mainstein.audwyn.ui.Tab
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The headset's controls belong to one app at a time: leaving them to the maker's app, and saying so when it has them. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w400dp-h3000dp-mdpi")
class SharingTest {
    @get:Rule val compose = createComposeRule()
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val main = shadowOf(android.os.Looper.getMainLooper())
    private val core = Core.get(app)
    private val key = "AA:12:02"
    private val all = listOf(NoiseMode.OFF, NoiseMode.TRANSPARENCY, NoiseMode.ANC)
    private val onePlus = Headset(key, "OnePlus Buds 3")
    private val sony = Headset(key, "WH-1000XM5", brand = BrandState(protocol = "Sony", noise = NoiseMode.ANC, noiseModes = all))

    /** The settings file stays from one test to the next. */
    @Before fun fresh() { core.store.update { AppState(onboarded = true, disclaimerAccepted = true, seenVersion = BuildConfig.VERSION_CODE) }; main.idle() }

    private fun install(pkg: String, label: String, enabled: Boolean = true) = shadowOf(app.packageManager).installPackage(
        PackageInfo().apply { packageName = pkg; applicationInfo = ApplicationInfo().also { it.packageName = pkg; it.name = label; it.nonLocalizedLabel = label; it.enabled = enabled } },
    )
    private fun set(p: DeviceProfile) = core.store.updateDevice(key) { p }
    private fun show(h: Headset?) { core.monitor.showForTest(h); main.idle() }
    private fun later(ms: Long) = main.idleFor(Duration.ofMillis(ms))
    private val held get() = core.monitor.headset.value?.link == HeadsetMonitor.HELD

    @Test fun aPhoneWithItsOwnEarbudSettingsShares() {
        assertFalse(core.shares(onePlus))
        install("com.oplus.melody", "Wireless Earphones")
        for (h in listOf(onePlus, Headset(key, "OPPO Enco X3"), Headset(key, "realme Buds Air 6"), Headset(key, "My buds", services = listOf(OppoBuds.UUID_VENDOR.toString()))))
            assertTrue(h.model, core.shares(h))
        // Only for the headsets those settings are for, and not for a TV of the same brand.
        for (h in listOf(sony, Headset(key, "Galaxy Buds3"), Headset(key, "OnePlus TV", headphones = false))) assertFalse(h.model, core.shares(h))
        // What the user chose counts first.
        assertFalse(core.shares(onePlus, DeviceProfile(shareLink = false)))
        assertTrue(core.shares(sony, DeviceProfile(shareLink = true)))
    }

    @Test fun switchedOffSettingsOfThePhoneDontCount() {
        install("com.oneplus.twspods", "OnePlus Buds", enabled = false)
        assertFalse(core.shares(onePlus))
        install("com.oneplus.twspods", "OnePlus Buds")
        assertTrue(core.shares(onePlus))
    }

    @Test fun choicesFromBeforeStayAndDefaultsFollowThePhone() {
        fun saved(share: String) = """{"format":"audwyn-settings","version":2,"state":{"devices":{"$key":{"name":"Buds"$share}}}}"""
        fun read(text: String) = Backup.restore(text, AppState())!!.devices.getValue(key).shareLink
        assertEquals(true, read(saved(""","shareLink":true""")))
        // Until 1.20.1 "off" was the default and never written.
        assertNull(read(saved("")))
        assertEquals(false, read(Backup.export(AppState(devices = mapOf(key to DeviceProfile(shareLink = false))))))
    }

    @Test fun theLinkIsLetGoWhileAudwynIsAway() {
        install("com.oplus.melody", "Wireless Earphones")
        core.foreground.value = false
        show(onePlus.copy(brand = BrandState(protocol = "HeyTap")))
        assertTrue("away: left to the phone at once", held)
        assertNull(core.monitor.headset.value!!.brand)
        core.foreground.value = true; main.idle()
        show(onePlus)
        assertFalse(held)
        core.foreground.value = false; main.idle()
        later(2_000); assertFalse("a glance at another app isn't leaving", held)
        later(3_000); assertTrue(held)
        // Switched off by hand, Audwyn keeps the controls.
        set(DeviceProfile(name = "Buds", shareLink = false)); main.idle()
        show(onePlus)
        later(6_000); assertFalse(held)
    }

    private fun device(h: Headset, profile: DeviceProfile? = null, body: () -> Unit) {
        if (profile != null) set(profile)
        shadowOf(app).grantPermissions(android.Manifest.permission.BLUETOOTH_CONNECT)
        assertTrue(core.monitor.hasPermission())
        core.foreground.value = true
        show(h)
        compose.setContent { AudwynTheme(false, AppTheme.LIGHT) { App(core, {}, Tab.DEVICE, null, null) } }
        compose.waitForIdle()
        body()
    }
    private fun text(id: Int, vararg a: Any) = app.getString(id, *a)
    private fun there(s: String) = compose.onAllNodes(hasText(s, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private val switch get() = compose.onNode(isToggleable() and hasContentDescription(text(R.string.share_with_the_headsets_own_app)))

    @Test fun everyHeadsetWithControlsHasTheSwitch() = device(sony) {
        assertTrue(there(text(R.string.share_off_hint)))
        switch.performClick(); compose.waitForIdle()
        assertEquals(true, core.store.state.value.devices[key]?.shareLink)
        assertTrue(there(text(R.string.share_on_hint)))
        switch.performClick(); compose.waitForIdle()
        assertEquals(false, core.store.state.value.devices[key]?.shareLink)
    }

    @Test fun theMakersAppIsNamed() {
        install("com.sony.songpal.mdr", "Sound Connect")
        assertEquals("Sound Connect", MakerApps.installed(app, sony.copy(services = listOf("956c7b26-d49a-4ba8-b03f-b17d393cb6e2")))!!.name)
        assertNull(MakerApps.installed(app, onePlus))
        device(sony.copy(services = listOf("956c7b26-d49a-4ba8-b03f-b17d393cb6e2"))) { assertTrue(there(text(R.string.maker_app_found, "Sound Connect"))) }
    }

    @Test fun aSwitchThatIsOnByItselfSaysWhy() {
        install("com.oplus.melody", "Wireless Earphones")
        device(onePlus.copy(brand = BrandState(protocol = "HeyTap", noise = NoiseMode.OFF, noiseModes = all))) {
            assertTrue(there(text(R.string.share_auto_hint)))
            switch.performClick(); compose.waitForIdle()
            assertEquals(false, core.store.state.value.devices[key]?.shareLink)
            // Android's name for them, for whoever looks for that in the settings.
            assertTrue(there(text(R.string.maker_app_found, "Wireless Earphones")))
        }
    }

    @Test fun withoutControlsThereIsNothingToShare() = device(Headset(key, "Some speaker", link = "No control protocol answered")) {
        assertFalse(there(text(R.string.share_with_the_headsets_own_app)))
        show(Headset(key, "AirPods Pro", brand = BrandState(left = 80, protocol = AirPodsParser.PROTOCOL))); compose.waitForIdle()
        assertFalse(there(text(R.string.share_with_the_headsets_own_app)))
    }

    @Test fun theScreenSaysWhenAnotherAppHasTheControls() = device(onePlus.copy(link = "No control protocol answered", busy = true)) {
        assertTrue(there(text(R.string.controls_busy)))
        assertFalse(there(text(R.string.controls_not_connected)))
        assertFalse("one reason is enough", there(text(R.string.not_available_for_this_model_yet)))
        assertTrue(there(text(R.string.share_with_the_headsets_own_app)))
        // Google's service still tells the battery and the mode, but doesn't switch it.
        show(onePlus.copy(link = "Google Fast Pair", busy = true, brand = BrandState(left = 50, protocol = "Google Fast Pair", noise = NoiseMode.ANC, noiseModes = all, noiseSettable = false)))
        compose.waitForIdle()
        assertTrue(there(text(R.string.controls_busy)))
        assertFalse(there(text(R.string.shown_from_the_headset_switch_it)))
        show(onePlus.copy(link = HeadsetMonitor.HELD)); compose.waitForIdle()
        assertTrue("back on screen it connects at once", there(text(R.string.connecting_controls)))
    }

    @Test fun theScreenSaysWhenTheHeadsetKeptItsMode() = device(sony) {
        assertFalse(there(text(R.string.noise_kept)))
        show(sony.copy(brand = sony.brand!!.copy(noiseKept = true))); compose.waitForIdle()
        assertTrue(there(text(R.string.noise_kept)))
    }

    @Test fun rulesSayThatTheyNeedAudwynOpen() {
        val profile = DeviceProfile(name = "Sony", shareLink = true, connectNoise = NoiseMode.ANC)
        set(profile); core.foreground.value = true; show(sony)
        compose.setContent { AudwynTheme(false, AppTheme.LIGHT) { App(core, {}, Tab.SOUND, null, null) } }
        compose.waitForIdle()
        compose.onNode(hasText(text(R.string.tone)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)).performClick(); compose.waitForIdle()
        assertTrue(there(text(R.string.noise_when_it_connects)))
        assertTrue(there(text(R.string.needs_audwyn_open)))
        set(profile.copy(connectNoise = null)); main.idle(); compose.waitForIdle()
        assertFalse(there(text(R.string.needs_audwyn_open)))
        set(profile.copy(shareLink = false)); main.idle(); compose.waitForIdle()
        assertFalse(there(text(R.string.needs_audwyn_open)))
    }

    @Test fun theNoiseTileOpensAudwynWhileTheControlsAreShared() {
        val service = Robolectric.setupService(NoiseTileService::class.java)
        show(sony); service.onStartListening()
        assertEquals(Tile.STATE_ACTIVE, service.qsTile.state)
        core.foreground.value = false
        set(DeviceProfile(name = "Sony", shareLink = true)); main.idle()
        assertTrue(held)
        service.onStartListening()
        assertEquals(Tile.STATE_INACTIVE, service.qsTile.state)
        assertEquals(text(R.string.open_audwyn), service.qsTile.subtitle)
        // The system's side of the tile, which starts what it is handed.
        val opened = ArrayList<android.app.PendingIntent>()
        val panel = Class.forName("android.service.quicksettings.IQSService")
        android.service.quicksettings.TileService::class.java.getDeclaredField("mService").apply { isAccessible = true }.set(
            service, java.lang.reflect.Proxy.newProxyInstance(panel.classLoader, arrayOf(panel)) { _, _, a -> a?.filterIsInstance<android.app.PendingIntent>()?.let(opened::addAll); null },
        )
        service.onClick()
        assertEquals(MainActivity::class.java.name, shadowOf(opened.single()).savedIntent.component?.className)
        show(null); service.onStartListening()
        assertEquals(Tile.STATE_UNAVAILABLE, service.qsTile.state)
    }
}
