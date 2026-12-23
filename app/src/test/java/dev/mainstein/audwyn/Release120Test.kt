package dev.mainstein.audwyn

import android.content.ComponentName
import android.content.pm.PackageManager
import android.media.AudioManager
import android.service.quicksettings.Tile
import androidx.test.core.app.ApplicationProvider
import dev.mainstein.audwyn.audio.EqCurve
import dev.mainstein.audwyn.audio.EqEdit
import dev.mainstein.audwyn.audio.EqFilter
import dev.mainstein.audwyn.audio.EqText
import dev.mainstein.audwyn.audio.FilterChannel
import dev.mainstein.audwyn.audio.FilterType
import dev.mainstein.audwyn.audio.GraphicEq
import dev.mainstein.audwyn.audio.SleepTimer
import dev.mainstein.audwyn.bt.AirPodsParser
import dev.mainstein.audwyn.bt.Headset
import dev.mainstein.audwyn.data.AppState
import dev.mainstein.audwyn.data.Backup
import dev.mainstein.audwyn.data.DeviceProfile
import dev.mainstein.audwyn.data.HearingProfile
import dev.mainstein.audwyn.data.NightWindow
import dev.mainstein.audwyn.data.PresetKind
import dev.mainstein.audwyn.data.PresetRef
import dev.mainstein.audwyn.data.WhatsNew
import dev.mainstein.audwyn.service.NightModeTileService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Release120Test {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    @After fun stop() = scope.cancel()

    private fun pass(ms: Long) = shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private class FakePlayer(start: Int) : SleepTimer.Player {
        val log = ArrayList<Int>()
        var paused = 0
        override var volume = start
            set(v) { field = v; log += v }
        override var playing = true
        override fun pause() { paused++; log += -1 }
        /** The user's own volume keys: not something the timer did. */
        fun turn(v: Int) { volume = v; log.removeAt(log.lastIndex) }
    }

    // Sleep timer

    @Test fun theTimerFadesPausesAndPutsTheVolumeBack() {
        val player = FakePlayer(10)
        val t = SleepTimer(scope, player)
        assertNull(t.remainingSec.value)
        t.start(1)
        assertEquals(60, t.remainingSec.value)
        pass(30_000)
        assertEquals(30, t.remainingSec.value)
        pass(24_900)
        assertEquals(6, t.remainingSec.value)
        assertFalse(t.fading.value)
        assertTrue(player.log.isEmpty())
        pass(2_600)
        assertTrue(t.fading.value)
        assertEquals(5, player.volume)
        assertEquals(0, player.paused)
        pass(2_500)
        assertEquals(0, player.volume)
        assertEquals(1, player.paused)
        pass(600)
        // One step at a time down to silence, then the pause, then the old volume.
        assertEquals((9 downTo 0).toList() + listOf(-1, 10), player.log)
        assertNull(t.remainingSec.value)
        assertFalse(t.fading.value)
    }

    @Test fun cancellingMidFadeRestoresTheVolume() {
        val player = FakePlayer(10)
        val t = SleepTimer(scope, player)
        t.start(1); pass(58_000)
        assertTrue(player.volume < 10)
        t.cancel()
        assertEquals(10, player.volume)
        assertNull(t.remainingSec.value)
        assertFalse(t.fading.value)
        pass(60_000)
        assertEquals(0, player.paused)
        assertEquals(10, player.volume)
    }

    @Test fun aVolumeTheUserPickedDuringTheFadeStays() {
        val player = FakePlayer(10)
        val t = SleepTimer(scope, player)
        t.start(1); pass(57_000)
        player.turn(8)
        pass(5_000)
        assertEquals(8, player.volume)
        assertEquals(1, player.paused)
        assertNull(t.remainingSec.value)
    }

    @Test fun moreTimeBringsTheMusicBackMidFade() {
        val player = FakePlayer(10)
        val t = SleepTimer(scope, player)
        t.start(1); pass(58_000)
        t.add(10)
        assertEquals(10, player.volume)
        assertFalse(t.fading.value)
        assertEquals(602, t.remainingSec.value)
        assertEquals(660, t.totalSec)
        pass(590_000)
        assertEquals(0, player.paused)
        pass(13_000)
        assertEquals(1, player.paused)
        assertEquals(10, player.volume)
    }

    @Test fun theEndIsAClockTime() {
        val t = SleepTimer(scope, FakePlayer(10))
        fun assertEnds(minutes: Int) = assertEquals(System.currentTimeMillis() + minutes * 60_000.0, t.endsAtWallMs.toDouble(), 2_000.0)
        assertEquals(0L, t.endsAtWallMs)
        t.start(30)
        assertEnds(30)
        t.add(10)
        assertEnds(40)
        t.add(230) // no more than the limit
        assertEnds(SleepTimer.MAX_MINUTES)
        t.cancel()
        assertEquals(0L, t.endsAtWallMs)
        t.start(1)
        val end = t.endsAtWallMs
        pass(30_000)
        assertEquals("doesn't drift while it runs", end, t.endsAtWallMs)
        pass(31_000)
        assertNull(t.remainingSec.value)
        assertEquals(0L, t.endsAtWallMs)
    }

    @Test fun impossibleTimesAreRefused() {
        val player = FakePlayer(10)
        val t = SleepTimer(scope, player)
        for (m in listOf(0, -5, 241, Int.MAX_VALUE, Int.MIN_VALUE)) { t.start(m); assertNull("$m", t.remainingSec.value) }
        t.add(10)
        assertNull(t.remainingSec.value)
        t.start(230)
        for (m in listOf(0, -5, 241, Int.MAX_VALUE)) t.add(m)
        assertEquals(230 * 60, t.remainingSec.value)
        t.add(30)
        assertEquals(240 * 60, t.remainingSec.value)
        t.start(0)
        assertNull(t.remainingSec.value)
        assertTrue(player.log.isEmpty())
    }

    @Test fun aTimerThatOversleptLeavesNewMusicAlone() {
        val player = FakePlayer(10)
        var skew = 0L
        val t = SleepTimer(scope, player) { android.os.SystemClock.elapsedRealtime() + skew }
        t.start(15)
        skew = 8 * 3_600_000L
        pass(2_000)
        assertNull(t.remainingSec.value)
        assertEquals(0, player.paused)
        assertTrue(player.log.isEmpty())
    }

    @Test fun theTimerWorksOnTheRealVolume() {
        val audio = app.getSystemService(AudioManager::class.java)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, 9, 0)
        shadowOf(audio).setIsMusicActive(true)
        val t = SleepTimer(scope, SleepTimer.Phone(app))
        t.start(1); pass(59_990)
        assertTrue(audio.getStreamVolume(AudioManager.STREAM_MUSIC) <= 1)
        pass(2_000)
        assertEquals(9, audio.getStreamVolume(AudioManager.STREAM_MUSIC))
        val keys = shadowOf(audio).dispatchedMediaKeyEvents.map { it.action to it.keyCode }
        assertEquals(listOf(0, 1).map { it to android.view.KeyEvent.KEYCODE_MEDIA_PAUSE }, keys)
    }

    @Test fun minutesLeftChangeOnceAMinute() {
        assertEquals(listOf(null, null, 1, 1, 2, 25, 25, 240), listOf(null, 0, 1, 60, 61, 24 * 60 + 1, 25 * 60, 240 * 60).map { SleepTimer.minutes(it) })
        val t = SleepTimer(scope, FakePlayer(10))
        val seen = ArrayList<Int?>()
        scope.launch { t.remainingMin.collect { seen += it } }
        t.start(3); pass(185_000)
        assertEquals(listOf(null, 3, 2, 1, null), seen)
    }

    @Test fun theNotificationTellsTheTimerFromTheBattery() {
        shadowOf(app).grantPermissions(android.Manifest.permission.BLUETOOTH_CONNECT, android.Manifest.permission.POST_NOTIFICATIONS)
        val c = Core.get(app)
        val service = Robolectric.buildService(dev.mainstein.audwyn.service.AudwynService::class.java).create()
        fun text(): String {
            // The status is put together off the main thread's turn: give it a moment.
            repeat(5) { pass(0); Thread.sleep(20) }
            val n = shadowOf(app.getSystemService(android.app.NotificationManager::class.java)).getNotification(1)
            assertEquals(n.extras.getCharSequence(android.app.Notification.EXTRA_TEXT).toString(), n.extras.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT).toString())
            return n.extras.getCharSequence(android.app.Notification.EXTRA_TEXT).toString()
        }
        try {
            c.monitor.showForTest(null)
            assertEquals("No headset connected", text())
            c.sleepTimer.start(25)
            assertEquals("No headset · Sleep 25 min", text())
            c.monitor.showForTest(Headset("AA", "Buds", battery = 80))
            assertEquals("Buds · 80% · Sleep 25 min", text())
            pass(61_000)
            assertEquals("Buds · 80% · Sleep 24 min", text())
            c.sleepTimer.start(90)
            assertEquals("Buds · 80% · Sleep 1 h 30 min", text())
            c.sleepTimer.cancel()
            assertEquals("Buds · 80%", text())
        } finally {
            c.sleepTimer.cancel(); c.monitor.showForTest(null); service.destroy()
        }
    }

    // Night mode

    @Test fun theNightMayPassMidnight() {
        fun hours(start: Int, end: Int) = (0..23).filter { NightWindow.contains(it, start, end) }
        assertEquals(listOf(0, 1, 2, 3, 4, 5, 6, 22, 23), hours(22, 7))
        assertEquals(listOf(0, 1, 2, 3, 4, 5, 23), hours(23, 6))
        assertEquals((9..16).toList(), hours(9, 17))
        assertEquals((0..5).toList(), hours(0, 6))
        assertEquals(listOf(20, 21, 22, 23), hours(20, 0))
        assertTrue(hours(5, 5).isEmpty())
    }

    private fun core(): Core {
        val c = Core::class.java.getDeclaredConstructor(android.content.Context::class.java).apply { isAccessible = true }.newInstance(app)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        return c
    }

    @Suppress("UNCHECKED_CAST")
    private fun arrive(core: Core, key: String) {
        val f = core.monitor.javaClass.getDeclaredField("_arrivals").apply { isAccessible = true }
        (f.get(core.monitor) as MutableSharedFlow<String>).tryEmit(key)
        shadowOf(android.os.Looper.getMainLooper()).idle()
    }

    @Test fun nightModeFollowsTheClockOnlyWhenAskedTo() {
        val core = core()
        fun night() = core.store.state.value.devices.getValue("AA").nightMode
        core.store.updateDevice("AA") { DeviceProfile(name = "Buds", nightMode = true) }
        core.hour = { 12 }
        arrive(core, "AA")
        assertTrue("off: the user's choice stays", night())
        core.store.updateDevice("AA") { it.copy(nightAtNight = true) }
        arrive(core, "AA"); assertFalse(night())
        core.hour = { 23 }
        arrive(core, "AA"); assertTrue(night())
        // Once per connection: a change by hand stays until the next one.
        core.store.updateDevice("AA") { it.copy(nightMode = false) }
        pass(3_600_000)
        assertFalse(night())
        core.hour = { 6 }; arrive(core, "AA"); assertTrue(night())
        core.hour = { 7 }; arrive(core, "AA"); assertFalse(night())
        arrive(core, "unknown")
        assertFalse("unknown" in core.store.state.value.devices)
        core.scope.cancel()
    }

    @Test fun theNightTileTurnsTheEqOnToo() {
        // The shared instance's coroutines belong to an earlier test's looper.
        val instance = Core::class.java.getDeclaredField("instance").apply { isAccessible = true }
        val shared = instance.get(null)
        val core = core()
        instance.set(null, core)
        val service = Robolectric.setupService(NightModeTileService::class.java)
        core.monitor.showForTest(null)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        service.onStartListening()
        assertEquals(Tile.STATE_UNAVAILABLE, service.qsTile.state)
        core.monitor.showForTest(Headset("AA", "Buds"))
        core.store.updateDevice("AA") { DeviceProfile(name = "Buds", nickname = "Gym", eqEnabled = false, nightMode = true) }
        shadowOf(android.os.Looper.getMainLooper()).idle()
        fun p() = core.store.state.value.devices.getValue("AA")
        service.onStartListening()
        assertEquals("needs the EQ to be heard", Tile.STATE_INACTIVE, service.qsTile.state)
        assertEquals("Gym", service.qsTile.subtitle)
        service.onClick()
        assertTrue(p().eqEnabled && p().nightMode)
        assertEquals(Tile.STATE_ACTIVE, service.qsTile.state)
        service.onClick()
        assertTrue(p().eqEnabled && !p().nightMode)
        assertEquals(Tile.STATE_INACTIVE, service.qsTile.state)
        core.monitor.showForTest(null)
        val info = app.packageManager.getServiceInfo(ComponentName(app, NightModeTileService::class.java), PackageManager.GET_META_DATA)
        assertEquals("android.permission.BIND_QUICK_SETTINGS_TILE", info.permission)
        assertTrue(info.exported)
        core.scope.cancel()
        instance.set(null, shared)
    }

    // Ears

    private fun pk(f: Float, g: Float, ch: FilterChannel = FilterChannel.BOTH) = EqFilter(FilterType.PEAK, f, g, 1f, channel = ch)
    private val ears = EqCurve(-2f, listOf(pk(100f, 3f), pk(1000f, 6f, FilterChannel.LEFT), pk(5000f, -4f, FilterChannel.RIGHT)))

    @Test fun eachEarHearsItsOwnFilters() {
        assertEquals(6.0, ears.responseDb(1000.0, FilterChannel.LEFT), 0.3)
        assertEquals(0.0, ears.responseDb(1000.0, FilterChannel.RIGHT), 0.3)
        assertEquals(-4.0, ears.responseDb(5000.0, FilterChannel.RIGHT), 0.3)
        assertEquals(3.0, ears.responseDb(100.0), 0.1)
        assertEquals(ears.responseDb(700.0), ears.responseDb(700.0, FilterChannel.BOTH), 0.0)
        assertTrue(ears.split && !EqCurve(0f, listOf(pk(100f, 3f))).split)
        assertEquals(FilterChannel.RIGHT, ears.scaled(0.5f).sanitized().filters[2].channel)
        assertNull("ten bands can't hold two ears", GraphicEq.exact(GraphicEq.curve(FloatArray(10)).let { c -> c.copy(filters = c.filters.mapIndexed { i, f -> if (i == 3) f.copy(channel = FilterChannel.LEFT) else f }) }))
    }

    @Test fun theEngineGetsBothEarsAndRoomForTheLouder() {
        val core = Core.get(app)
        for ((loud, quiet) in listOf(FilterChannel.LEFT to FilterChannel.RIGHT, FilterChannel.RIGHT to FilterChannel.LEFT)) {
            val curve = EqCurve(0f, listOf(pk(1000f, 8f, loud), pk(1000f, -3f, quiet)))
            val o = core.output(DeviceProfile(custom = curve, preset = PresetRef(PresetKind.CUSTOM)))
            val (a, b) = if (loud == FilterChannel.LEFT) o.left to o.right else o.right to o.left
            assertEquals(8f, a.max(), 0.3f)
            assertEquals(-3f, b.min(), 0.3f)
            assertEquals(-a.max(), o.preamp, 1e-3f)
            assertEquals(-8f, EqEdit.autoPreamp(curve), 0.11f)
        }
        val same = core.output(DeviceProfile(custom = EqCurve(0f, listOf(pk(1000f, 4f))), preset = PresetRef(PresetKind.CUSTOM)))
        assertTrue(same.left.contentEquals(same.right))
    }

    @Test fun channelLinesSurviveTheRoundTrip() {
        val text = EqText.toParametric(ears)
        assertEquals(listOf("Channel: L", "Channel: R"), text.lines().filter { it.startsWith("Channel") })
        assertEquals(ears, EqText.parse(text))
        // The tilt's shelves belong to both ears again.
        assertTrue("Channel: all" in EqText.toParametric(ears.copy(tilt = 1f)))
        val plain = EqCurve(-3f, listOf(pk(100f, 3f), pk(2000f, -1.5f)))
        assertEquals(
            "Preamp: -3.0 dB\nFilter 1: ON PK Fc 100 Hz Gain 3.0 dB Q 1.00\nFilter 2: ON PK Fc 2000 Hz Gain -1.5 dB Q 1.00\n",
            EqText.toParametric(plain),
        )
    }

    @Test fun channelLinesFromOtherAppsAreRead() {
        fun f(n: Int) = "Filter $n: ON PK Fc ${n}00 Hz Gain 2 dB Q 1"
        val c = EqText.parse("Preamp: -3 dB\n${f(1)}\nchannel: l\n${f(2)}\nChannel: R\nPreamp: -2 dB\n${f(3)}\nChannel: L R\n${f(4)}\nChannel: C SUB\nPreamp: -20 dB\n${f(5)}\nChannel: 2\n${f(6)}\nChannel: all\n${f(7)}")!!
        assertEquals(listOf(100f, 200f, 300f, 400f, 600f, 700f), c.filters.map { it.freq })
        val (b, l, r) = FilterChannel.entries
        assertEquals(listOf(b, l, r, b, r, b), c.filters.map { it.channel })
        assertEquals(-5f, c.preamp, 0f)
    }

    // Poweramp

    private val preset = """{"name":"Test","preamp":-6.2,"parametric":true,"bands":[
        {"type":0,"channels":0,"frequency":90,"q":0.8,"gain":0,"color":0},
        {"type":1,"channels":0,"frequency":10000,"q":0.6,"gain":0.0,"color":0},
        {"type":4,"channels":0,"frequency":105,"q":0.7,"gain":5.5,"color":0},
        {"type":3,"channels":1,"frequency":2500,"q":1.8,"gain":-3.1,"color":0},
        {"type":3,"channels":2,"frequency":2600,"q":1.9,"gain":-2.1,"color":0},
        {"type":5,"channels":0,"frequency":9000,"gain":2,"color":0},
        {"type":2,"channels":0,"frequency":500,"q":1,"gain":4,"color":0}]}"""

    @Test fun powerampPresetsAreRead() {
        val want = EqCurve(-6.2f, listOf(
            EqFilter(FilterType.LOW_SHELF, 105f, 5.5f, 0.7f),
            EqFilter(FilterType.PEAK, 2500f, -3.1f, 1.8f, channel = FilterChannel.LEFT),
            EqFilter(FilterType.PEAK, 2600f, -2.1f, 1.9f, channel = FilterChannel.RIGHT),
            EqFilter(FilterType.HIGH_SHELF, 9000f, 2f, 0.71f),
        ))
        assertEquals(want, EqText.parse(preset))
        assertEquals(want, EqText.parse("\uFEFF \n[$preset]"))
        assertEquals("the first usable one", want, EqText.parse("[3, null, {}, {\"bands\":[]}, {\"bands\":[{\"type\":2}]}, $preset, {\"bands\":[{\"type\":3,\"frequency\":50,\"gain\":1}]}]"))
        // Turned Bass and Treble knobs are part of the sound.
        val knobs = EqText.parse("""{"bands":[{"type":0,"frequency":90,"q":0.8,"gain":3},{"type":1,"frequency":10000,"q":0.6,"gain":-2}]}""")!!
        assertEquals(listOf(FilterType.LOW_SHELF to 3f, FilterType.HIGH_SHELF to -2f), knobs.filters.map { it.type to it.gain })
        assertEquals(0f, knobs.preamp, 0f)
        val named = EqText.parse("""{"bands":[{"type":"Peaking","frequency":"1000","gain":"2"},{"type":"LOW_SHELF","frequency":90,"gain":1},{"type":"high shelf","frequency":9000,"gain":1}]}""")!!
        assertEquals(listOf(FilterType.PEAK, FilterType.LOW_SHELF, FilterType.HIGH_SHELF), named.filters.map { it.type })
        assertEquals(listOf(1f, 0.71f, 0.71f), named.filters.map { it.q })
    }

    @Test fun brokenPresetsAreRefused() {
        fun band(s: String) = EqText.parse("""{"bands":[$s]}""")
        for (s in listOf(
            "", """{"type":3}""", """{"type":3,"frequency":"NaN","gain":1}""", """{"type":3,"frequency":100,"gain":"Infinity"}""", """{"type":3,"frequency":100,"gain":1e99}""",
            """{"type":3,"frequency":100,"gain":1,"q":0}""", """{"type":3,"frequency":100,"gain":1,"q":-1}""", """{"type":3,"frequency":100,"gain":1,"q":null}""",
            """{"type":3,"frequency":-100,"gain":1}""", """{"type":{"a":1},"frequency":100,"gain":1}""", """{"type":3,"frequency":[1],"gain":1}""", "[]", "null", "7",
        )) assertNull(s, band(s))
        for (s in listOf("{", "[", "[]", "{}", "[[[", "{\"bands\":3}", "{\"bands\":[{\"type\":3,", preset.dropLast(1), "[".repeat(60_000), "{\"a\":".repeat(12_000))) assertNull(s.take(30), EqText.parse(s))
        assertNull(EqText.parse(preset + " ".repeat(EqText.MAX_CHARS)))
        val many = "{\"preamp\":\"NaN\",\"bands\":[" + (1..900).joinToString(",") { "{\"type\":3,\"frequency\":$it,\"gain\":999,\"q\":999}" } + "]}"
        val c = EqText.parse(many)!!
        assertEquals(EqCurve.MAX_FILTERS, c.filters.size)
        assertEquals(0f, c.preamp, 0f)
        assertTrue(c.filters.all { it.gain == EqFilter.MAX_GAIN && it.q == EqFilter.MAX_Q && it.freq >= EqFilter.MIN_FREQ })
    }

    // Beats

    private fun broadcast(model: Int, levels: Int, case: Int) =
        byteArrayOf(0x07, 0x19, 0x01, (model shr 8).toByte(), model.toByte(), 0x20, levels.toByte(), case.toByte()) + ByteArray(19)

    @Test fun beatsReportTheirBattery() {
        for (m in listOf(0x0B20, 0x1120, 0x1220, 0x1620, 0x1D20, 0x2620)) {
            val s = AirPodsParser.parse(broadcast(m, 0x79, 0x05))
            assertNotNull("%04X".format(m), s)
            assertEquals(listOf(90, 70, 50, null), listOf(s!!.left, s.right, s.case, s.single))
        }
        for (m in listOf(0x0320, 0x0520, 0x0620, 0x0920, 0x0C20, 0x0D20, 0x1020, 0x1720, 0x2520)) {
            val s = AirPodsParser.parse(broadcast(m, 0xF6, 0x0F))
            assertNotNull("%04X".format(m), s)
            assertEquals(listOf(null, null, null, 60), listOf(s!!.left, s.right, s.case, s.single))
        }
        assertNull(AirPodsParser.parse(broadcast(0x7720, 0x79, 0x05)))
        for (n in listOf("Beats Studio Pro", "Powerbeats Pro", "powerbeats", "BeatsX", "AirPods Pro")) assertTrue(n, AirPodsParser.matches(n))
        for (n in listOf("WF-1000XM5", "Beat Buds", "")) assertFalse(n, AirPodsParser.matches(n))
    }

    // Names and copying

    @Test fun nicknamesAreShortSingleLines() {
        assertEquals("Gym buds", DeviceProfile.cleanNickname("  Gym\r\n buds \n").replace("  ", " "))
        assertFalse(DeviceProfile.cleanNickname("a\u2028b\tc\u0000").any { it.isISOControl() || it == '\u2028' })
        assertEquals(AppState.MAX_NAME, DeviceProfile.cleanNickname("x".repeat(500)).length)
        assertEquals("", DeviceProfile.cleanNickname(" \n "))
        assertEquals("Gym", DeviceProfile(name = "Buds", nickname = "Gym").displayName("?"))
        assertEquals("Buds", DeviceProfile(name = "Buds", nickname = " ").displayName("?"))
        assertEquals("?", DeviceProfile().displayName("?"))
        assertEquals("", DeviceProfile().displayName())
    }

    @Test fun copyingTakesTheSoundAndNothingElse() {
        val hearing = HearingProfile(listOf(1000f), listOf(3f), listOf(4f), 1)
        val curve = EqCurve(-1f, listOf(pk(300f, 2f)))
        val from = DeviceProfile(
            name = "A", nickname = "Alpha", eqEnabled = false, model = "M", measurement = "rig", preset = PresetRef(PresetKind.CUSTOM), custom = curve, strength = 0.5f,
            bass = 1f, treble = 2f, tilt = 0.5f, balance = -1f, loudness = true, nightMode = true, limiter = false, limiterThreshold = -3f,
            appPresets = mapOf("app" to PresetRef(PresetKind.AUTOEQ, "M")), connectVolume = 30, shareLink = false, hearingCorrection = false,
        )
        val to = DeviceProfile(name = "B", nickname = "Beta", model = "M", hearing = hearing, hearingCorrection = true, shareLink = true, connectVolume = 50)
        assertEquals(
            from.copy(name = "B", nickname = "Beta", hearing = hearing, hearingCorrection = true, shareLink = true, connectVolume = 50),
            to.withSoundOf(from),
        )
    }

    @Test fun aMeasuredCorrectionStaysWithItsModel() {
        val from = DeviceProfile(name = "A", model = "M1", measurement = "rig", preset = PresetRef(PresetKind.AUTOEQ, "M1"), custom = EqCurve(-1f), bass = 3f,
            appPresets = mapOf("x" to PresetRef(PresetKind.AUTOEQ, "M1"), "y" to PresetRef(PresetKind.BUILTIN, "Vocal")))
        val other = DeviceProfile(name = "B", model = "M2").withSoundOf(from)
        assertEquals(PresetRef(PresetKind.AUTOEQ, "M2"), other.preset)
        assertEquals("M2", other.model)
        assertNull(other.measurement)
        assertEquals(EqCurve.FLAT, other.custom)
        assertEquals(3f, other.bass, 0f)
        assertEquals(mapOf("x" to PresetRef(PresetKind.AUTOEQ, "M2"), "y" to PresetRef(PresetKind.BUILTIN, "Vocal")), other.appPresets)
        // Without a model of its own nothing measured is taken over.
        val none = DeviceProfile(name = "C").withSoundOf(from)
        assertEquals(PresetRef(), none.preset)
        assertEquals(setOf("y"), none.appPresets.keys)
    }

    // Settings

    @Test fun backupsKeepAndLimitTheNewSettings() {
        fun back(p: DeviceProfile) = Backup.restore(Backup.export(AppState(devices = mapOf("AA" to p))), AppState())!!.devices.getValue("AA")
        val p = DeviceProfile(name = "Buds", nickname = "Gym", nightAtNight = true, nightStart = 23, nightEnd = 6, custom = ears)
        assertEquals(p, back(p))
        fun clean(p: DeviceProfile) = Backup.sanitize(AppState(devices = mapOf("AA" to p))).devices.getValue("AA").let { it.nightStart to it.nightEnd }
        assertEquals(0 to 23, clean(p.copy(nightStart = -4, nightEnd = 99)))
        assertEquals(22 to 7, clean(p.copy(nightStart = 5, nightEnd = 5)))
        assertEquals(22 to 7, clean(p.copy(nightStart = 40, nightEnd = 23)))
        assertEquals("a b", back(p.copy(nickname = " a\nb ")).nickname)
        assertEquals(24, back(p.copy(nickname = "n".repeat(99))).nickname.length)
    }

    @Test fun olderSettingsReadAsBefore() {
        val json = kotlinx.serialization.json.Json
        assertEquals(DeviceProfile(), json.decodeFromString<DeviceProfile>("{}"))
        assertTrue(DeviceProfile().let { !it.nightAtNight && it.nightStart == 22 && it.nightEnd == 7 && it.nickname == "" })
        val f = json.decodeFromString<EqFilter>("""{"type":"PEAK","freq":100.0,"gain":1.0,"q":1.0}""")
        assertEquals(EqFilter(FilterType.PEAK, 100f, 1f, 1f, true, FilterChannel.BOTH), f)
        // A curve for both ears is stored as it always was.
        assertFalse("channel" in json.encodeToString(EqCurve.serializer(), EqCurve(0f, listOf(f))))
    }

    @Test fun onlyNewInstallsAreAskedForAView() {
        // The release that brought the views: later ones may have nothing to introduce.
        val now = 12000
        val fresh = WhatsNew.accept(AppState(), now)
        assertEquals(WhatsNew.Notice.VIEW, WhatsNew.pending(fresh, now))
        assertNull(WhatsNew.pending(fresh.copy(basic = true, askView = false), now))
        // Someone who used the app before keeps every control where it was, also without the welcome card read.
        listOf(AppState(disclaimerAccepted = true, seenVersion = 11900), WhatsNew.accept(AppState(onboarded = true), now)).forEach {
            assertEquals(WhatsNew.Notice.FEATURES, WhatsNew.pending(it, now))
            assertFalse(it.basic)
        }
        val kept = Backup.restore(Backup.export(fresh.copy(basic = true)))!!
        assertTrue(kept.basic)
        assertFalse(kept.askView)
        assertFalse(Backup.restore("""{"format":"audwyn-settings","version":1,"state":{}}""")!!.basic)
    }

    @Test fun noNewPermissions() {
        val manifest = java.io.File("src/main/AndroidManifest.xml").readText()
        val asked = Regex("""<uses-permission[^>]*android:name="([^"]+)"""").findAll(manifest).map { it.groupValues[1] }.toList()
        assertTrue(asked.isNotEmpty())
        assertTrue(asked.toString(), asked.none { it.endsWith(".INTERNET") || "LOCATION" in it })
        assertFalse("BIND_NOTIFICATION_LISTENER_SERVICE" in manifest)
        assertTrue(Regex("""<uses-permission[^>]*BLUETOOTH_SCAN[^>]*neverForLocation""").containsMatchIn(manifest))
    }

    @Test fun everyLanguageHasTheSameTexts() {
        fun read(dir: String) = Regex("""<string name="([^"]+)"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL).findAll(java.io.File("src/main/res/$dir/strings.xml").readText())
            .associate { m -> m.groupValues[1] to Regex("""%(?:\d\$)?[sd%]""").findAll(m.groupValues[2]).map { it.value }.sorted().toList() }
        val en = read("values")
        for (l in listOf("tr", "de", "fr")) assertEquals(l, en, read("values-$l"))
    }
}
