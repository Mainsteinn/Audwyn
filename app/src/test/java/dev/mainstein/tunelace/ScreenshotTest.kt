package dev.mainstein.tunelace

import android.Manifest
import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import dev.mainstein.tunelace.bt.BrandState
import dev.mainstein.tunelace.bt.CodecInfo
import dev.mainstein.tunelace.bt.Headset
import dev.mainstein.tunelace.bt.NoiseMode
import dev.mainstein.tunelace.data.AutoEqDb
import dev.mainstein.tunelace.data.HearingProfile
import dev.mainstein.tunelace.data.PresetKind
import dev.mainstein.tunelace.data.PresetRef
import dev.mainstein.tunelace.ui.App
import dev.mainstein.tunelace.ui.Tab
import dev.mainstein.tunelace.ui.TunelaceTheme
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
            s.copy(onboarded = true, hearing = HearingProfile(listOf(250f, 500f, 1000f, 2000f, 3000f, 4000f, 6000f, 8000f),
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
        compose.setContent { TunelaceTheme { App(core, {}, tab) } }
        compose.waitForIdle()
        scrollTo?.let { compose.onNodeWithText(it).performScrollTo(); compose.waitForIdle() }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    @Test fun device() = shot(Tab.DEVICE, "device")
    @Test fun equalizer() = shot(Tab.EQ, "equalizer")
    @Test fun equalizerBands() = shot(Tab.EQ, "equalizer-bands", scrollTo = "Bass, treble and balance")
    @Test fun hearing() = shot(Tab.HEARING, "hearing")
    @Test fun settings() = shot(Tab.SETTINGS, "settings")

    @Config(qualifiers = "w960dp-h600dp-land-xhdpi")
    @Test fun deviceTablet() = shot(Tab.DEVICE, "device-tablet")

    @Config(qualifiers = "w400dp-h860dp-night-xxhdpi")
    @Test fun deviceDark() = shot(Tab.DEVICE, "device-dark")
}
