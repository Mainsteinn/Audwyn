package dev.mainstein.audwyn

import android.Manifest
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothSocket
import android.content.Intent
import android.media.AudioManager
import android.os.ParcelUuid
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.mainstein.audwyn.bt.AirPodsControl
import dev.mainstein.audwyn.bt.AirPodsParser
import dev.mainstein.audwyn.bt.AppleModel
import dev.mainstein.audwyn.bt.ClassicL2cap
import dev.mainstein.audwyn.bt.HeadsetMonitor
import dev.mainstein.audwyn.bt.NoiseMode
import dev.mainstein.audwyn.bt.RetryPlan
import dev.mainstein.audwyn.data.AppState
import dev.mainstein.audwyn.data.AutoEqDb
import dev.mainstein.audwyn.data.Backup
import dev.mainstein.audwyn.data.DeviceProfile
import dev.mainstein.audwyn.data.PresetKind
import dev.mainstein.audwyn.data.PresetRef
import dev.mainstein.audwyn.service.SpeechDuck
import dev.mainstein.audwyn.ui.MainActivity
import java.time.Duration
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowBuild

/** A socket that fails in a way no document mentions. */
@org.robolectric.annotation.Implements(BluetoothSocket::class)
class OddSocket : org.robolectric.shadows.ShadowBluetoothSocket() {
    @org.robolectric.annotation.Implementation public override fun connect() { odd?.let { throw it }; super.connect() }
    companion object { @Volatile var odd: RuntimeException? = null }
}

