package dev.mainstein.audwyn

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.content.Intent
import dev.mainstein.audwyn.audio.Bands
import dev.mainstein.audwyn.audio.EqCurve
import dev.mainstein.audwyn.audio.EqFilter
import dev.mainstein.audwyn.audio.EqOutput
import dev.mainstein.audwyn.audio.EqText
import dev.mainstein.audwyn.audio.FilterType
import dev.mainstein.audwyn.audio.Loudness
import dev.mainstein.audwyn.audio.Tilt
import dev.mainstein.audwyn.audio.Tone
import dev.mainstein.audwyn.bt.AirPodsParser
import dev.mainstein.audwyn.bt.AirPodsPicker
import dev.mainstein.audwyn.bt.AirPodsScanner
import dev.mainstein.audwyn.bt.BrandState
import dev.mainstein.audwyn.bt.ConnectNoise
import dev.mainstein.audwyn.bt.Headset
import dev.mainstein.audwyn.bt.HeadsetMonitor
import dev.mainstein.audwyn.bt.NoiseMode
import dev.mainstein.audwyn.data.AppState
import dev.mainstein.audwyn.data.Backup
import dev.mainstein.audwyn.data.DeviceProfile
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Release119Test {
    // Tilt

    @Test fun tiltIsASlopeAroundOneKilohertz() {
        val c = EqCurve(tilt = 1f)
        assertEquals(0.0, c.responseDb(1000.0), 1e-9)
        assertEquals(1.0, c.responseDb(2000.0), 1e-9)
        assertEquals(-2.0, c.responseDb(250.0), 1e-9)
        assertEquals(1f, Bands.response(c)[39] - Bands.response(c)[35], 0.35f)
        assertEquals(0.5f, c.scaled(0.5f).tilt, 0f)
    }

    @Test fun brokenTiltsAreHarmless() {
        for (t in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            assertEquals(0f, EqCurve(tilt = t).sanitized().tilt, 0f)
            assertEquals(0.0, EqCurve(tilt = t).responseDb(5000.0), 0.0)
            assertEquals(EqCurve.FLAT, Tone.apply(EqCurve.FLAT, 0f, 0f, t))
        }
        assertEquals(1.5f, EqCurve(tilt = 9f).sanitized().tilt, 0f)
        for (f in listOf(0.0, -5.0, Double.NaN, Double.POSITIVE_INFINITY)) assertEquals(0.0, Tilt.db(1f, f), 0.0)
    }

    @Test fun loudnessAndToneKeepTheTilt() {
        val c = Loudness.apply(Tone.apply(EqCurve.FLAT, 3f, 0f, -1f), 0.1f)
        assertEquals(-1f, c.tilt, 0f)
        // Headroom covers the bass and the tilt's own boost at 20 Hz.
        assertEquals(-3f - Tilt.boost(-1f), Tone.apply(EqCurve.FLAT, 3f, 0f, -1f).preamp, 1e-4f)
    }

    @Test fun exportedTextKeepsTheTiltForOtherApps() {
        val curve = EqCurve(-8f, listOf(EqFilter(FilterType.PEAK, 3000f, 2f, 1f)), 1.2f)
        val text = EqText.profileText("Buds", null, "Flat", 0f, 0f, 0f, curve)
        assertTrue(text, "# Tilt 1.20 dB/octave" in text)
        val back = EqText.parse(text)!!
        for (f in listOf(40.0, 100.0, 300.0, 1000.0, 3000.0, 8000.0, 14000.0))
            assertEquals("$f Hz", curve.responseDb(f) + curve.preamp, back.responseDb(f) + back.preamp, 0.75)
        assertFalse("# Tilt" in EqText.profileText("Buds", null, "Flat", 0f, 0f, 0f, EqCurve.FLAT))
    }

    // Settings

    @Test fun backupKeepsAndLimitsTheNewSettings() {
        fun back(p: DeviceProfile) = Backup.restore(Backup.export(AppState(devices = mapOf("AA" to p))), AppState())!!.devices.getValue("AA")
        val p = DeviceProfile(name = "Buds", nightMode = true, limiter = false, limiterThreshold = -3f, tilt = 0.7f, connectNoise = NoiseMode.TRANSPARENCY)
        assertEquals(p, back(p))
        fun clean(p: DeviceProfile) = Backup.sanitize(AppState(devices = mapOf("AA" to p))).devices.getValue("AA")
        assertEquals(-0.5f, clean(p.copy(limiterThreshold = Float.NaN)).limiterThreshold, 0f)
        assertEquals(-6f, clean(p.copy(limiterThreshold = -40f)).limiterThreshold, 0f)
        assertEquals(0f, clean(p.copy(limiterThreshold = 12f)).limiterThreshold, 0f)
        assertEquals(0f, clean(p.copy(tilt = Float.NaN)).tilt, 0f)
        assertEquals(-1.5f, clean(p.copy(tilt = -99f)).tilt, 0f)
        // A profile from before 1.19 sounds exactly as it did.
        assertEquals(DeviceProfile(), kotlinx.serialization.json.Json.decodeFromString<DeviceProfile>("{}"))
        assertTrue(DeviceProfile().limiter && !DeviceProfile().nightMode && DeviceProfile().limiterThreshold == -0.5f)
    }

    @Test fun theEngineGetsTheNewSettings() {
        val core = Core.get(RuntimeEnvironment.getApplication())
        val plain = core.output(DeviceProfile())
        assertTrue(plain.limiting && !plain.nightMode && plain.preamp == 0f)
        val o = core.output(DeviceProfile(tilt = 1f, limiter = false, limiterThreshold = -2f))
        assertFalse(o.limiting)
        assertEquals(-2f, o.threshold, 0f)
        // The tilt's boost gets headroom, so nothing clips even without the limiter.
        assertTrue(o.left.max() > 3f)
        assertEquals(-o.left.max(), o.preamp, 1e-4f)
        assertEquals(1f, core.playedCurve(DeviceProfile(tilt = 1f), 1f).tilt, 0f)
        assertTrue(core.output(DeviceProfile(nightMode = true, limiter = false)).limiting)
        assertEquals(-0.5f, EqOutput(true, 0f, o.left, o.right, limiterThreshold = Float.NaN).threshold, 0f)
    }

    // AirPods

    private fun packet(status: Int, pods: Int, case: Int, model: Int = 0x0E20) =
        byteArrayOf(7, 0x19, 1, (model shr 8).toByte(), model.toByte(), status.toByte(), pods.toByte(), case.toByte()) + ByteArray(19)

    @Test fun airPodsLevelsAreRead() {
        // Left first: left 80%, right 100%; the case at 50% charging, the right earbud charging.
        val s = AirPodsParser.parse(packet(0x22, 0xA8, 0x65))!!
        assertEquals(listOf(80, 100, 50), listOf(s.left, s.right, s.case))
        assertEquals(listOf(false, true, true), listOf(s.leftCharging, s.rightCharging, s.caseCharging))
        assertEquals(true, s.leftInEar); assertEquals(false, s.rightInEar)
        assertNull(s.single)
    }

    @Test fun airPodsSidesSwapWhenTheRightOneLeads() {
        val s = AirPodsParser.parse(packet(0x02, 0xA8, 0x65))!!
        assertEquals(listOf(100, 80, 50), listOf(s.left, s.right, s.case))
        assertEquals(listOf(true, false, true), listOf(s.leftCharging, s.rightCharging, s.caseCharging))
        assertEquals(false, s.leftInEar); assertEquals(true, s.rightInEar)
    }

    @Test fun unknownAirPodsLevelsStayUnknown() {
        val s = AirPodsParser.parse(packet(0x20, 0xF9, 0x7F))!!
        assertEquals(90, s.left); assertNull(s.right); assertNull(s.case)
        assertFalse(s.rightCharging || s.caseCharging)
        // 11 to 14 are no levels either.
        assertNull(AirPodsParser.parse(packet(0x20, 0xBE, 0x0C))!!.run { left ?: right ?: case })
        // The case falls silent when closed: its last level stays, and nothing may pause music.
        val state = s.toState(BrandState(case = 40))
        assertEquals(40, state.case)
        assertFalse(state.wearTrusted || state.noiseSettable)
        assertEquals(60, AirPodsParser.parse(packet(0x20, 0xF6, 0x0F, 0x0A20))!!.single)
    }

    @Test fun otherBroadcastsAreIgnored() {
        val ok = packet(0x20, 0x88, 0x05)
        assertNotNull(AirPodsParser.parse(ok))
        assertNull(AirPodsParser.parse(null))
        for (n in 0 until ok.size) assertNull(AirPodsParser.parse(ok.copyOf(n)))
        assertNull(AirPodsParser.parse(ok + 0))
        for (i in 0..4) assertNull("byte $i", AirPodsParser.parse(ok.copyOf().also { it[i] = 0x55 }))
        assertTrue(AirPodsParser.matches("Alex's AirPods Pro")); assertFalse(AirPodsParser.matches("Galaxy Buds"))
    }

    @Test fun strangersAirPodsDontTakeOver() {
        val p = AirPodsPicker()
        assertFalse(p.accept("far", 0x0E20, -85, 0))
        assertTrue(p.accept("mine", 0x0E20, -50, 0))
        assertFalse(p.accept("near", 0x0E20, -45, 1_000))
        assertFalse(p.accept("other model", 0x1420, -20, 1_000))
        assertTrue(p.accept("mine", 0x0E20, -60, 2_000))
        // The address changes now and then: after a silence the next one of the same model is taken.
        assertTrue(p.accept("mine, new address", 0x0E20, -62, 40_000))
    }

    @Test fun aSilentStrangerGivesTheLockBack() {
        val p = AirPodsPicker()
        assertTrue(p.accept("stranger", 0x1420, -60, 0))
        assertFalse(p.accept("mine", 0x0E20, -40, AirPodsPicker.SILENT_MS - 1))
        assertTrue(p.accept("mine", 0x0E20, -65, AirPodsPicker.SILENT_MS))
        assertFalse(p.accept("stranger", 0x1420, -40, AirPodsPicker.SILENT_MS + 1_000))
        // A pause of our own isn't a silence of theirs.
        p.skip(50_000)
        assertFalse(p.accept("stranger", 0x1420, -40, AirPodsPicker.SILENT_MS + 51_000))
        assertTrue(p.accept("mine", 0x0E20, -65, AirPodsPicker.SILENT_MS + 52_000))
    }

    @Test fun airPodsAreHeardOnceAMinuteInTheBackground() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        val adapter = BluetoothAdapter.getDefaultAdapter()
        shadowOf(adapter).setState(BluetoothAdapter.STATE_ON)
        val radio = shadowOf(adapter.bluetoothLeScanner)
        val looper = shadowOf(android.os.Looper.getMainLooper())
        fun wait(s: Long) = looper.idleFor(java.time.Duration.ofSeconds(s))
        fun on() = radio.scanCallbacks.size
        val got = ArrayList<AirPodsParser.Status>()
        val scanner = AirPodsScanner(adapter) { got += it }
        assertFalse(scanner.running)
        scanner.start(); scanner.start()
        repeat(3) {
            assertEquals(1, on()); wait(9); assertEquals(1, on())
            wait(2); assertEquals(0, on()); assertTrue(scanner.running)
            wait(48); assertEquals(0, on()); wait(1)
        }
        // On screen: at once, and without pauses.
        wait(15); assertEquals(0, on())
        scanner.setForeground(true); assertEquals(1, on())
        wait(300); assertEquals(1, on())
        // A short switch away changes nothing; a longer one ends the window and pauses.
        val scan = radio.scanCallbacks.single()
        scanner.setForeground(false); wait(5); scanner.setForeground(true); wait(60)
        assertTrue(radio.scanCallbacks.single() === scan)
        scanner.setForeground(false); assertEquals(1, on()); wait(11); assertEquals(0, on())
        // Stopped during a pause and during a scan: nothing wakes it again.
        scanner.stop(); assertFalse(scanner.running); wait(300); assertEquals(0, on())
        scanner.start(); wait(2); val last = radio.scanCallbacks.single()
        scanner.stop(); assertEquals(0, on()); wait(300); assertEquals(0, on())
        last.onScanFailed(1); wait(300); assertEquals(0, on())
        scanner.setForeground(true); assertEquals(0, on())
        // A scan that fails is tried again after the pause, not at once.
        scanner.start(); radio.scanCallbacks.single().let { cb -> adapter.bluetoothLeScanner!!.stopScan(cb); cb.onScanFailed(2) }
        wait(49); assertEquals(0, on()); wait(2); assertEquals(1, on())
        scanner.stop(); assertEquals(0, on())
        assertTrue(got.isEmpty())
    }

    @Test fun scanningFollowsTheName() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        val adapter = BluetoothAdapter.getDefaultAdapter()
        shadowOf(adapter).setState(BluetoothAdapter.STATE_ON)
        val radio = shadowOf(adapter.bluetoothLeScanner)
        val monitor = HeadsetMonitor(app)
        val d = device("AA:BB:CC:DD:EE:15")
        monitor.start(); shadowOf(android.os.Looper.getMainLooper()).idle()
        monitor.put("a2dp", proxy { listOf(d) }); monitor.refresh()
        fun rename(name: String) {
            shadowOf(d).setName(name)
            app.sendBroadcast(Intent(BluetoothDevice.ACTION_NAME_CHANGED).putExtra(BluetoothDevice.EXTRA_DEVICE, d))
            shadowOf(android.os.Looper.getMainLooper()).idle()
        }
        assertEquals(0, radio.scanCallbacks.size)
        rename("Alex's AirPods Pro")
        assertEquals("Alex's AirPods Pro", monitor.headset.value!!.name)
        assertEquals(1, radio.scanCallbacks.size)
        rename("Buds"); assertEquals(0, radio.scanCallbacks.size)
        rename("AirPods"); monitor.hold(true); assertEquals(0, radio.scanCallbacks.size)
        monitor.hold(false); assertEquals(1, radio.scanCallbacks.size)
        monitor.stop(); assertEquals(0, radio.scanCallbacks.size)
    }

    @Test fun airPodsOutOfHearingLeaveTheBatteryToThePhone() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        val adapter = BluetoothAdapter.getDefaultAdapter()
        shadowOf(adapter).setState(BluetoothAdapter.STATE_ON)
        val main = shadowOf(android.os.Looper.getMainLooper())
        val monitor = HeadsetMonitor(app)
        val d = device("AA:BB:CC:DD:EE:19").also { shadowOf(it).setName("AirPods Pro"); shadowOf(it).setBatteryLevel(60) }
        monitor.start(); main.idle()
        monitor.put("a2dp", proxy { listOf(d) }); monitor.refresh(); monitor.setForeground(true); main.idle()
        fun say(vararg packet: Int) {
            val data = byteArrayOf(0xFF.toByte(), 0x4C, 0) + packet(packet[0], packet[1], packet[2])
            val record = android.bluetooth.le.ScanRecord::class.java.getDeclaredMethod("parseFromBytes", ByteArray::class.java).invoke(null, byteArrayOf(data.size.toByte()) + data) as android.bluetooth.le.ScanRecord
            @Suppress("DEPRECATION") val result = android.bluetooth.le.ScanResult(adapter.getRemoteDevice("11:22:33:44:55:66"), record, -50, 0)
            shadowOf(adapter.bluetoothLeScanner).scanCallbacks.single().onScanResult(1, result)
        }
        say(0x22, 0xA8, 0x65)
        val levels = { monitor.headset.value!!.brand!!.run { listOf(left, right, case) } }
        assertEquals(listOf(80, 100, 50), levels())
        main.idleFor(java.time.Duration.ofMinutes(9)); say(0x22, 0xA8, 0x65)
        main.idleFor(java.time.Duration.ofMinutes(9))
        assertEquals("heard a moment ago", listOf(80, 100, 50), levels())
        main.idleFor(java.time.Duration.ofMinutes(2))
        assertEquals(listOf(null, null, null), levels())
        assertEquals(60 to 0, dev.mainstein.audwyn.data.BatteryMath.reading(monitor.headset.value!!))
        // Back in hearing.
        say(0x22, 0xA8, 0x65)
        assertEquals(listOf(80, 100, 50), levels())
        monitor.stop()
    }

    @Test fun leAudioShowsLc3BeforeTheProfileListsIt() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        val monitor = HeadsetMonitor(app)
        monitor.start(); shadowOf(android.os.Looper.getMainLooper()).idle()
        monitor.put("a2dp", proxy { emptyList() }); monitor.put("leAudio", proxy { emptyList() })
        fun connect(address: String, action: String) {
            app.sendBroadcast(Intent(action).putExtra(BluetoothDevice.EXTRA_DEVICE, device(address)).putExtra(BluetoothProfile.EXTRA_STATE, BluetoothProfile.STATE_CONNECTED))
            shadowOf(android.os.Looper.getMainLooper()).idle()
        }
        connect("AA:BB:CC:DD:EE:16", LE)
        assertEquals("LC3", monitor.headset.value!!.codec!!.name)
        connect("AA:BB:CC:DD:EE:17", A2DP); connect("AA:BB:CC:DD:EE:17", LE)
        assertEquals("AA:BB:CC:DD:EE:17", monitor.headset.value!!.address)
        assertNull(monitor.headset.value!!.codec)
        monitor.stop()
    }

    @Test fun theAppNeverAsksForLocation() {
        val c = RuntimeEnvironment.getApplication()
        val info = c.packageManager.getPackageInfo(c.packageName, android.content.pm.PackageManager.GET_PERMISSIONS)
        assertTrue(info.requestedPermissions.orEmpty().none { "LOCATION" in it || it == Manifest.permission.INTERNET })
        // Robolectric doesn't report the flag, so the manifest itself is read.
        assertTrue(Regex("BLUETOOTH_SCAN\"\\s+android:usesPermissionFlags=\"neverForLocation\"").containsMatchIn(java.io.File("src/main/AndroidManifest.xml").readText()))
    }

    // Connections

    private fun device(address: String): BluetoothDevice = BluetoothAdapter.getDefaultAdapter().getRemoteDevice(address).also { shadowOf(it).setName("Buds") }
    private fun proxy(devices: () -> List<BluetoothDevice>) = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(BluetoothProfile::class.java)) { _, m, _ ->
        if (m.name == "getConnectedDevices") devices() else null
    } as BluetoothProfile
    private fun HeadsetMonitor.put(field: String, value: Any?) = HeadsetMonitor::class.java.getDeclaredField(field).apply { isAccessible = true }.set(this, value)

    @Test fun leAudioHeadsetsAreListedOnce() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        val monitor = HeadsetMonitor(app)
        val both = device("AA:BB:CC:DD:EE:11"); val le = device("AA:BB:CC:DD:EE:12")
        monitor.put("a2dp", proxy { listOf(both) }); monitor.put("leAudio", proxy { listOf(both, le) })
        assertEquals(listOf(both.address, le.address), monitor.connectedDevices().map { it.address })
        monitor.refresh()
        assertEquals(2, monitor.connected.value.size)
        assertNull(monitor.headset.value!!.codec)
        monitor.choose(le.address)
        assertEquals("LC3", monitor.headset.value!!.codec!!.name)
        monitor.put("a2dp", proxy { throw SecurityException() })
        assertEquals(2, monitor.connectedDevices().size)
        monitor.put("a2dp", null); monitor.put("leAudio", null)
        monitor.refresh()
        assertNull(monitor.headset.value)
    }

    @Test fun aHeadsetOnBothProfilesArrivesOnce() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        val monitor = HeadsetMonitor(app)
        monitor.start(); shadowOf(android.os.Looper.getMainLooper()).idle()
        val got = ArrayList<String>()
        val job = launch(Dispatchers.Unconfined) { monitor.arrivals.collect { got += it } }
        val d = device("AA:BB:CC:DD:EE:13")
        val on = HashSet<String>()
        monitor.put("a2dp", proxy { if (A2DP in on) listOf(d) else emptyList() }); monitor.put("leAudio", proxy { if (LE in on) listOf(d) else emptyList() })
        fun send(action: String, connected: Boolean) {
            if (connected) on += action else on -= action
            app.sendBroadcast(Intent(action).putExtra(BluetoothDevice.EXTRA_DEVICE, d).putExtra(BluetoothProfile.EXTRA_STATE, if (connected) BluetoothProfile.STATE_CONNECTED else BluetoothProfile.STATE_DISCONNECTED))
            shadowOf(android.os.Looper.getMainLooper()).idle()
        }
        send(A2DP, true); send(LE, true)
        assertEquals(1, got.size)
        send(A2DP, false)
        assertEquals(d.address, monitor.headset.value?.address)
        send(LE, false)
        assertNull(monitor.headset.value)
        send(LE, true)
        assertEquals(listOf(d.address, d.address), got)
        monitor.stop(); job.cancel()
    }

    @Test fun noiseIsSetOnceWhenTheControlsAnswer() = runBlocking {
        val headset = MutableStateFlow<Headset?>(Headset("AA", "Buds"))
        val set = ArrayList<NoiseMode>()
        val done = async(Dispatchers.Unconfined, CoroutineStart.UNDISPATCHED) { ConnectNoise.apply("AA", NoiseMode.ANC, headset, 5_000, 100) { set += it } }
        // Another headset, one that can't be set and one without the mode don't count.
        val ready = BrandState(noise = NoiseMode.OFF, noiseModes = NoiseMode.entries)
        headset.value = Headset("BB", "Other", brand = ready)
        headset.value = Headset("AA", "Buds", brand = ready.copy(noiseSettable = false))
        headset.value = Headset("AA", "Buds", brand = ready.copy(noiseModes = listOf(NoiseMode.OFF)))
        assertTrue(set.isEmpty())
        headset.value = Headset("AA", "Buds", brand = ready)
        assertTrue(done.await())
        // Changed by hand afterwards: left alone.
        headset.value = Headset("AA", "Buds", brand = ready.copy(noise = NoiseMode.TRANSPARENCY))
        assertEquals(listOf(NoiseMode.ANC), set)
        headset.value = Headset("AA", "Buds")
        assertFalse(ConnectNoise.apply("AA", NoiseMode.ANC, headset, 50) { set += it })
        assertEquals(1, set.size)
    }

    @Test fun noiseTurnedDownInTheHandIsSetOnceWorn() = runBlocking {
        val open = BrandState(noise = NoiseMode.OFF, noiseModes = NoiseMode.entries, leftInEar = false, rightInEar = false)
        val refused = open.copy(noiseKept = true)
        fun buds(b: BrandState) = Headset("AA", "Buds", brand = b)
        /** What is set while the headset goes through [states]. */
        suspend fun set(vararg states: Headset?): List<NoiseMode> {
            val headset = MutableStateFlow<Headset?>(buds(open))
            val set = ArrayList<NoiseMode>()
            val done = async(Dispatchers.Unconfined, CoroutineStart.UNDISPATCHED) { ConnectNoise.apply("AA", NoiseMode.ANC, headset, 5_000, 100) { set += it } }
            for (s in states) headset.value = s
            delay(200); done.cancel()
            return set
        }
        val twice = listOf(NoiseMode.ANC, NoiseMode.ANC)
        assertEquals(twice, set(buds(refused), buds(refused.copy(left = 80)), buds(refused.copy(rightInEar = true))))
        // Some only learn that they have a sensor when it first says yes.
        assertEquals(twice, set(buds(refused.copy(leftInEar = null, rightInEar = null)), buds(refused.copy(leftInEar = true, rightInEar = null))))
        val once = listOf(NoiseMode.ANC)
        assertEquals("never put in", once, set(buds(refused)))
        assertEquals("worn all along: it had another reason", once, set(buds(refused.copy(leftInEar = true)), buds(refused.copy(leftInEar = true, rightInEar = true))))
        assertEquals("switched by hand meanwhile", once, set(buds(refused), buds(open.copy(noise = NoiseMode.TRANSPARENCY)), buds(open.copy(noise = NoiseMode.TRANSPARENCY, leftInEar = true))))
        assertEquals("another headset", once, set(buds(refused), Headset("BB", "Other", brand = refused.copy(leftInEar = true))))
        assertEquals("gone", once, set(buds(refused), null, buds(refused.copy(leftInEar = true))))
    }

    // Listening time

    @Test fun soundCheckTonesAreNotListening() {
        // Its own instance: the shared one's timers don't survive from one test to the next.
        val core = Core::class.java.getDeclaredConstructor(android.content.Context::class.java).apply { isAccessible = true }.newInstance(RuntimeEnvironment.getApplication())
        val before = core.store.state.value
        val key = "AA:BB:CC:DD:EE:14"
        val idle = { shadowOf(android.os.Looper.getMainLooper()).idle() }
        val playback = Core::class.java.getDeclaredField("playback").apply { isAccessible = true }.get(core)
        @Suppress("UNCHECKED_CAST")
        val playing = playback.javaClass.getDeclaredField("playing").apply { isAccessible = true }.get(playback) as MutableStateFlow<Boolean>
        fun total() = core.listening.days.value.sumOf { it.total }
        fun play(seconds: Long) { idle(); shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(seconds)) }
        try {
            core.monitor.showForTest(Headset(key, "Buds"))
            idle(); core.listening.clear()
            playing.value = true; play(125)
            val real = total()
            assertTrue("$real", real >= 120)
            core.soundCheck.value = true; idle()
            val paused = total()
            play(300)
            assertEquals(paused, total())
            assertFalse("The EQ stays on", core.hearingTest.value)
            core.soundCheck.value = false; play(65)
            assertTrue(total() > paused)
        } finally {
            playing.value = false; core.soundCheck.value = false; idle()
            core.monitor.showForTest(null); core.listening.clear(); core.store.update { before }
        }
    }

    private companion object {
        const val A2DP = "android.bluetooth.a2dp.profile.action.CONNECTION_STATE_CHANGED"
        const val LE = "android.bluetooth.action.LE_AUDIO_CONNECTION_STATE_CHANGED"
    }
}
