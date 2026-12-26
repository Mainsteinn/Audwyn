package dev.mainstein.audwyn

import android.Manifest
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.util.Log
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.text.AnnotatedString
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.mainstein.audwyn.bt.AirPodsParser
import dev.mainstein.audwyn.bt.BrandState
import dev.mainstein.audwyn.bt.CodecInfo
import dev.mainstein.audwyn.bt.Extra
import dev.mainstein.audwyn.bt.Headset
import dev.mainstein.audwyn.bt.HeadsetMonitor
import dev.mainstein.audwyn.bt.NoiseMode
import dev.mainstein.audwyn.data.AppState
import dev.mainstein.audwyn.ui.MainActivity
import java.time.Duration
import kotlin.random.Random
import org.junit.Assert.assertFalse
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowLog
import org.robolectric.shadows.ShadowResolveInfo
import org.robolectric.shadows.ShadowViewRootImpl

/**
 * Taps, types, drags, turns and leaves at random while headsets come and go: nothing may crash, land in the log as a
 * failure or read like code. Skipped unless -Pmonkey=SEED is passed, because it runs for as long as it is given.
 */
abstract class Monkey(private val nth: Int) {
    @get:Rule val compose = createEmptyComposeRule()
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val main = shadowOf(android.os.Looper.getMainLooper())
    private val core = Core.get(app)
    private val seed = System.getProperty("monkey.seed")?.toIntOrNull() ?: 0
    /** The last things done, to tell how a failure came about. */
    private val trail = ArrayDeque<String>()
    private lateinit var screen: ActivityScenario<MainActivity>
    private var logged = 0
    private var typed = false

    @Test fun one() = run(seed * 10 + nth)
    @Test fun two() = run(seed * 10 + nth + 1)

    private fun did(what: String) { trail += what; if (trail.size > 60) trail.removeFirst() }

    private fun run(seed: Int) {
        assumeTrue("Pass -Pmonkey=SEED to let it loose", this.seed > 0)
        val r = Random(seed)
        prepare(r)
        val end = System.nanoTime() + SECONDS * 1_000_000_000L
        var steps = 0
        screen = ActivityScenario.launch(MainActivity::class.java)
        try {
            while (System.nanoTime() < end) {
                steps++
                step(r)
                settle()
                if (steps % 5 == 0) look()
            }
            println("Monkey $seed: $steps steps")
        } catch (e: Throwable) {
            throw AssertionError("Monkey $seed, step $steps: ${e.message}\n  " + trail.joinToString("\n  "), e)
        } finally {
            screen.close()
        }
    }

    private fun prepare(r: Random) {
        if (r.nextInt(4) != 0) shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        for (i in 1..12) shadowOf(app.packageManager).run {
            installPackage(PackageInfo().apply { packageName = "music.app$i"; applicationInfo = ApplicationInfo().also { it.packageName = packageName; it.nonLocalizedLabel = "Player $i" } })
            addResolveInfoForIntent(launcher, ShadowResolveInfo.newResolveInfo("Player $i", "music.app$i", "Main"))
        }
        core.store.update { if (r.nextInt(3) == 0) AppState() else AppState(onboarded = true, disclaimerAccepted = true, seenVersion = BuildConfig.VERSION_CODE, basic = r.nextInt(4) == 0) }
    }

    private fun step(r: Random) {
        when (r.nextInt(100)) {
            in 0..5 -> HEADSETS.random(r).let { did("headset ${it?.name?.take(20)}: ${it?.link}"); core.monitor.showForTest(it) }
            in 6..8 -> {
                did("back")
                screen.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                if (screen.state == Lifecycle.State.DESTROYED) again("closed")
            }
            9 -> { did("turned"); screen.recreate() }
            10 -> { did("left"); screen.moveToState(Lifecycle.State.CREATED); pass(r.nextLong(8_000)); screen.moveToState(Lifecycle.State.RESUMED) }
            in 11..13 -> pass(r.nextLong(20_000))
            14 -> { did("player"); core.onSession(r.nextInt(1, 5), "music.app${r.nextInt(1, 4)}", r.nextBoolean()) }
            else -> touch(r)
        }
    }

    private fun pass(ms: Long) { did("waited $ms ms"); main.idleFor(Duration.ofMillis(ms)) }
    private fun again(why: String) { did("$why, opened again"); screen.close(); screen = ActivityScenario.launch(MainActivity::class.java) }

