package dev.mainstein.audwyn

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.media.AudioDeviceInfo
import android.os.ParcelUuid
import dev.mainstein.audwyn.audio.EqCurve
import dev.mainstein.audwyn.audio.Route
import dev.mainstein.audwyn.audio.Target
import dev.mainstein.audwyn.bt.BrandState
import dev.mainstein.audwyn.bt.Headset
import dev.mainstein.audwyn.bt.HeadsetMonitor
import dev.mainstein.audwyn.bt.NoiseMode
import dev.mainstein.audwyn.bt.QualcommGaia
import dev.mainstein.audwyn.bt.SonyMdr
import dev.mainstein.audwyn.data.AutoEqDb
import dev.mainstein.audwyn.data.AutoEqEntry
import dev.mainstein.audwyn.data.BatteryHistory
import dev.mainstein.audwyn.data.Form
import dev.mainstein.audwyn.data.JsonStore
import dev.mainstein.audwyn.data.ListeningLog
import dev.mainstein.audwyn.data.ListeningMath
import dev.mainstein.audwyn.service.ListeningCounter
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID
import kotlin.coroutines.CoroutineContext

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Release1182Test {
    @get:Rule val folder = TemporaryFolder()

    /** Runs background work only when told to, so a test decides when the file has been read. */
    private class Manual : CoroutineDispatcher() {
        private val queue = ArrayDeque<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { queue += block }
        fun run() { while (true) (queue.removeFirstOrNull() ?: return).run() }
    }

    @Test fun theAppNeverAsksForNotificationAccess() {
        val c = RuntimeEnvironment.getApplication()
        val info = c.packageManager.getPackageInfo(c.packageName, android.content.pm.PackageManager.GET_SERVICES or android.content.pm.PackageManager.GET_PERMISSIONS)
        assertTrue(info.services.orEmpty().none { it.permission == android.Manifest.permission.BIND_NOTIFICATION_LISTENER_SERVICE })
        assertFalse(info.requestedPermissions.orEmpty().contains(android.Manifest.permission.INTERNET))
    }

    @Test fun listeningIsCountedPerAppAndHeadset() {
        val got = ArrayList<Triple<String, String, Long>>()
        val c = ListeningCounter { p, h, ms -> got += Triple(p, h, ms) }
        c.update("music", "A", 1_000)
        c.update("music", "A", 61_000)
        c.update(ListeningMath.OTHER, "A", 71_000)
        c.update(ListeningMath.OTHER, null, 76_000)
        c.update("music", null, 99_000)
        c.update(null, "A", 100_000)
        assertEquals(listOf(Triple("music", "A", 60_000L), Triple("music", "A", 10_000L), Triple(ListeningMath.OTHER, "A", 5_000L)), got)
    }

    @Test fun theOutputThatPlaysIsTheTarget() {
        val bt = Target("AA", "Speaker", false); val wired = Target("wired:jack", "Wired headphones", true)
        assertEquals(wired, Route.of(listOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES)).pick(bt, wired))
        assertEquals(wired, Route.of(listOf(AudioDeviceInfo.TYPE_USB_HEADSET)).pick(bt, wired))
        assertEquals(bt, Route.of(listOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)).pick(bt, wired))
        assertEquals(bt, Route.of(listOf(AudioDeviceInfo.TYPE_BLE_HEADSET)).pick(bt, wired))
        // No answer (before Android 13) or the phone's speaker: as before, Bluetooth first.
        assertEquals(Route.UNKNOWN, Route.of(emptyList()))
        assertEquals(bt, Route.of(listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)).pick(bt, wired))
        assertEquals(wired, Route.UNKNOWN.pick(null, wired))
        assertEquals(bt, Route.WIRED.pick(bt, null))
    }

    @Test fun otherMeasurementsAreReadOnlyWhenAsked() {
        var reads = 0
        val main = listOf(AutoEqEntry("Buds", "A", Form.IN_EAR, EqCurve.FLAT))
        val db = AutoEqDb(main, alternatesLoader = { reads++; listOf(AutoEqEntry("Buds", "B", Form.IN_EAR, EqCurve(-1f, emptyList()))) })
        assertEquals("A", db.find("Buds")!!.source)
        assertEquals("A", db.find("Buds", null)!!.source)
        assertEquals("Buds", db.match("Buds")?.name)
        assertEquals(1, db.search("buds").size)
        assertEquals(0, reads)
        assertEquals("B", db.find("Buds", "B")!!.source)
        assertEquals(listOf("A", "B"), db.variants("Buds").map { it.source })
        assertEquals(1, reads)
        // A broken file only hides the switcher.
        assertEquals(1, AutoEqDb(main, alternatesLoader = { error("damaged") }).variants("Buds").size)
    }

    @Test fun sonyResendsOnceThenMovesOn() {
        var now = 1_000L
        val sony = SonyMdr(v2 = true, clock = { now })
        val first = sony.hello().single()
        assertTrue(sony.tick(now + 1_500).isEmpty())
        now += 1_501
        assertArrayEquals(first, sony.tick(now).single())
        assertTrue(sony.tick(now + 1_000).isEmpty())
        now += 1_501
        val next = sony.tick(now).single()
        assertFalse(first.contentEquals(next))
        // The new command's own wait starts at the clock's time.
        assertTrue(sony.tick(now + 1_500).isEmpty())
        assertArrayEquals(next, sony.tick(now + 1_501).single())
    }

    @Test fun gaiaWaitsOutTheOldAnswer() {
        var now = 1_000L
        val g = QualcommGaia(clock = { now })
        var s = BrandState()
        fun answer(raw: Int) {
            val f = QualcommGaia.frame(8, 3, byteArrayOf(raw.toByte()), QualcommGaia.T_RESPONSE)
            g.receive(f, f.size, s).second?.let { s = it }
        }
        answer(0)
        assertEquals(NoiseMode.OFF, s.noise)
        g.setNoise(NoiseMode.ANC, s)
        // The value from before the switch says nothing about the new mode; the next one does.
        now += 100; answer(0)
        now += 100; answer(3)
        assertEquals(NoiseMode.ANC, s.noise)
        // After five seconds nothing is waited for any more: the old value means the old mode again.
        g.setNoise(NoiseMode.OFF, s)
        now += 5_000; answer(3)
        assertEquals(NoiseMode.ANC, s.noise)
    }

    @Test fun jsonStoreKeepsEarlyChangesAndTheFile() {
        val file = File(folder.root, "list.json").apply { writeText("[1,2]") }
        val io = Manual()
        fun open(async: Boolean) = JsonStore(file, ListSerializer(Int.serializer()), "test", empty = { emptyList() }, isEmpty = { it.isEmpty() }, async = async, dispatcher = io)
        val store = open(async = true)
        assertEquals(emptyList<Int>(), store.state.value)
        store.update { it + 3 }
        assertEquals(listOf(3), store.state.value)
        io.run()
        assertEquals(listOf(1, 2, 3), store.state.value)
        assertEquals("[1,2,3]", file.readText())
        store.update { it - 1 }
        io.run()
        // Read at once when not async, as the settings are.
        assertEquals(listOf(2, 3), open(async = false).state.value)
        // Clearing before the file is read clears the file too.
        val again = open(async = true)
        again.update { emptyList() }
        io.run()
        assertEquals(emptyList<Int>(), again.state.value)
        assertFalse(file.exists())
        file.writeText("{broken")
        assertEquals(emptyList<Int>(), open(async = false).state.value)
    }

    @Test fun historiesLoadInTheBackground() {
        val now = System.currentTimeMillis()
        val io = Manual()
        BatteryHistory(folder.root, io).apply { record("A", 80, now / 1000 - 1200); record("B", 50, now / 1000 - 1200) }
        ListeningLog(folder.root, io).add("music", "A", 60, now)
        io.run()
        val battery = BatteryHistory(folder.root, io); val log = ListeningLog(folder.root, io)
        assertTrue(battery.all.value.isEmpty()); assertTrue(log.days.value.isEmpty())
        battery.record("A", 78, now / 1000); battery.forget("B"); log.add("music", "A", 30, now)
        io.run()
        assertEquals(listOf(80, 78), battery.all.value["A"]!!.map { it.level })
        assertFalse("B" in battery.all.value)
        assertEquals(90L, log.days.value.single().total)
        log.clear(); io.run()
        assertFalse(File(folder.root, "listening.json").exists())
    }

    @Test fun retryIsOfferedOnlyWhenItCanHelp() {
        val h = Headset("AA", "Buds", link = "No control protocol answered")
        assertTrue(h.canRetry)
        assertFalse(h.copy(linking = true).canRetry)
        assertFalse(h.copy(headphones = false).canRetry)
        assertFalse(h.copy(link = HeadsetMonitor.HELD).canRetry)
        assertFalse(h.copy(link = null).canRetry)
        assertFalse(h.copy(link = "Sony", brand = BrandState()).canRetry)
        assertTrue(h.copy(link = "Sony: ${Headset.LOST}", brand = BrandState()).canRetry)
    }

    @Test fun missingServicesAreAskedForOnce() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(android.Manifest.permission.BLUETOOTH_CONNECT)
        val monitor = HeadsetMonitor(app)
        val device = BluetoothAdapter.getDefaultAdapter().getRemoteDevice("AA:BB:CC:DD:EE:01")
        shadowOf(device).setName("Unknown Buds")
        fun call(name: String) = HeadsetMonitor::class.java.getDeclaredMethod(name, BluetoothDevice::class.java).apply { isAccessible = true }.invoke(monitor, device)
        call("select")
        assertEquals(1, shadowOf(device).fetchUuidsWithSdpCount)
        // An empty answer changes nothing, and starting over doesn't ask again.
        call("servicesFound"); call("restart")
        assertEquals(1, shadowOf(device).fetchUuidsWithSdpCount)
        val uuid = UUID.fromString("0000fe2c-0000-1000-8000-00805f9b34fb")
        shadowOf(device).setUuids(arrayOf(ParcelUuid(uuid)))
        call("servicesFound")
        assertEquals(listOf(uuid.toString()), monitor.headset.value!!.services)
        assertEquals(1, shadowOf(device).fetchUuidsWithSdpCount)
        monitor.stop()
    }

    @Test fun resetStartsTheHeadsetOver() {
        val core = Core.get(RuntimeEnvironment.getApplication())
        core.store.updateDevice("AA:BB:CC:DD:EE:02") { it.copy(name = "Buds", bass = 4f) }
        core.reset("AA:BB:CC:DD:EE:02")
        assertFalse("AA:BB:CC:DD:EE:02" in core.store.state.value.devices)
    }

    /** The OLED theme is black and grey: nothing but the graphs' accent and the warnings may carry a tint. */
    @Test fun oledHasNoNavy() {
        val p = dev.mainstein.audwyn.ui.OledPalette
        assertEquals(androidx.compose.ui.graphics.Color.Black, p.bg)
        (listOf(p.primary, p.onPrimary, p.surface, p.text, p.muted, p.line, p.soft, p.track, p.heroBar, p.snack, p.snackAction) + p.hero + p.tools)
            .forEach { assertTrue("$it", it.red == it.green && it.green == it.blue) }
    }

    @Test fun backupKeepsTheOledTheme() {
        val text = dev.mainstein.audwyn.data.Backup.export(dev.mainstein.audwyn.data.AppState(theme = dev.mainstein.audwyn.ui.AppTheme.OLED))
        assertEquals(dev.mainstein.audwyn.ui.AppTheme.OLED, dev.mainstein.audwyn.data.Backup.restore(text, dev.mainstein.audwyn.data.AppState())!!.theme)
    }
}
