package dev.mainstein.audwyn

import android.Manifest
import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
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
import org.junit.Assert.assertEquals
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
        // A week of listening for the Tools and listening-time screenshots, with real-looking app names.
        val pm = Shadows.shadowOf(app.packageManager)
        listOf("com.spotify.music" to "Spotify", "com.apple.android.music" to "Apple Music").forEach { (pkg, label) ->
            pm.installPackage(android.content.pm.PackageInfo().apply {
                packageName = pkg
                applicationInfo = android.content.pm.ApplicationInfo().apply { packageName = pkg; nonLocalizedLabel = label }
            })
        }
        core.store.update { it.copy(listeningTime = true) }
        core.listening.clear()
        val now = System.currentTimeMillis()
        listOf(38, 62, 45, 80, 55, 92, 70).forEachIndexed { i, m ->
            val t = now - (6 - i) * 86_400_000L
            core.listening.add("com.spotify.music", address, m * 60L, t)
            core.listening.add("com.apple.android.music", address, m * 25L, t)
            core.listening.add(dev.mainstein.audwyn.data.ListeningMath.OTHER, "wired:jack", m * 12L, t)
        }
        core.batteryHistory.forget(address)
        val sec = now / 1000
        listOf(100, 96, 91, 85, 80, 77).forEachIndexed { i, l -> core.batteryHistory.record(address, l, sec - (5 - i) * 1800L) }
        Thread.sleep(300) // let the preset database finish loading
    }

    private fun shot(tab: Tab, name: String, scrollTo: String? = null, tool: dev.mainstein.audwyn.ui.Tool? = null, page: dev.mainstein.audwyn.ui.SettingsPage? = null, mode: Int = 0, tap: String? = null) {
        compose.setContent { AudwynTheme(mode = mode) { App(core, {}, tab, tool, page) } }
        compose.waitForIdle()
        scrollTo?.let { compose.onNodeWithText(it).performScrollTo(); compose.waitForIdle() }
        tap?.let { compose.onNodeWithText(it).performClick(); compose.waitForIdle() }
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
    @Test fun equalizer() = shot(Tab.SOUND, "equalizer")
    @Test fun equalizerBands() = shot(Tab.SOUND, "equalizer-bands", scrollTo = "16k")
    @Test fun hearing() = shot(Tab.TOOLS, "hearing", tool = dev.mainstein.audwyn.ui.Tool.HEARING)
    @Test fun tools() = shot(Tab.TOOLS, "tools")
    @Test fun listening() = shot(Tab.TOOLS, "listening", tool = dev.mainstein.audwyn.ui.Tool.LISTENING)
    @Test fun appearance() = shot(Tab.SETTINGS, "settings-appearance", page = dev.mainstein.audwyn.ui.SettingsPage.APPEARANCE)

    @Config(qualifiers = "w400dp-h860dp-night-xxhdpi")
    @Test fun toolsDark() = shot(Tab.TOOLS, "tools-dark")
    @Test fun settings() = shot(Tab.SETTINGS, "settings")

    @Config(qualifiers = "+tr")
    @Test fun deviceTurkish() = shot(Tab.DEVICE, "device-tr")

    @Config(qualifiers = "+tr")
    @Test fun equalizerTurkish() = shot(Tab.SOUND, "equalizer-tr")

    @Config(qualifiers = "+tr")
    @Test fun hearingTurkish() = shot(Tab.TOOLS, "hearing-tr", tool = dev.mainstein.audwyn.ui.Tool.HEARING)

    @Config(qualifiers = "+tr")
    @Test fun toolsTurkish() = shot(Tab.TOOLS, "tools-tr")

    @Config(qualifiers = "+tr")
    @Test fun oledTurkish() = shot(Tab.DEVICE, "device-oled-tr", mode = oled)

    @Test fun playback() = shot(Tab.SETTINGS, "settings-playback", page = dev.mainstein.audwyn.ui.SettingsPage.PLAYBACK)

    /** The Tone section, with the night mode, limiter, tilt and connect settings. */
    @Test fun tone() {
        core.store.updateDevice("00:11:22:33:44:55") { it.copy(nightMode = true, tilt = 0.5f, connectNoise = NoiseMode.ANC) }
        compose.setContent { AudwynTheme { App(core, {}, Tab.SOUND) } }
        compose.onNodeWithText("Tone").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("Night mode").performScrollTo()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/tone.png")
        compose.onNodeWithText("Noise control when it connects").performScrollTo()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/tone-connect.png")
        core.store.updateDevice("00:11:22:33:44:55") { it.copy(nightMode = false, tilt = 0f, connectNoise = null) }
    }

    @Test fun eqHelp() {
        compose.setContent { AudwynTheme { App(core, {}, Tab.SOUND) } }
        compose.onNodeWithText("EQ not working?").performScrollTo().performClick()
        compose.waitForIdle()
        com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/eq-help.png")
    }

    /** AirPods whose controls answer, and ones on a phone that isn't known to open them. */
    private fun airPods(name: String, tap: String? = null, change: (Headset) -> Headset = { it }) {
        val sony = core.monitor.headset.value
        val key = "00:11:22:33:44:57"
        core.monitor.showForTest(change(FakeAirPods.shown(key)))
        shot(Tab.DEVICE, name, tap = tap)
        core.monitor.showForTest(sony); compose.waitForIdle(); core.reset(key)
    }

    @Config(qualifiers = "+h1700dp") @Test fun airPodsControls() = airPods("device-airpods-controls")
    @Config(qualifiers = "+tr-h1700dp") @Test fun airPodsControlsTurkish() = airPods("device-airpods-controls-tr")
    /** Four modes two by two, and the settings that are folded away. */
    @Config(qualifiers = "+de-w320dp-h2600dp") @Test fun airPodsNarrow() = airPods("device-airpods-narrow", tap = "Weitere Einstellungen")
    @Config(qualifiers = "+tr-h1700dp-night") @Test fun airPodsUntried() = airPods("device-airpods-untried") {
        it.copy(link = dev.mainstein.audwyn.bt.HeadsetMonitor.APPLE_UNTRIED, brand = BrandState(left = 80, right = 70, case = 40, protocol = dev.mainstein.audwyn.bt.AirPodsParser.PROTOCOL, noiseSettable = false, model = "AirPods Pro 3"))
    }

    /** AirPods without the scan permission get the offer; other headsets never do. */
    @Test fun airPodsOffer() {
        val sony = core.monitor.headset.value
        core.monitor.showForTest(Headset("00:11:22:33:44:56", "AirPods Pro", battery = 70))
        shot(Tab.DEVICE, "device-airpods")
        compose.onNodeWithText("AirPods and Beats battery").assertExists()
        core.monitor.showForTest(sony)
        compose.waitForIdle()
        compose.onNodeWithText("AirPods and Beats battery").assertDoesNotExist()
        core.reset("00:11:22:33:44:56")
    }

    @Config(qualifiers = "+de")
    @Test fun equalizerGerman() = shot(Tab.SOUND, "equalizer-de")

    @Config(qualifiers = "+fr")
    @Test fun settingsFrench() = shot(Tab.SETTINGS, "settings-fr")

    @Config(qualifiers = "w960dp-h600dp-land-xhdpi")
    @Test fun deviceTablet() = shot(Tab.DEVICE, "device-tablet")

    @Config(qualifiers = "w400dp-h860dp-night-xxhdpi")
    @Test fun deviceDark() = shot(Tab.DEVICE, "device-dark")

    private val oled = dev.mainstein.audwyn.ui.AppTheme.OLED
    @Test fun deviceOled() = shot(Tab.DEVICE, "device-oled", mode = oled)
    @Test fun equalizerOled() = shot(Tab.SOUND, "equalizer-oled", mode = oled)
    @Test fun toolsOled() = shot(Tab.TOOLS, "tools-oled", mode = oled)
    @Test fun listeningOled() = shot(Tab.TOOLS, "listening-oled", tool = dev.mainstein.audwyn.ui.Tool.LISTENING, mode = oled)
    @Test fun settingsOled() = shot(Tab.SETTINGS, "settings-oled", mode = oled)
    @Test fun appearanceOled() {
        core.store.update { it.copy(theme = oled) }
        shot(Tab.SETTINGS, "appearance-oled", page = dev.mainstein.audwyn.ui.SettingsPage.APPEARANCE, mode = oled)
        core.store.update { it.copy(theme = 0) }
    }

    /** A USB-C DAC plugged in while the headset stays connected: the sound cards show the DAC, the hardware cards the headset. */
    @Test fun deviceWithWiredOutput() {
        val dac = org.robolectric.shadows.AudioDeviceInfoBuilder.newBuilder().setType(android.media.AudioDeviceInfo.TYPE_USB_HEADSET).build()
        // The app state lives across test classes, so this is the audio manager it really listens to, not this test's own.
        val audio = Shadows.shadowOf(core.wired.javaClass.getDeclaredField("am").apply { isAccessible = true }.get(core.wired) as android.media.AudioManager)
        val music = android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA).build()
        audio.setAudioDevicesForAttributes(music, com.google.common.collect.ImmutableList.of(dac))
        audio.addOutputDevice(dac, true)
        compose.waitUntil(5000) { Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); core.target.value?.wired == true }
        val target = core.target.value!!
        val before = core.store.state.value.devices.getValue("00:11:22:33:44:55")
        core.store.updateDevice(target.key) { it.copy(name = target.name, model = "Test DAC model", hearingCorrection = false, eqEnabled = false) }
        shot(Tab.DEVICE, "device-wired-output")
        compose.onNodeWithText("WF-1000XM5").assertExists()
        compose.onNodeWithText("80%").assertExists()
        compose.onNodeWithText(dev.mainstein.audwyn.ui.Labels.of(target.name) + " · Off").performScrollTo()
        compose.onNodeWithText("Test DAC model").performScrollTo()
        // The switch acts on the output that plays, not on the headset.
        compose.onNodeWithText("Flat").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(PresetKind.FLAT, core.store.state.value.devices.getValue(target.key).preset.kind)
        assertEquals(before, core.store.state.value.devices.getValue("00:11:22:33:44:55"))
        // Unplugged: the same cards go back to the headset.
        audio.setAudioDevicesForAttributes(music, com.google.common.collect.ImmutableList.of())
        audio.removeOutputDevice(dac, true)
        compose.waitUntil(5000) { Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); core.target.value?.wired == false }
        compose.onNodeWithText("Test DAC model").assertDoesNotExist()
        core.reset(target.key)
    }

    private val sony = "00:11:22:33:44:55"

    /** The basic view leaves the everyday controls and says when a hidden setting shapes the sound. */
    private fun basicSound(name: String) {
        core.store.update { it.copy(basic = true) }
        shot(Tab.SOUND, name, mode = oled)
    }
    private fun leaveBasic() = core.store.update { it.copy(basic = false) }

    @Test fun basicView() {
        basicSound("basic-sound")
        listOf("Tone", "Limiter", "Tilt", "Advanced").forEach { compose.onNodeWithText(it).assertDoesNotExist() }
        compose.onNodeWithText("Show").assertDoesNotExist()
        // Strength on a flat curve and a limiter that night mode needs anyway change nothing; the limiter alone does.
        fun change(f: (dev.mainstein.audwyn.data.DeviceProfile) -> dev.mainstein.audwyn.data.DeviceProfile) { core.store.updateDevice(sony, f); compose.waitForIdle() }
        val before = core.store.state.value.devices.getValue(sony)
        change { it.copy(preset = PresetRef(PresetKind.FLAT, ""), strength = 0.5f) }
        compose.onNodeWithText("Show").assertDoesNotExist()
        change { before.copy(limiter = false, nightMode = true) }
        compose.onNodeWithText("Show").assertDoesNotExist()
        change { before.copy(limiter = false) }
        compose.onNodeWithText("Show").assertExists()
        change { before.copy(tilt = 0.5f) }
        compose.onNodeWithText("Night mode").performScrollTo()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/basic-sound-2.png")
        compose.onNodeWithText("Show").performScrollTo().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals(false, core.store.state.value.basic)
        assertEquals(0.5f, core.store.state.value.devices.getValue(sony).tilt)
        compose.onNodeWithText("Tone").assertExists()
        core.store.updateDevice(sony) { it.copy(tilt = 0f) }
    }

    @Test fun basicTools() {
        core.store.update { it.copy(basic = true) }
        shot(Tab.TOOLS, "basic-tools", mode = oled)
        compose.onNodeWithText("Sound check").assertDoesNotExist()
        compose.onNodeWithText("Headset report").assertDoesNotExist()
        leaveBasic()
        compose.waitForIdle()
        compose.onNodeWithText("Sound check").assertExists()
    }

    @Config(qualifiers = "+tr")
    @Test fun basicSettingsTurkish() { core.store.update { it.copy(basic = true) }; shot(Tab.SETTINGS, "basic-settings-tr", mode = oled); leaveBasic() }

    @Config(qualifiers = "+tr")
    @Test fun basicSoundTurkish() { basicSound("basic-sound-tr"); leaveBasic() }

    @Test fun viewQuestion() {
        core.store.update { it.copy(askView = true) }
        compose.setContent { AudwynTheme(mode = oled) { App(core, {}, Tab.DEVICE) } }
        compose.waitForIdle()
        com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/notice-view.png")
        compose.onNodeWithText("Continue").performClick()
        compose.waitForIdle()
        assertEquals(true to false, core.store.state.value.let { it.basic to it.askView })
        leaveBasic()
    }

    @Test fun sleepTimer() {
        shot(Tab.TOOLS, "sleep-idle", tool = dev.mainstein.audwyn.ui.Tool.SLEEP, mode = oled)
        compose.runOnUiThread { core.sleepTimer.start(30) }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/sleep-running.png")
        compose.runOnUiThread { core.sleepTimer.cancel() }
    }

    @Test fun toolsWithTimer() {
        core.sleepTimer.start(30)
        shot(Tab.TOOLS, "tools-timer", mode = oled)
        compose.runOnUiThread { core.sleepTimer.cancel() }
    }

    @Test fun nightByTheClock() {
        core.store.updateDevice(sony) { it.copy(nightMode = true, nightAtNight = true) }
        compose.setContent { AudwynTheme(mode = oled) { App(core, {}, Tab.SOUND) } }
        compose.onNodeWithText("Tone").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("Limiter").performScrollTo()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/tone-night-auto.png")
        core.store.updateDevice(sony) { it.copy(nightMode = false, nightAtNight = false) }
    }

    @Test fun earFilters() {
        val before = core.store.state.value.devices.getValue(sony)
        val c = before.custom
        core.store.updateDevice(sony) {
            it.copy(preset = PresetRef(PresetKind.CUSTOM, ""), custom = c.copy(filters = c.filters.mapIndexed { i, f ->
                if (i < 2) f.copy(gain = if (i == 0) 6f else -5f, channel = if (i == 0) dev.mainstein.audwyn.audio.FilterChannel.LEFT else dev.mainstein.audwyn.audio.FilterChannel.RIGHT) else f
            }))
        }
        compose.setContent { AudwynTheme(mode = oled) { App(core, {}, Tab.SOUND) } }
        compose.waitForIdle()
        compose.onNodeWithText("Advanced").performScrollTo().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/ear-filters.png")
        core.store.updateDevice(sony) { before }
    }

    /** The form alone: a text field inside a Material dialog never comes to rest in Robolectric. */
    @Test fun nickname() {
        var saved = 0
        compose.setContent { AudwynTheme(mode = oled) { androidx.compose.material3.Surface { dev.mainstein.audwyn.ui.NicknameForm("Gym", {}, "WF-1000XM5") { saved++ } } } }
        compose.onNodeWithText("Gym").performImeAction()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/nickname.png")
        assertEquals(1, saved)
    }

    // Tools pages after their redesign.
    private fun part(name: String, mode: Int = oled, content: @androidx.compose.runtime.Composable () -> Unit) {
        compose.setContent { AudwynTheme(mode = mode) { dev.mainstein.audwyn.ui.Screen { content() } } }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    @Test fun micPage() = shot(Tab.TOOLS, "page-mic", tool = dev.mainstein.audwyn.ui.Tool.MIC, mode = oled)
    @Test fun batteryPage() = shot(Tab.TOOLS, "page-battery", tool = dev.mainstein.audwyn.ui.Tool.BATTERY, mode = oled)
    @Test fun findPage() = shot(Tab.TOOLS, "page-find", tool = dev.mainstein.audwyn.ui.Tool.FIND, mode = oled)
    @Test fun reportPage() = shot(Tab.TOOLS, "page-report", tool = dev.mainstein.audwyn.ui.Tool.REPORT, mode = oled)
    @Test fun backupPage() = shot(Tab.TOOLS, "page-backup", tool = dev.mainstein.audwyn.ui.Tool.BACKUP, mode = oled)
    @Test fun micPageLight() = shot(Tab.TOOLS, "page-mic-light", tool = dev.mainstein.audwyn.ui.Tool.MIC, mode = dev.mainstein.audwyn.ui.AppTheme.LIGHT)
    @Config(qualifiers = "+de")
    @Test fun soundCheckGerman() = shot(Tab.TOOLS, "page-sound-de", tool = dev.mainstein.audwyn.ui.Tool.SOUND_CHECK, mode = dev.mainstein.audwyn.ui.AppTheme.LIGHT)
    @Config(qualifiers = "+tr")
    @Test fun batteryTurkish() = shot(Tab.TOOLS, "page-battery-tr", tool = dev.mainstein.audwyn.ui.Tool.BATTERY, mode = dev.mainstein.audwyn.ui.AppTheme.DARK)
    @Config(qualifiers = "+fr")
    @Test fun listeningFrench() = shot(Tab.TOOLS, "page-listening-fr", tool = dev.mainstein.audwyn.ui.Tool.LISTENING)
    @Config(qualifiers = "+tr")
    @Test fun backupTurkish() = shot(Tab.TOOLS, "page-backup-tr", tool = dev.mainstein.audwyn.ui.Tool.BACKUP)

    @Test fun liveStages() = part("live-stages") {
        dev.mainstein.audwyn.ui.Check.entries.forEach { c -> dev.mainstein.audwyn.ui.Card { dev.mainstein.audwyn.ui.SoundStage(c, 0.6f, "1.3 kHz") } }
    }

    @Test fun liveMeters() {
        val levels = List(20) { i -> 0.08f + 0.5f * kotlin.math.abs(kotlin.math.sin(i * 0.9f)) }
        part("live-meters", dev.mainstein.audwyn.ui.AppTheme.DARK) {
            dev.mainstein.audwyn.ui.Card { dev.mainstein.audwyn.ui.MicMeter(dev.mainstein.audwyn.audio.MicTest.Step.Recording(0.4f, 3), levels) }
            dev.mainstein.audwyn.ui.Card { dev.mainstein.audwyn.ui.MicMeter(dev.mainstein.audwyn.audio.MicTest.Step.Done(-9), levels) }
            dev.mainstein.audwyn.ui.Card { dev.mainstein.audwyn.ui.MicMeter(dev.mainstein.audwyn.audio.MicTest.Step.Done(-52), levels.map { it / 20 }) }
        }
        compose.onNodeWithText("-9 dBFS").assertExists()
        compose.onNodeWithText("-52 dBFS").assertExists()
    }

    @Test fun liveSonar() = part("live-sonar") { dev.mainstein.audwyn.ui.Sonar(true); dev.mainstein.audwyn.ui.Sonar(false) }

    /** Into a tool and back with the system's back button; then back belongs to the system again. */
    @Test fun backLeavesTheTool() {
        var back: androidx.activity.OnBackPressedDispatcher? = null
        compose.setContent {
            back = androidx.activity.compose.LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            AudwynTheme { App(core, {}, Tab.TOOLS) }
        }
        assertEquals(false, back!!.hasEnabledCallbacks())
        compose.onNodeWithText("Sleep timer").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("When the time is up").assertExists()
        assertEquals(true, back!!.hasEnabledCallbacks())
        // Half way out, the leaving page no longer answers.
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { back!!.onBackPressed() }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(64)
        compose.waitForIdle()
        assertEquals(false, back!!.hasEnabledCallbacks())
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNodeWithText("When the time is up").assertDoesNotExist()
        compose.onNodeWithText("Listening time").assertExists()
    }

    @Test fun hearingTestSteps() {
        shot(Tab.TOOLS, "page-hearing", tool = dev.mainstein.audwyn.ui.Tool.HEARING, mode = oled)
        compose.onNodeWithText("Start").performScrollTo().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("250 Hz").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/hearing-running.png")
        compose.onNodeWithText("Cancel").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals(false, core.hearingTest.value)
    }

    @Test fun sweepStartsAndStops() {
        shot(Tab.TOOLS, "page-sound", tool = dev.mainstein.audwyn.ui.Tool.SOUND_CHECK, mode = oled)
        compose.onNodeWithText("Sweep").performClick()
        compose.waitForIdle()
        assertEquals(true, core.soundCheck.value)
        compose.onNodeWithText("Cut 3 dB here").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/sweep-running.png")
        compose.onNodeWithText("Stop").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Cut 3 dB here").assertDoesNotExist()
        assertEquals(false, core.soundCheck.value)
    }
}