    private fun touch(r: Random) {
        val usable = SemanticsMatcher("can be used") { n -> SemanticsProperties.Disabled !in n.config && ACTIONS.any { it in n.config } }
        val n = compose.onAllNodes(usable).fetchSemanticsNodes(atLeastOneRootRequired = false).ifEmpty { return pass(300) }.random(r)
        val c = n.config
        fun act(what: String, f: () -> Unit) { did("$what: ${label(n)}"); compose.runOnUiThread(f) }
        when {
            SemanticsActions.SetText in c -> {
                val text = TEXTS.random(r)
                typed = true
                act("typed ${text.take(20)}") { c[SemanticsActions.SetText].action?.invoke(AnnotatedString(text)) }
                if (r.nextBoolean()) c.getOrNull(SemanticsActions.OnImeAction)?.let { done -> act("done") { done.action?.invoke() } }
            }
            SemanticsActions.SetProgress in c -> {
                val range = c[SemanticsProperties.ProgressBarRangeInfo].range
                val to = range.start + (range.endInclusive - range.start) * r.nextFloat()
                act("moved to $to") { c[SemanticsActions.SetProgress].action?.invoke(to) }
            }
            SemanticsActions.ScrollBy in c && (SemanticsActions.OnClick !in c || r.nextBoolean()) -> act("scrolled") { c[SemanticsActions.ScrollBy].action?.invoke(0f, (r.nextFloat() - 0.4f) * 2_000) }
            SemanticsActions.OnClick !in c || SemanticsActions.OnLongClick in c && r.nextInt(3) == 0 -> act("held") { c.getOrNull(SemanticsActions.OnLongClick)?.action?.invoke() }
            else -> act("tapped") { c[SemanticsActions.OnClick].action?.invoke() }
        }
    }

