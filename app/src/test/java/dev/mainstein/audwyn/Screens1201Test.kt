package dev.mainstein.audwyn

import android.content.ClipData
import android.content.ClipboardManager
import android.media.AudioManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.mainstein.audwyn.audio.EqCurve
import dev.mainstein.audwyn.audio.EqFilter
import dev.mainstein.audwyn.audio.FilterType
import dev.mainstein.audwyn.audio.GraphicEq
import dev.mainstein.audwyn.bt.BrandState
import dev.mainstein.audwyn.bt.ControlLink
import dev.mainstein.audwyn.bt.Headset
import dev.mainstein.audwyn.bt.HeadsetMonitor
import dev.mainstein.audwyn.bt.NoiseMode
import dev.mainstein.audwyn.data.AutoEqEntry
import dev.mainstein.audwyn.data.DeviceProfile
import dev.mainstein.audwyn.data.Form
import dev.mainstein.audwyn.data.PresetKind
import dev.mainstein.audwyn.data.PresetRef
import dev.mainstein.audwyn.ui.App
import dev.mainstein.audwyn.ui.AppTheme
import dev.mainstein.audwyn.ui.AudwynTheme
import dev.mainstein.audwyn.ui.BandsCard
import dev.mainstein.audwyn.ui.Tab
import dev.mainstein.audwyn.ui.noiseChoices
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** What the sixth look at 1.20.1 found outside the headset protocols. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w400dp-h3000dp-mdpi")
class Screens1201Test {
    @get:Rule val compose = createComposeRule()
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val main = shadowOf(android.os.Looper.getMainLooper())
    private val core = Core.get(app)
    private val key = "AA:12:51"
    private val mine = EqCurve(0f, listOf(EqFilter(FilterType.PEAK, 1000f, 2f, 1f)))
    private val profile get() = core.store.state.value.devices[key]!!

    /** The Sound tab for a connected headset with [profile]; everything is put back afterwards. */
    private fun sound(profile: DeviceProfile, body: () -> Unit) {
        val before = core.store.state.value
        try {
            core.store.update { it.copy(onboarded = true, disclaimerAccepted = true, basic = false, seenVersion = BuildConfig.VERSION_CODE, perAppEq = true, devices = mapOf(key to profile)) }
            core.monitor.showForTest(Headset(key, "Buds")); main.idle()
            compose.setContent { AudwynTheme(false, AppTheme.LIGHT) { App(core, {}, Tab.SOUND, null, null) } }
            body()
        } finally { core.monitor.showForTest(null); core.store.update { before }; main.idle() }
    }
    private fun choose(name: Int) { compose.onNode(hasText(app.getString(name)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)).performClick(); compose.waitForIdle() }
    private fun tap(name: Int) { compose.onNode(hasText(app.getString(name)) and hasClickAction()).performClick(); compose.waitForIdle() }

    @Test fun clearAndTheNumberBeforeItAreTwoSteps() = sound(DeviceProfile(name = "Buds", preset = PresetRef(PresetKind.CUSTOM), custom = mine)) {
        choose(R.string.advanced)
        compose.onNodeWithText("1 kHz", substring = true).performClick(); compose.waitForIdle()
        compose.onNode(hasSetTextAction() and hasContentDescription(app.getString(R.string.gain))).performTextReplacement("4.5"); compose.waitForIdle()
        tap(R.string.clear)
        assertEquals(EqCurve.FLAT, profile.custom)
        tapFirst(R.string.undo)
        assertEquals(4.5f, profile.custom.filters.single().gain)
        tapFirst(R.string.undo)
        assertEquals(mine, profile.custom)
    }

    /** Undo stands in the card and, right after Clear, in the bar at the bottom as well. */
    private fun tapFirst(name: Int) { compose.onAllNodes(hasText(app.getString(name)) and hasClickAction())[0].performClick(); compose.waitForIdle() }

