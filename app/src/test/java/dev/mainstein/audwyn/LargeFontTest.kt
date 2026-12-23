package dev.mainstein.audwyn

import android.Manifest
import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.mainstein.audwyn.bt.BrandState
import dev.mainstein.audwyn.bt.Headset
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

/** Every page with a large system font on a narrow phone: explanations are shown to the last word. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LargeFontTest {
    @get:Rule val compose = createComposeRule()

    @Config(sdk = [35], qualifiers = "tr-w360dp-h2400dp-mdpi")
    @Test fun turkish() = nothingIsCut(1.5f)

    @Config(sdk = [35], qualifiers = "de-w320dp-h2400dp-mdpi")
    @Test fun german() = nothingIsCut(1.3f)

    private fun nothingIsCut(scale: Float) {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        val core = Core.get(app)
        val before = core.store.state.value
        val address = "00:11:22:33:44:55"
        core.store.update {
            it.copy(
                onboarded = true, disclaimerAccepted = true, seenVersion = BuildConfig.VERSION_CODE, listeningTime = true,
                hearing = HearingProfile(listOf(250f, 1000f, 8000f), listOf(2f, 0f, 16f), listOf(0f, 1f, 20f), 1766000000000),
            )
        }
        core.monitor.showForTest(
            Headset(address, "WF-1000XM5", brand = BrandState(left = 80, right = 75, case = 44, noise = NoiseMode.ANC, noiseModes = listOf(NoiseMode.OFF, NoiseMode.TRANSPARENCY, NoiseMode.ANC))),
        )
        try {
            val places = Tab.entries.map { Triple(it, null, null) } + Tool.entries.map { Triple(Tab.TOOLS, it, null) } + SettingsPage.entries.map { Triple(Tab.SETTINGS, null, it) }
            var at by mutableIntStateOf(0)
            compose.setContent {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                    AudwynTheme { key(at) { places[at].let { (tab, tool, page) -> App(core, {}, tab, tool, page) } } }
                }
            }
            val cut = places.indices.flatMap { i ->
                at = i
                compose.waitForIdle()
                compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true).fetchSemanticsNodes().mapNotNull { n ->
                    val text = n.config.getOrNull(SemanticsProperties.Text)?.joinToString("").orEmpty()
                    val lines = mutableListOf<TextLayoutResult>().also { n.config[SemanticsActions.GetTextLayoutResult].action?.invoke(it) }
                    text.takeIf { lines.any { l -> l.lineCount > 0 && l.isLineEllipsized(l.lineCount - 1) || l.didOverflowHeight } }?.let { "${places[i]}: $it" }
                }
            }
            assertEquals("", cut.joinToString("\n"))
        } finally {
            core.monitor.showForTest(null)
            core.store.update { before }
        }
    }
}