    private fun label(n: SemanticsNode) = (n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() + n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }).joinToString(" | ").take(50)

    /** Without a phone's own drawing loop, a text field may lay itself out for ever once the app was left. Nothing else may. */
    private fun settle() {
        RestlessRoot.left = 5_000
        try { compose.waitForIdle() } catch (e: RestlessRoot.Restless) {
            if ("text.selection" !in e.message!!) throw e
            again("restless text field")
            compose.waitForIdle()
        } finally { RestlessRoot.left = Int.MAX_VALUE }
    }

    /** What is on screen and in the log now. */
    private fun look() {
        // What was typed comes back in names, and is nobody's mistake.
        if (!typed) for (n in compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).fetchSemanticsNodes(atLeastOneRootRequired = false))
            for (t in n.config[SemanticsProperties.Text]) assertFalse("reads like code: ${t.text}", CODE.containsMatchIn(t.text))
        val log = ShadowLog.getLogs()
        log.drop(logged).firstOrNull { it.throwable != null && it.type >= Log.WARN && it.tag != "ViewRootImpl" }?.let { throw AssertionError("${it.tag}: ${it.msg}", it.throwable) }
        logged = log.size
    }

    private companion object {
        const val SECONDS = 25
        val ACTIONS = listOf(SemanticsActions.OnClick, SemanticsActions.OnLongClick, SemanticsActions.SetProgress, SemanticsActions.SetText, SemanticsActions.ScrollBy)
        val CODE = Regex("""\bnull\b|\bNaN\b|Infinity|%\d?\$?[sd]\b|kotlin\.|java\.|@[0-9a-f]{6,}""")
        val TEXTS = listOf("", " ", "0", "-1", "1e9", "NaN", "20000", "1,5", "-0.0", "9".repeat(400), "🎧", "Filter 1: ON PK Fc 100 Hz Gain -3 dB Q 1", "Preamp: x", "%s %1\$d", "sony", "\n\n", "null")

        private val all = NoiseMode.USUAL
        val HEADSETS = listOf(
            null,
            Headset("AA:00:01", "OnePlus Buds 3", battery = 60, brand = BrandState(left = 60, right = 61, case = 40, noise = NoiseMode.ANC, noiseModes = all, protocol = "HeyTap"), link = "HeyTap", services = listOf("0000079a-d102-11e1-9b23-00025b00a5a5")),
            Headset("AA:00:01", "OnePlus Buds 3", battery = 60, link = "HeyTap: reconnecting…", linking = true, brand = BrandState(left = 60, noiseModes = all)),
            Headset("AA:00:01", "OnePlus Buds 3", link = HeadsetMonitor.HELD),
            Headset("AA:00:01", "OnePlus Buds 3", link = "No control protocol answered", busy = true),
            Headset("AA:00:02", "WH-1000XM5", battery = 100, codec = CodecInfo(4, 0x2, 0x4, 0), brand = BrandState(single = 5, noise = NoiseMode.TRANSPARENCY, noiseModes = all, noiseKept = true, firmware = "2.0.1"), link = "Sony"),
            Headset(
                "AA:00:03", "Galaxy Buds3 Pro", codec = CodecInfo(-1, 0x20, 0x2, 0, "SSC UHQ"), link = "Galaxy Buds",
                brand = BrandState(
                    left = 9, right = null, case = 100, leftCharging = true, caseCharging = true, noiseModes = all, leftInEar = true, rightInEar = false, wearTrusted = true,
                    extras = listOf(Extra("find", "Find my earbuds", Extra.Kind.TOGGLE, value = 0), Extra("eq", "Earbud equalizer", Extra.Kind.CHOICE, listOf("Normal", "Bass boost", "Soft"), 1), Extra("lock", "Touch lock", Extra.Kind.TOGGLE)),
                ),
            ),
            Headset("AA:00:04", "AirPods Pro", brand = BrandState(left = 80, right = 70, protocol = AirPodsParser.PROTOCOL)),
            Headset("AA:00:04", "AirPods Pro", link = HeadsetMonitor.APPLE_UNTRIED, brand = BrandState(left = 80, right = 70, protocol = AirPodsParser.PROTOCOL)),
            FakeAirPods.shown("AA:00:04"),
            Headset("AA:00:05", "Car Multimedia", headphones = false, link = "Not headphones: left alone"),
            Headset("AA:00:06", "AA:00:06", battery = 0),
            Headset("AA:00:07", "A very long name that somebody gave their headset in the settings of the phone 🎧", battery = 33, link = "Sony: ${Headset.LOST}", brand = BrandState(left = 1, right = 2, case = 3, noise = NoiseMode.OFF, noiseModes = listOf(NoiseMode.OFF, NoiseMode.ANC))),
        )
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w400dp-h800dp-mdpi", shadows = [RestlessRoot::class])
class MonkeyTest : Monkey(1)

@RunWith(AndroidJUnit4::class)
@Config(sdk = [28], qualifiers = "tr-w360dp-h700dp-night-mdpi", shadows = [RestlessRoot::class])
class NightMonkeyTest : Monkey(3)

/** Ends a layout that never settles after so many rounds and names what keeps asking, instead of waiting a minute. */
@Implements(className = "android.view.ViewRootImpl")
class RestlessRoot : ShadowViewRootImpl() {
    @RealObject lateinit var real: Any

    @Implementation fun scheduleTraversals() {
        if (--left == 0) throw Restless(runCatching { asking(get(real, "mView") as View) }.getOrElse { "$it" })
        Shadow.directlyOn<Any?>(real, "android.view.ViewRootImpl", "scheduleTraversals")
    }

    /** The layout nodes below [v] that wait to be measured or placed. */
    private fun asking(v: View): String = if (v is ViewGroup) (0 until v.childCount).joinToString("") { asking(v.getChildAt(it)) } + nodes(v) else ""
    private fun nodes(v: View): String {
        if (v.javaClass.simpleName != "AndroidComposeView") return ""
        val sets = get(get(v, "measureAndLayoutDelegate"), "relayoutNodes")
        return listOf("lookaheadAndAncestorMeasureSet", "lookaheadAndAncestorPlaceSet", "approachSet").map { get(sets, it) }
            .flatMap { set -> set.javaClass.declaredFields.map { it.isAccessible = true; it.get(set) } }.filterIsInstance<Iterable<*>>().flatten()
            .joinToString("\n") { node -> "${node!!.javaClass.methods.first { it.name.startsWith("getMeasurePolicy") }.invoke(node)}" }
    }
    private fun get(o: Any, field: String): Any = generateSequence<Class<*>>(o.javaClass) { it.superclass }.firstNotNullOf { c -> c.declaredFields.firstOrNull { it.name == field } }.apply { isAccessible = true }.get(o)!!

    class Restless(nodes: String) : RuntimeException("The layout never settles: $nodes")
    companion object { var left = Int.MAX_VALUE }
}
