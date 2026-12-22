package dev.mainstein.audwyn

import android.app.Application
import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import dev.mainstein.audwyn.bt.Headset
import dev.mainstein.audwyn.data.AppState
import dev.mainstein.audwyn.data.DeviceProfile
import dev.mainstein.audwyn.ui.App
import dev.mainstein.audwyn.ui.AppTheme
import dev.mainstein.audwyn.ui.AudwynTheme
import dev.mainstein.audwyn.ui.RestoreDialog
import dev.mainstein.audwyn.ui.Tab
import dev.mainstein.audwyn.ui.Tool
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Moving between pages and what the tools do when they are touched. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w400dp-h860dp-xxhdpi")
class PagesTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var core: Core
    private lateinit var back: OnBackPressedDispatcher

    @Before fun setUp() {
        core = Core.get(ApplicationProvider.getApplicationContext<Application>())
        core.store.update { it.copy(onboarded = true, disclaimerAccepted = true, askView = false, basic = false, seenVersion = BuildConfig.VERSION_CODE) }
    }

    @After fun stopTimer() = compose.runOnUiThread { core.sleepTimer.cancel() }

    private fun app(tab: Tab, tool: Tool? = null, mode: Int = AppTheme.OLED) {
        compose.setContent {
            back = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            AudwynTheme(mode = mode) { App(core, {}, tab, tool) }
        }
        compose.waitForIdle()
    }

    private fun tap(text: String) { compose.onNodeWithText(text).performSemanticsAction(SemanticsActions.OnClick); compose.waitForIdle() }
    private fun tapNamed(name: String) { compose.onNodeWithContentDescription(name).performSemanticsAction(SemanticsActions.OnClick); compose.waitForIdle() }
    private fun shot(name: String) = compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    private fun wheel(name: String, says: String) = compose.onNodeWithContentDescription(name).assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, says))

    private fun pull(vararg to: Float) {
        fun at(x: Float) = BackEventCompat(10f, 500f, x, BackEventCompat.EDGE_LEFT)
        compose.runOnUiThread { back.dispatchOnBackStarted(at(0f)) }
        to.forEach { compose.runOnUiThread { back.dispatchOnBackProgressed(at(it)) }; compose.waitForIdle() }
    }

    @Test fun theBackGestureCanBeTakenBack() {
        app(Tab.TOOLS, Tool.SLEEP, AppTheme.DARK)
        compose.onNodeWithText("Listening time").assertDoesNotExist()
        pull(0.3f, 0.8f)
        // Both are there: the page under the finger and the list it uncovers.
        compose.onNodeWithText("Listening time").assertExists()
        compose.onNodeWithText("When the time is up").assertExists()
        shot("back-gesture")
        compose.runOnUiThread { back.dispatchOnBackCancelled() }
        compose.waitForIdle()
        compose.onNodeWithText("Listening time").assertDoesNotExist()
        compose.onNodeWithText("When the time is up").assertExists()
        // Still the page in charge: the next gesture gets through.
        pull(0.4f)
        compose.runOnUiThread { back.onBackPressed() }
        compose.waitForIdle()
        compose.onNodeWithText("When the time is up").assertDoesNotExist()
        compose.onNodeWithText("Listening time").assertExists()
        assertEquals(false, back.hasEnabledCallbacks())
        tap("Sleep timer")
        compose.onNodeWithText("When the time is up").assertExists()
    }

    @Test fun aTabKeepsItsPlace() {
        core.monitor.showForTest(Headset("00:11:22:33:44:55", "WF-1000XM5"))
        app(Tab.SOUND)
        tap("Tone")
        compose.onNodeWithText("Night mode").performScrollTo()
        tapNamed("Settings")
        compose.onNodeWithText("Night mode").assertDoesNotExist()
        tapNamed("Sound")
        compose.onNodeWithText("Night mode").assertExists()
    }

    @Test fun theWheelsSetTheTimer() {
        app(Tab.TOOLS, Tool.SLEEP)
        wheel("Hours", "0 hours"); wheel("Minutes", "30 min")
        tapNamed("90 min")
        wheel("Hours", "1 hour"); wheel("Minutes", "30 min")
        shot("sleep-wheel")
        // What a screen reader's volume keys do.
        compose.onNodeWithContentDescription("Minutes").performSemanticsAction(SemanticsActions.SetProgress) { it(5f) }
        compose.waitForIdle()
        wheel("Minutes", "5 min")
        tap("Start")
        assertEquals(65 * 60, core.sleepTimer.totalSec)
        tap("Cancel")
        assertEquals(null, core.sleepTimer.remainingSec.value)
    }

    @Test fun theMinutesRollOnPastTheHour() {
        app(Tab.TOOLS, Tool.SLEEP)
        fun turn(name: String, to: Float) { compose.onNodeWithContentDescription(name).performSemanticsAction(SemanticsActions.SetProgress) { it(to) }; compose.waitForIdle() }
        turn("Minutes", 58f); turn("Minutes", 2f)
        wheel("Minutes", "2 min")
        // No time, no start.
        turn("Minutes", 0f)
        compose.onNodeWithText("Start").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Disabled))
        compose.onNodeWithContentDescription("Hours").performTouchInput { swipeUp() }
        compose.waitForIdle()
        val said = compose.onNodeWithContentDescription("Hours").fetchSemanticsNode().config[SemanticsProperties.StateDescription]
        assertTrue(said, said in listOf("1 hour", "2 hours", "3 hours"))
        compose.onNodeWithText("Start").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Disabled))
    }

    @Test fun checkTonesStopWithThePage() {
        app(Tab.TOOLS, Tool.SOUND_CHECK)
        tap("Left")
        assertEquals(true, core.soundCheck.value)
        shot("check-left")
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { back.onBackPressed() }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(48)
        compose.waitForIdle()
        // The page can still be seen leaving, but no longer heard.
        assertEquals(false, core.soundCheck.value)
        compose.mainClock.autoAdvance = true
    }

    @Test fun restoringAsksFirst() {
        var answer = ""
        val backup = AppState(devices = mapOf("A" to DeviceProfile(name = "Buds"), "B" to DeviceProfile(name = "Over-ears")))
        compose.setContent { AudwynTheme(mode = AppTheme.OLED) { RestoreDialog(backup, { answer = "no" }) { answer = "yes" } } }
        compose.waitForIdle()
        captureScreenRoboImage("build/outputs/roborazzi/restore-dialog.png")
        compose.onNodeWithText("2").assertExists()
        tap("Cancel")
        assertEquals("no", answer)
        tap("Restore")
        assertEquals("yes", answer)
    }

    private fun page(tool: Tool, name: String, mode: Int = AppTheme.LIGHT) { app(Tab.TOOLS, tool, mode); shot(name) }

    @Config(qualifiers = "+de") @Test fun sleepGerman() = page(Tool.SLEEP, "sleep-de")
    @Config(qualifiers = "+fr") @Test fun soundCheckFrench() = page(Tool.SOUND_CHECK, "page-sound-fr", AppTheme.DARK)
    @Config(qualifiers = "+tr") @Test fun soundCheckTurkish() = page(Tool.SOUND_CHECK, "page-sound-tr", AppTheme.OLED)
    @Config(qualifiers = "+tr") @Test fun sleepTurkish() = page(Tool.SLEEP, "sleep-tr", AppTheme.OLED)
    @Config(qualifiers = "+de") @Test fun backupGerman() = page(Tool.BACKUP, "page-backup-de")
}