    @Test fun anImportOrATemplateCanBeTakenBack() = sound(DeviceProfile(name = "Buds", eqEnabled = false, preset = PresetRef(PresetKind.CUSTOM), custom = mine)) {
        choose(R.string.presets_tab)
        app.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("", "Preamp: -3.0 dB\nFilter 1: ON PK Fc 100 Hz Gain 3.0 dB Q 1.00\nFilter 2: ON PK Fc 900 Hz Gain -2.0 dB Q 1.00"))
        tap(R.string.paste)
        assertEquals(listOf(100f, 900f), profile.custom.filters.map { it.freq })
        assertTrue(profile.eqEnabled)
        core.store.updateDevice(key) { it.copy(eqEnabled = false) }
        compose.onNodeWithText("Bass boost").performClick(); compose.waitForIdle()
        assertEquals(6f, profile.custom.filters[0].gain)
        // It can be heard at once, like a preset.
        assertTrue(profile.eqEnabled)
        choose(R.string.adjust)
        tapFirst(R.string.undo)
        assertEquals(listOf(100f, 900f), profile.custom.filters.map { it.freq })
        tapFirst(R.string.undo)
        assertEquals(mine, profile.custom)
    }

    @Test fun anAppGoesBackToTheHeadsetsPreset() = sound(DeviceProfile(name = "Buds", appPresets = mapOf("com.music" to PresetRef(PresetKind.FLAT)), appNoise = mapOf("com.music" to NoiseMode.ANC))) {
        choose(R.string.apps)
        compose.onNode(hasText("com.music") and hasClickAction()).performClick(); compose.waitForIdle()
        // The sheet's own list, not the chips of the headset's preset behind it.
        compose.onAllNodes(hasText(app.getString(R.string.flat)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)).onLast().assertIsSelected()
        compose.onNode(hasText(app.getString(R.string.headset_preset)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)).performClick(); compose.waitForIdle()
        assertTrue(profile.appPresets.isEmpty())
        assertEquals(mapOf("com.music" to NoiseMode.ANC), profile.appNoise)
    }

    @Test fun twoBandsMoveWithTwoFingers() {
        var curve by mutableStateOf(GraphicEq.curve(FloatArray(10)))
        compose.setContent { AudwynTheme(false, AppTheme.LIGHT) { BandsCard(curve, true, false, {}) { curve = GraphicEq.curve(it) } } }
        fun middle(band: Int) = compose.onNodeWithContentDescription(app.getString(R.string.hertz_band, GraphicEq.LABELS[band])).fetchSemanticsNode().boundsInRoot.center
        val (a, b) = middle(1) to middle(8)
        compose.onRoot().performTouchInput {
            down(0, a); down(1, b)
            repeat(12) { i ->
                updatePointerTo(0, a.copy(y = a.y - 5f * (i + 1)))
                updatePointerTo(1, b.copy(y = b.y + 5f * (i + 1)))
                move()
            }
            up(0); up(1)
        }
        compose.waitForIdle()
        val gains = GraphicEq.gainsOf(curve)
        assertTrue("${gains.toList()}", gains[1] > 6f && gains[8] < -6f)
    }

    @Test fun onlyModesTheHeadsetHasAreOffered() {
        val h = Headset(key, "Buds")
        fun with(s: BrandState) = h.copy(brand = s)
        val two = listOf(NoiseMode.OFF, NoiseMode.ANC)
        assertEquals(NoiseMode.entries, noiseChoices(null, key, null))
        assertEquals(NoiseMode.entries, noiseChoices(h, key, null))
        assertEquals(NoiseMode.entries, noiseChoices(with(BrandState(noiseModes = two)), "other", null))
        assertEquals(two, noiseChoices(with(BrandState(noiseModes = two)), key, null))
        assertEquals(NoiseMode.entries, noiseChoices(with(BrandState(noiseModes = two)), key, NoiseMode.TRANSPARENCY))
        assertEquals(emptyList<NoiseMode>(), noiseChoices(with(BrandState(left = 50)), key, null))
        assertEquals(emptyList<NoiseMode>(), noiseChoices(with(BrandState(noiseModes = two, noiseSettable = false)), key, null))
    }

    @Test fun anotherModelLeavesTheUsersCurve() {
        fun entry(name: String, gain: Float) = AutoEqEntry(name, "x", Form.IN_EAR, EqCurve(-gain, listOf(EqFilter(FilterType.PEAK, 100f, gain, 1f))))
        val (old, new) = entry("Old", 3f) to entry("New", 5f)
        val fresh = DeviceProfile(name = "Buds").withModel(old, null)
        assertEquals(old.curve, fresh.custom)
        assertEquals(new.curve, fresh.withModel(new, old.curve).custom)
        val own = fresh.copy(custom = mine).withModel(new, old.curve)
        assertEquals(mine, own.custom)
        assertEquals(PresetRef(PresetKind.AUTOEQ, "New"), own.preset)
    }

    @Test fun aRuleReachesAHeadsetThatJoinsWhileTheAppPlays() {
        val set = ArrayList<NoiseMode>()
        val link = HeadsetMonitor::class.java.getDeclaredField("link").apply { isAccessible = true }
        val buds = Headset(key, "Buds")
        val up = BrandState(left = 80, right = 80, noise = NoiseMode.OFF, noiseModes = NoiseMode.entries)
        val before = core.store.state.value
        val audio = shadowOf(app.getSystemService(AudioManager::class.java))
        try {
            core.store.update { it.copy(perAppEq = true, devices = mapOf(key to DeviceProfile(name = "Buds", appNoise = mapOf("com.music" to NoiseMode.ANC)))) }
            link.set(core.monitor, object : ControlLink {
                override fun start() {}
                override fun setNoise(mode: NoiseMode) { set += mode; core.monitor.showForTest(buds.copy(brand = up.copy(noise = mode))) }
                override fun setExtra(id: String, value: Int) {}
                override fun close() {}
            })
            audio.setIsMusicActive(true)
            core.onSession(51, "com.music", true); main.idle()
            core.monitor.showForTest(buds.copy(linking = true)); main.idleFor(Duration.ofSeconds(5))
            assertEquals(emptyList<NoiseMode>(), set)
            core.monitor.showForTest(buds.copy(brand = up)); main.idleFor(Duration.ofSeconds(2))
            assertEquals(listOf(NoiseMode.ANC), set)
            // The next track comes with a session of its own.
            core.onSession(51, "com.music", false); core.onSession(52, "com.music", true); main.idleFor(Duration.ofSeconds(5))
            assertEquals(listOf(NoiseMode.ANC), set)
            core.onSession(52, "com.music", false); main.idleFor(Duration.ofSeconds(3))
            assertEquals(listOf(NoiseMode.ANC, NoiseMode.OFF), set)
        } finally { audio.setIsMusicActive(false); link.set(core.monitor, null); core.monitor.showForTest(null); core.store.update { before }; main.idle() }
    }
}