/** AirPods on a phone that opens their controls, on one that doesn't, and on one that nobody knows about yet. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w400dp-h4000dp-mdpi", shadows = [ServiceDevice::class])
class AirPodsPhoneTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val main = shadowOf(android.os.Looper.getMainLooper())
    private val core = Core.get(app)
    private val adapter = app.getSystemService(BluetoothManager::class.java).adapter
    private val music = Shadow.newInstanceOf(BluetoothA2dp::class.java)
    private val key = "AA:BB:CC:DD:EE:0F"
    private val device: BluetoothDevice = adapter.getRemoteDevice(key)
    private val pods = FakeAirPods()
    private var screen: ActivityScenario<MainActivity>? = null
    private val real = ClassicL2cap.open
    private var asked = 0

    private val headset get() = core.monitor.headset.value

    @Before fun fresh() {
        // Up to Android 11 it starts with the app: nobody has to allow it there.
        core.monitor.stop(); core.monitor.appleOpened = false
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        shadowOf(adapter).setProfileProxy(BluetoothProfile.A2DP, music)
        core.store.update { AppState(onboarded = true, disclaimerAccepted = true, seenVersion = BuildConfig.VERSION_CODE) }
        shadowOf(device).setName("Alex's AirPods Pro")
        shadowOf(device).setUuids(arrayOf(ParcelUuid(AirPodsControl.SERVICE)))
        ClassicL2cap.open = { d, psm, service ->
            assertEquals(listOf(key, 0x1001, AirPodsControl.SERVICE), listOf(d.address, psm, service))
            asked++; pods.open()
        }
        ServiceDevice.open = { throw AssertionError("RFCOMM isn't for AirPods") }
    }

    @After fun off() { screen?.close(); core.monitor.stop(); ClassicL2cap.open = real; ServiceDevice.open = { ServiceDevice.taken() } }

    private fun phone(maker: String) = ShadowBuild.setManufacturer(maker)
    private fun connect(arrive: Boolean = false) {
        if (arrive) { core.monitor.start(); main.idle() }
        shadowOf(music).addDevice(device, BluetoothProfile.STATE_CONNECTED)
        if (arrive) {
            app.sendBroadcast(Intent(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED).putExtra(BluetoothDevice.EXTRA_DEVICE, device).putExtra(BluetoothProfile.EXTRA_STATE, BluetoothProfile.STATE_CONNECTED))
            main.idle()
        }
    }
    private fun open() { screen = ActivityScenario.launch(MainActivity::class.java); main.idle() }

    private fun until(what: String, ms: Long = 12_000, ok: () -> Boolean) {
        val end = System.nanoTime() + ms * 1_000_000
        while (true) {
            main.idle()
            if (ok()) return
            assertTrue("$what: $headset, set ${pods.set}, opened ${pods.opened}, ${core.monitor.log.snapshot()}", System.nanoTime() < end)
            Thread.sleep(20)
        }
    }
    private fun text(id: Int, vararg a: Any) = app.getString(id, *a)
    private fun there(id: Int, vararg a: Any) = compose.onAllNodes(hasText(text(id, *a), substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun button(label: String, role: Role = Role.RadioButton) = compose.onNode(hasText(label) and SemanticsMatcher.expectValue(SemanticsProperties.Role, role))

    /** A broadcast of AirPods Pro 2 (USB-C) nearby: left 80, right 100, case 50 %. */
    private fun broadcast(model: Int = 0x2420) {
        val data = byteArrayOf(0xFF.toByte(), 0x4C, 0, 7, 0x19, 1, (model shr 8).toByte(), model.toByte(), 0x22, 0xA8.toByte(), 0x65) + ByteArray(19)
        val record = android.bluetooth.le.ScanRecord::class.java.getDeclaredMethod("parseFromBytes", ByteArray::class.java).invoke(null, byteArrayOf(data.size.toByte()) + data) as android.bluetooth.le.ScanRecord
        @Suppress("DEPRECATION") val result = android.bluetooth.le.ScanResult(adapter.getRemoteDevice("11:22:33:44:55:66"), record, -50, 0)
        scans().single().onScanResult(1, result)
        main.idle()
    }
    private fun scans() = shadowOf(adapter.bluetoothLeScanner).scanCallbacks

    @Test fun everythingWorksWhereThePhoneCanDoIt() {
        phone("OnePlus"); connect(); open()
        until("connected") { headset?.brand?.model != null && !headset!!.linking }
        headset!!.brand!!.let {
            assertEquals(listOf(99, 100, 17, NoiseMode.ANC, true), listOf(it.left, it.right, it.case, it.noise, it.wearTrusted))
            assertEquals(NoiseMode.entries, it.noiseModes)
        }
        assertEquals(AirPodsControl.NAME, headset!!.link)
        compose.waitForIdle()
        assertTrue(there(R.string.connected) && compose.onAllNodes(hasText("AirPods Pro 2 (USB-C)", substring = true)).fetchSemanticsNodes().isNotEmpty())
        assertFalse("the permission for the battery isn't needed", there(R.string.airpods_battery)); assertFalse(there(R.string.apple_controls))
        for ((label, sent, mode) in listOf(Triple(R.string.noise_adaptive, "0D 04 00 00 00", NoiseMode.ADAPTIVE), Triple(R.string.transparency, "0D 03 00 00 00", NoiseMode.TRANSPARENCY), Triple(R.string.off, "0D 01 00 00 00", NoiseMode.OFF))) {
            compose.onAllNodes(hasText(text(label)) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))[0].performClick()
            until(text(label)) { pods.set.lastOrNull() == sent && headset?.brand?.noise == mode }
        }
        Thread.sleep(200); main.idle(); compose.waitForIdle()
        assertFalse(headset!!.brand!!.noiseKept)
        // What is set once and left alone comes at a tap.
        assertFalse(there(R.string.label_cycle)); compose.onNode(hasText(text(R.string.more_settings))).performClick(); main.idleFor(Duration.ofSeconds(1)); compose.waitForIdle()
        // Off is one of the four modes to go through here already: Transparency, Adaptive and ANC are on.
        button("ANC", Role.Checkbox).assertIsOn(); button(text(R.string.off), Role.Checkbox).assertIsOff().performClick()
        until("four") { pods.set.last() == "1A 0F 00 00 00" }; compose.waitForIdle()
        for (l in listOf(text(R.string.off), text(R.string.transparency))) { button(l, Role.Checkbox).performClick(); main.idle(); compose.waitForIdle() }
        until("two") { pods.set.last() == "1A 0A 00 00 00" }; compose.waitForIdle()
        val before = pods.set.size
        button("ANC", Role.Checkbox).performClick(); main.idle(); Thread.sleep(300); main.idle()
        assertEquals("the last two stay", before, pods.set.size)
        button(text(R.string.label_less_noise)).performClick(); until("strength") { pods.set.last() == "2E 64 00 00 00" }
        compose.waitForIdle(); button(text(R.string.label_less_noise)).assertIsSelected()
        // In the simple view only what is used every day.
        assertTrue(there(R.string.label_press_speed))
        core.store.update { it.copy(basic = true) }; main.idle(); compose.waitForIdle()
        assertFalse(there(R.string.label_press_speed) || there(R.string.more_settings)); assertTrue(there(R.string.label_talk))
        // Neither their owner nor a serial number is in the report.
        val log = core.monitor.log.snapshot().joinToString("\n")
        assertFalse(log, "Alex" in log || "S3R" in log || "53 33 52" in log); assertTrue(log, Regex("AirPods message .*1D .*not kept").containsMatchIn(log))
        assertEquals(1, asked)
        assertFalse("nothing to remember on a phone that is known", core.store.state.value.appleLink)
    }

    @Test fun lostControlsLeaveTheBatteryToTheBroadcasts() {
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_SCAN); shadowOf(adapter).setState(android.bluetooth.BluetoothAdapter.STATE_ON)
        val delays = RetryPlan.DELAYS_MS.copyOf(); RetryPlan.DELAYS_MS.fill(50)
        try {
            phone("OnePlus"); connect(); core.monitor.start()
            until("connected") { headset?.brand?.model != null && !headset!!.linking }
            assertTrue("nobody listens to broadcasts now", scans().isEmpty())
            ClassicL2cap.open = { _, _, _ -> ServiceDevice.taken() }
            pods.drop()
            until("lost", 20_000) { headset!!.lost }
            assertEquals(null, headset!!.brand!!.left)
            broadcast()
            headset!!.brand!!.let {
                assertEquals(listOf(80, 100, 50), listOf(it.left, it.right, it.case))
                assertEquals("AirPods Pro 2 (USB-C)", it.model); assertFalse("anyone can send these", it.wearTrusted)
                assertEquals(NoiseMode.entries, it.noiseModes); assertNull(headset!!.switchable)
            }
            assertTrue(headset!!.canRetry)
            ClassicL2cap.open = { _, _, _ -> pods.open() }
            core.monitor.reconnect(); until("back") { headset!!.brand?.protocol == AirPodsControl.NAME && headset!!.brand?.left == 99 }
            assertTrue(scans().isEmpty())
        } finally { delays.copyInto(RetryPlan.DELAYS_MS) }
    }

    @Test fun anUnknownPhoneIsLeftAloneUntilAsked() {
        phone("samsung"); connect(); open()
        until("left alone") { headset?.link == HeadsetMonitor.APPLE_UNTRIED }
        assertEquals(0, asked)
        assertFalse(headset!!.canRetry)
        compose.waitForIdle()
        assertTrue(there(R.string.apple_controls_text) && there(R.string.airpods_battery) && there(R.string.apple_noise_needs))
        compose.onNode(hasText(text(R.string.apple_try))).performClick()
        until("tried") { headset?.brand?.model != null }
        compose.waitForIdle()
        assertFalse(there(R.string.apple_controls)); assertFalse(there(R.string.airpods_battery))
        assertEquals(1, asked)
        // From now on without asking, but only on this phone.
        assertTrue(core.store.state.value.appleLink)
        val backup = Backup.export(core.store.state.value)
        assertFalse(Backup.restore(backup)!!.appleLink); assertTrue(Backup.restore(backup, core.store.state.value)!!.appleLink)
    }

    @Test fun aPhoneThatCantSaysSo() {
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_SCAN); shadowOf(adapter).setState(android.bluetooth.BluetoothAdapter.STATE_ON)
        ClassicL2cap.open = { _, _, _ -> asked++; ServiceDevice.taken() }
        phone("samsung"); connect(); open()
        until("left alone") { headset?.link == HeadsetMonitor.APPLE_UNTRIED }
        broadcast(); assertEquals(80, headset!!.brand!!.left)
        compose.waitForIdle()
        compose.onNode(hasText(text(R.string.apple_try))).performClick()
        until("refused") { headset?.link == HeadsetMonitor.APPLE_REFUSED }
        assertEquals("once more after a moment", 2, asked)
        compose.waitForIdle()
        assertTrue(there(R.string.apple_controls_refused)); assertFalse(core.store.state.value.appleLink)
        // The battery is still read, and nobody is asked for a permission that is there.
        broadcast(); assertEquals(80, headset!!.brand!!.left); assertFalse(there(R.string.airpods_battery))
        assertEquals(AirPodsParser.PROTOCOL, headset!!.brand!!.protocol)
        // The next time they connect, the phone isn't bothered with it again, but can be.
        shadowOf(music).removeDevice(device); core.monitor.refresh(); main.idle(); assertNull(headset)
        connect(); core.monitor.refresh(); until("left alone again") { headset?.link == HeadsetMonitor.APPLE_UNTRIED }
        assertEquals(2, asked)
        ClassicL2cap.open = { _, _, _ -> asked++; pods.open() }
        core.monitor.tryApple(); until("opened") { headset?.brand?.model != null }; assertTrue(core.store.state.value.appleLink)
        // Once it worked, it is tried from then on.
        shadowOf(music).removeDevice(device); core.monitor.refresh(); main.idle()
        connect(); core.monitor.refresh(); until("by itself") { headset?.brand?.protocol == AirPodsControl.NAME }; assertEquals(4, asked)
    }

    /** Should the try itself end the connection, they come back without being tried again and again. */
    @Test fun oneTryStaysOneTry() {
        phone("samsung"); connect(); open()
        until("left alone") { headset?.link == HeadsetMonitor.APPLE_UNTRIED }
        ClassicL2cap.open = { _, _, _ ->
            asked++
            shadowOf(music).removeDevice(device); android.os.Handler(android.os.Looper.getMainLooper()).post { core.monitor.refresh() }
            ServiceDevice.taken()
        }
        core.monitor.tryApple(); until("gone") { headset == null }
        val before = asked
        connect(); core.monitor.refresh(); until("left alone again") { headset?.link == HeadsetMonitor.APPLE_UNTRIED }
        assertEquals(before, asked)
    }

    /** What isn't public can fail in ways that are not written down. */
    @Config(shadows = [ServiceDevice::class, OddSocket::class]) @Test fun whateverAndroidThrowsMeansNo() {
        OddSocket.odd = SecurityException("not for apps")
        try {
            phone("OnePlus"); connect(); core.monitor.start()
            until("gave up") { headset?.link == "No control protocol answered" }
        } finally { OddSocket.odd = null }
    }

    /** Older than the permission for broadcasts, and than any Android that is known to open them. */
    @Config(sdk = [28]) @Test fun anOldPhoneCanTryToo() {
        connect(); open()
        until("left alone") { headset?.link == HeadsetMonitor.APPLE_UNTRIED }
        compose.waitForIdle(); assertTrue(there(R.string.apple_controls_text)); assertFalse(there(R.string.airpods_battery))
        compose.onNode(hasText(text(R.string.apple_try))).performClick()
        until("opened") { headset?.brand?.noise == NoiseMode.ANC }; assertEquals(1, asked)
    }

    @Test fun aPhoneThatShouldButDoesntOffersAnotherTry() {
        ClassicL2cap.open = { _, _, _ -> throw java.io.IOException("no L2CAP sockets on this Android") }
        phone("OnePlus"); connect(); open()
        until("gave up") { headset?.link == "No control protocol answered" }
        assertTrue(headset!!.canRetry && !headset!!.busy)
        compose.waitForIdle(); assertTrue(there(R.string.controls_not_connected) && there(R.string.apple_noise_needs))
        ClassicL2cap.open = { _, _, _ -> pods.open() }
        core.monitor.reconnect(); until("back") { headset!!.brand?.noise == NoiseMode.ANC }
    }

    // The right sound

    private fun db() = AutoEqDb.get(app)

    @Test fun everyMeasurementExists() {
        for (m in AppleModel.entries) m.measured?.let { assertNotNull(it, db().find(it)) }
    }

    @Test fun theExactModelBringsItsOwnSound() {
        phone("OnePlus"); connect(); open()
        val pro1 = db().match("Alex's AirPods Pro")!!
        assertEquals("Apple AirPods Pro", pro1.name)
        until("known") { core.store.state.value.devices[key]?.exact != null }
        core.store.state.value.devices[key]!!.let {
            val pro2 = db().find("Apple AirPods Pro 2 (ANC mode)")!!
            assertEquals(listOf(pro2.name, PresetRef(PresetKind.AUTOEQ, pro2.name), pro2.curve, "AirPods Pro 2 (USB-C)"), listOf(it.model, it.preset, it.custom, it.exact))
        }
        // The user goes back to the other one: that is the last word.
        core.store.updateDevice(key) { it.withModel(pro1, null) }
        core.monitor.refresh(); main.idleFor(Duration.ofSeconds(5))
        assertEquals(pro1.name, core.store.state.value.devices[key]!!.model)
    }

    @Test fun whatTheUserChoseStays() {
        val (old, new) = db().find("Apple AirPods Pro")!! to db().find("Apple AirPods Pro 2 (ANC mode)")!!
        val auto = DeviceProfile(name = "AirPods Pro").withModel(old, null)
        fun after(p: DeviceProfile) = p.refined("AirPods Pro 2", new, old)
        assertEquals(new.name, after(auto).preset.name)
        assertFalse(after(auto.copy(eqEnabled = false)).eqEnabled)
        val vocal = PresetRef(PresetKind.BUILTIN, "Vocal")
        after(auto.copy(preset = vocal, appPresets = mapOf("a" to auto.preset, "b" to vocal))).let {
            assertEquals(listOf(vocal, new.name), listOf(it.preset, it.model))
            assertEquals(mapOf("a" to PresetRef(PresetKind.AUTOEQ, new.name), "b" to vocal), it.appPresets)
        }
        for (p in listOf(auto.withModel(db().find("Sony WF-1000XM5") ?: db().entries.first(), old.curve), auto.copy(measurement = "x"))) assertEquals(p.copy(exact = "AirPods Pro 2"), after(p))
        assertEquals("not measured yet", auto.copy(exact = "AirPods Pro 3"), auto.refined("AirPods Pro 3", null, old))
        // One that no name was found for starts like a new one.
        assertEquals(new.name, DeviceProfile(name = "Alex").refined("AirPods Pro 2", new, null).preset.name)
    }

    // Talking

    @Test fun theMusicStepsBackWhileTheWearerTalks() {
        val audio = shadowOf(app.getSystemService(AudioManager::class.java))
        val talking = MutableStateFlow(false)
        var playing = true
        val job = core.scope.launch { SpeechDuck(app) { playing }.follow(talking) }
        main.idle(); assertNull(audio.lastAudioFocusRequest)
        talking.value = true; main.idle()
        assertEquals(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK, audio.lastAudioFocusRequest.audioFocusRequest.focusGain); assertNull(audio.lastAbandonedAudioFocusRequest)
        val mine = audio.lastAudioFocusRequest.audioFocusRequest
        talking.value = false; main.idle(); assertTrue(audio.lastAbandonedAudioFocusRequest === mine)
        // The end got lost.
        audio.setLastAbandoned(null)
        talking.value = true; main.idleFor(Duration.ofMillis(SpeechDuck.LONGEST_MS - 1000)); assertNull(audio.lastAbandonedAudioFocusRequest)
        main.idleFor(Duration.ofSeconds(2)); assertTrue(audio.lastAbandonedAudioFocusRequest === mine)
        job.cancel(); main.idle()
    }

    private fun org.robolectric.shadows.ShadowAudioManager.setLastAbandoned(r: Any?) =
        org.robolectric.shadows.ShadowAudioManager::class.java.getDeclaredField("lastAbandonedAudioFocusRequest").apply { isAccessible = true }.set(this, r)
}

