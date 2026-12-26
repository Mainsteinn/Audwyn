package dev.mainstein.audwyn

import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.compose
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.mainstein.audwyn.bt.BrandState
import dev.mainstein.audwyn.bt.Headset
import dev.mainstein.audwyn.bt.NoiseMode
import dev.mainstein.audwyn.widget.AudwynWidget
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The home screen widget as a launcher builds it. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [28, 35])
class WidgetTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val core = Core.get(app)

    @After fun off() = core.monitor.showForTest(null)

    /** Every text and picture it shows of [h], in order. */
    @OptIn(androidx.glance.ExperimentalGlanceApi::class)
    private fun shown(h: Headset?, height: Int): List<String> {
        core.monitor.showForTest(h)
        val views = runBlocking { AudwynWidget().compose(app, size = DpSize(320.dp, height.dp)) }
        fun read(v: View): List<String> = when (v) {
            is ViewGroup -> (0 until v.childCount).flatMap { read(v.getChildAt(it)) }
            is TextView -> listOf("${v.text}")
            is ImageView -> listOfNotNull(v.contentDescription?.let { "($it)" })
            else -> emptyList()
        }
        return read(views.apply(app, FrameLayout(app))).filter { it.isNotEmpty() }
    }

    private val sony = Headset("00:11:22:33:44:55", "WF-1000XM5", brand = BrandState(left = 80, right = 75, case = 44, noise = NoiseMode.ANC, noiseModes = NoiseMode.USUAL))

    @Test fun threeModesAreWordsAndFourArePictures() {
        val words = shown(sony, 130)
        assertTrue("$words", words.containsAll(listOf("WF-1000XM5", "80%", "75%", "44%", "Off", "Transparency", "ANC")))
        val pictures = shown(FakeAirPods.shown(sony.address), 130)
        assertTrue("$pictures", pictures.containsAll(listOf("AirPods Pro", "99% ⚡", "100%", "17%")))
        assertEquals(listOf("(Off)", "(Transparency)", "(Adaptive)", "(ANC)"), pictures.filter { it.startsWith("(") })
    }

    @Test fun oneRowSaysTheMode() {
        val h = FakeAirPods.shown(sony.address)
        assertEquals("99% · Adaptive", shown(h.copy(brand = h.brand!!.copy(noise = NoiseMode.ADAPTIVE)), 48).last())
        assertTrue(shown(null, 48).isNotEmpty())
    }
}
