package dev.mainstein.audwyn

import android.Manifest
import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.mainstein.audwyn.bt.BrandState
import dev.mainstein.audwyn.bt.Headset
import dev.mainstein.audwyn.bt.HeadsetMonitor
import dev.mainstein.audwyn.bt.NoiseMode
import dev.mainstein.audwyn.data.HearingProfile
import dev.mainstein.audwyn.ui.App
import dev.mainstein.audwyn.ui.AudwynTheme
import dev.mainstein.audwyn.ui.SettingsPage
import dev.mainstein.audwyn.ui.Tab
import dev.mainstein.audwyn.ui.Tool
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Every page with a large system font on a narrow phone, where explanations are shown to the last word, and as a screen reader finds it. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EveryPageTest {
    @get:Rule val compose = createComposeRule()

    @Config(sdk = [35], qualifiers = "tr-w360dp-h2400dp-mdpi")
    @Test fun turkish() = nothingIsCut(1.5f)

    @Config(sdk = [35], qualifiers = "tr-w360dp-h3600dp-mdpi")
    @Test fun turkishAirPods() = nothingIsCut(1.5f, FakeAirPods.shown(ADDRESS))

    @Config(sdk = [35], qualifiers = "de-w320dp-h2400dp-mdpi")
    @Test fun german() = nothingIsCut(1.3f)

    @Config(sdk = [35], qualifiers = "de-w320dp-h3600dp-mdpi")
    @Test fun germanAirPods() = nothingIsCut(1.3f, FakeAirPods.shown(ADDRESS).copy(link = HeadsetMonitor.APPLE_UNTRIED))

    private fun nothingIsCut(scale: Float, headset: Headset = SONY) = everyPage(scale, headset) { place, _ ->
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true).fetchSemanticsNodes().mapNotNull { n ->
            val text = n.config.getOrNull(SemanticsProperties.Text)?.joinToString("").orEmpty()
            val lines = mutableListOf<TextLayoutResult>().also { n.config[SemanticsActions.GetTextLayoutResult].action?.invoke(it) }
            text.takeIf { lines.any { l -> l.lineCount > 0 && l.isLineEllipsized(l.lineCount - 1) || l.didOverflowHeight } }?.let { "$place: $it" }
        }
    }

    /** What a screen reader stops at has a name, and a choice says whether it is the chosen one. */
    @Config(sdk = [35], qualifiers = "w400dp-h3000dp-mdpi")
    @Test fun everythingHasAName() = everythingHasAName(SONY)

    @Config(sdk = [35], qualifiers = "w400dp-h4000dp-mdpi")
    @Test fun everythingOfAirPodsHasAName() = everythingHasAName(FakeAirPods.shown(ADDRESS))

    private fun everythingHasAName(headset: Headset) = everyPage(1f, headset) { place, app ->
        fun look(where: String) = compose.onAllNodes(SemanticsMatcher("stop") { n ->
            listOf(SemanticsActions.OnClick, SemanticsActions.SetProgress, SemanticsActions.SetText).any { it in n.config } || SemanticsProperties.ToggleableState in n.config
        }).fetchSemanticsNodes().mapNotNull { n ->
            val c = n.config
            val name = c.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString("") + c.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("")
            val role = c.getOrNull(SemanticsProperties.Role)
            // A chip to tick says its own name; a switch or a slider has nothing to say but its state.
            val alone = SemanticsProperties.ToggleableState in c && role != Role.Checkbox || SemanticsActions.SetProgress in c || SemanticsActions.SetText in c
            when {
                name.isBlank() -> "$where: nothing to read at ${n.boundsInRoot}"
                alone && c.getOrNull(SemanticsProperties.ContentDescription).isNullOrEmpty() -> "$where: no name for $name"
                (role == Role.RadioButton || role == Role.Tab) && SemanticsProperties.Selected !in c -> "$where: chosen or not? $name"
                else -> null
            }
        }
        if (place != Triple(Tab.SOUND, null, null)) look("$place")
        else listOf(R.string.adjust, R.string.tone, R.string.presets_tab, R.string.apps).flatMap { s ->
            compose.onNode(hasText(app.getString(s)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)).performClick()
            compose.waitForIdle()
            look("$place ${app.getString(s)}")
        }
    }

    private fun everyPage(scale: Float, headset: Headset, look: (Triple<Tab, Tool?, SettingsPage?>, Application) -> List<String>) {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        val core = Core.get(app)
        val before = core.store.state.value
        core.store.update {
            it.copy(
                onboarded = true, disclaimerAccepted = true, seenVersion = BuildConfig.VERSION_CODE, listeningTime = true,
                hearing = HearingProfile(listOf(250f, 1000f, 8000f), listOf(2f, 0f, 16f), listOf(0f, 1f, 20f), 1766000000000),
            )
        }
        core.monitor.showForTest(headset)
        try {
            val places = Tab.entries.map { Triple<Tab, Tool?, SettingsPage?>(it, null, null) } + Tool.entries.map { Triple(Tab.TOOLS, it, null) } + SettingsPage.entries.map { Triple(Tab.SETTINGS, null, it) }
            var at by mutableIntStateOf(0)
            compose.setContent {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                    AudwynTheme { key(at) { places[at].let { (tab, tool, page) -> App(core, {}, tab, tool, page) } } }
                }
            }
            val found = places.indices.flatMap { i ->
                at = i
                compose.waitForIdle()
                // What is folded away is looked at as well.
                compose.onAllNodes(hasText(app.getString(R.string.more_settings))).fetchSemanticsNodes().indices.forEach { n ->
                    compose.onAllNodes(hasText(app.getString(R.string.more_settings)))[n].performClick(); compose.waitForIdle()
                }
                look(places[i], app)
            }
            assertEquals("", found.joinToString("\n"))
        } finally {
            core.monitor.showForTest(null)
            core.store.update { before }
        }
    }

    private companion object {
        const val ADDRESS = "00:11:22:33:44:55"
        val SONY = Headset(ADDRESS, "WF-1000XM5", brand = BrandState(left = 80, right = 75, case = 44, noise = NoiseMode.ANC, noiseModes = NoiseMode.USUAL))
    }
}