/** Android's own Bluetooth sockets, as each version really builds them. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [28, 35, 36])
class ClassicL2capTest {
    @Test fun aSocketForTheirChannel() {
        shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>()).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        val device = android.bluetooth.BluetoothAdapter.getDefaultAdapter().getRemoteDevice("AA:BB:CC:DD:EE:0F")
        val s = ClassicL2cap.create(device, 0x1001, AirPodsControl.SERVICE)
        fun field(name: String) = BluetoothSocket::class.java.getDeclaredField(name).apply { isAccessible = true }.get(s)
        assertEquals(listOf(3, 0x1001, true, true), listOf(field("mType"), field("mPort"), field("mAuth"), field("mEncrypt")))
        assertTrue(s.remoteDevice === device)
    }

    @Test fun shapesItWasNeverMeantFor() {
        val device = android.bluetooth.BluetoothAdapter.getDefaultAdapter().getRemoteDevice("AA:BB:CC:DD:EE:0F")
        val int = Int::class.java; val bool = Boolean::class.java; val dev = BluetoothDevice::class.java
        fun args(vararg t: Class<*>) = ClassicL2cap.arguments(arrayOf(*t), device, 0x1001, AirPodsControl.SERVICE)?.toList()
        assertEquals(listOf(3, -1, true, true, device, 0x1001, ParcelUuid(AirPodsControl.SERVICE)), args(int, int, bool, bool, dev, int, ParcelUuid::class.java))
        assertEquals(listOf(device, 3, true, true, 0x1001, ParcelUuid(AirPodsControl.SERVICE), false, false), args(dev, int, bool, bool, int, ParcelUuid::class.java, bool, bool))
        assertNull("a copy", args(BluetoothSocket::class.java)); assertNull(args(int, bool, bool, int)); assertNull(args(dev, int, bool, bool, int, String::class.java))
        assertNull("something new", args(dev, int, bool, bool, int, ParcelUuid::class.java, Array<Any>::class.java)); assertNull(args(dev, int, bool, bool, bool, int, ParcelUuid::class.java))
    }

    /** Should only the longest one be left one day, it says the same. */
    @Test fun allOfThemMeanTheSame() {
        shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>()).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        val device = android.bluetooth.BluetoothAdapter.getDefaultAdapter().getRemoteDevice("AA:BB:CC:DD:EE:0F")
        val fields = BluetoothSocket::class.java.declaredFields.filter { !java.lang.reflect.Modifier.isStatic(it.modifiers) && (it.type.isPrimitive || it.type == String::class.java) && "Time" !in it.name && "Latency" !in it.name && "socketName" !in it.name.lowercase().replace("name", "Name") }
        val made = BluetoothSocket::class.java.declaredConstructors.mapNotNull { c ->
            ClassicL2cap.arguments(c.parameterTypes, device, 0x1001, AirPodsControl.SERVICE)?.let { a -> c.apply { isAccessible = true }.newInstance(*a) }
        }
        assertTrue("${made.size}", made.size >= 2)
        val values = made.map { s -> fields.associate { it.name to it.apply { isAccessible = true }.get(s) } }
        values.forEach { assertEquals(values.first(), it) }
    }
}
