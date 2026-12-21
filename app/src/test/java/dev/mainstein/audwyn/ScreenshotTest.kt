package dev.mainstein.audwyn

import android.Manifest
import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import dev.mainstein.audwyn.bt.BrandState
import dev.mainstein.audwyn.bt.CodecInfo
import dev.mainstein.audwyn.bt.Headset
import dev.mainstein.audwyn.bt.NoiseMode
import dev.mainstein.audwyn.data.AutoEqDb
import dev.mainstein.audwyn.data.HearingProfile
import dev.mainstein.audwyn.data.PresetKind
import dev.mainstein.audwyn.data.PresetRef
import dev.mainstein.audwyn.ui.App
import dev.mainstein.audwyn.ui.Tab
import dev.mainstein.audwyn.ui.AudwynTheme
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w400dp-h860dp-xxhdpi")
class ScreenshotTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var core: Core

    @Before fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        core = Core.get(app)
        val db = AutoEqDb.get(app)
        val model = db.match("WF-1000XM5")!!
        val address = "00:11:22:33:44:55"
        core.store.update { s ->
            s.copy(onboarded = true, disclaimerAccepted = true, seenVersion = BuildConfig.VERSION_CODE, hearing = HearingProfile(listOf(250f, 500f, 1000f, 2000f, 3000f, 4000f, 6000f, 8000f),
                listOf(2f, 0f, 0f, 3f, 5f, 8f, 12f, 16f), listOf(0f, 1f, 1f, 2f, 6f, 10f, 14f, 20f), 1766000000000))
        }
        core.store.updateDevice(address) {
            it.copy(name = "WF-1000XM5", model = model.name, preset = PresetRef(PresetKind.AUTOEQ, model.name), custom = model.curve, hearingCorrection = true)
        }
        core.monitor.showForTest(
            Headset(
                address, "WF-1000XM5", codec = CodecInfo(4, 0x2, 0x2, 1001),
                brand = BrandState(left = 80, right = 75, case = 44, caseCharging = true, noise = NoiseMode.ANC,
                    noiseModes = listOf(NoiseMode.OFF, NoiseMode.TRANSPARENCY, NoiseMode.ANC)),
            ),
        )
        Thread.sleep(300) // let the preset database finish loading
    }

    private fun shot(tab: Tab, name: String, scrollTo: String? = null) {
        compose.setContent { AudwynTheme { App(core, {}, tab) } }
        compose.waitForIdle()
        scrollTo?.let { compose.onNodeWithText(it).performScrollTo(); compose.waitForIdle() }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    /** The notices are dialogs in their own window, so the whole screen is captured. */
    private fun notice(name: String, change: (dev.mainstein.audwyn.data.AppState) -> dev.mainstein.audwyn.data.AppState) {
        core.store.update(change)
        compose.setContent { AudwynTheme { App(core, {}, Tab.DEVICE) } }
        compose.waitForIdle()
        com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/$name.png")
    }

    @Test fun disclaimer() = notice("notice-disclaimer") { it.copy(disclaimerAccepted = false) }
    @Test fun changes() = notice("notice-changes") { it.copy(seenVersion = 11300) }
    @Test fun tour() {
        compose.setContent { AudwynTheme { dev.mainstein.audwyn.ui.FeatureDialog(dev.mainstein.audwyn.data.WhatsNew.tour) {} } }
        compose.waitForIdle()
        com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/notice-tour.png")
    }

    @Test fun device() = shot(Tab.DEVICE, "device")
    @Test fun equalizer() = shot(Tab.EQ, "equalizer")
    @Test fun equalizerBands() = shot(Tab.EQ, "equalizer-bands", scrollTo = "16k")
    @Test fun hearing() = shot(Tab.HEARING, "hearing")
    @Test fun settings() = shot(Tab.SETTINGS, "settings")

    @Config(qualifiers = "+tr")
    @Test fun deviceTurkish() = shot(Tab.DEVICE, "device-tr")

    @Config(qualifiers = "+de")
    @Test fun equalizerGerman() = shot(Tab.EQ, "equalizer-de")

    @Config(qualifiers = "+fr")
    @Test fun settingsFrench() = shot(Tab.SETTINGS, "settings-fr")

    @Config(qualifiers = "w960dp-h600dp-land-xhdpi")
    @Test fun deviceTablet() = shot(Tab.DEVICE, "device-tablet")

    @Config(qualifiers = "w400dp-h860dp-night-xxhdpi")
    @Test fun deviceDark() = shot(Tab.DEVICE, "device-dark")
}
