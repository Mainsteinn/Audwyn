package dev.mainstein.audwyn

import android.Manifest
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothSocket
import android.content.Intent
import android.os.ParcelUuid
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.mainstein.audwyn.bt.Brands
import dev.mainstein.audwyn.bt.HuaweiBuds
import dev.mainstein.audwyn.bt.NoiseMode
import dev.mainstein.audwyn.bt.SoundcoreBuds
import dev.mainstein.audwyn.data.AppState
import dev.mainstein.audwyn.ui.MainActivity
import java.time.Duration
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers

/** HONOR Earbuds 3 Pro as their owner described them: whatever comes with a mode is their strength from then on. */
class FakeHonorBuds {
    @Volatile var mode = 1
    @Volatile var strength = 2
    val set = CopyOnWriteArrayList<String>()

    fun open(): BluetoothSocket = Shadow.newInstanceOf(BluetoothSocket::class.java).also { s ->
        val from = shadowOf(s).outputStreamSink
        val to = shadowOf(s).inputStreamFeeder
        thread(isDaemon = true) {
            runCatching {
                while (true) {
                    while (from.read().also { if (it < 0) return@thread } != 0x5A) Unit
                    val length = (from.read() shl 8) or from.read()
                    val rest = ByteArray(length + 2).also { b -> b.indices.forEach { b[it] = from.read().toByte() } }
                    val command = (rest[1].toInt() and 0xFF shl 8) or (rest[2].toInt() and 0xFF)
                    val answer = when (command) {
                        0x0108 -> listOf(1 to byteArrayOf(80), 2 to byteArrayOf(80, 83, 61), 3 to byteArrayOf(0, 0, 0))
                        0x2B25 -> listOf(1 to byteArrayOf(1), 2 to byteArrayOf(1))
                        0x2B2A -> listOf(1 to byteArrayOf(if (mode == 1) strength.toByte() else 0, mode.toByte()))
                        0x2B04 -> { mode = rest[5].toInt(); strength = rest[6].toInt() and 0xFF; set += "%02X%02X".format(rest[5], rest[6]); listOf(2 to byteArrayOf(0)) }
                        else -> continue
                    }
                    to.write(HuaweiBuds.packet(command, answer)); to.flush()
                }
            }
        }
    }
}

/** What owners of a pair of earbuds and a speaker reported about 1.20.2, on a whole phone. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w400dp-h3000dp-mdpi", shadows = [ServiceDevice::class])
class Issues1210Test {
    @get:Rule val compose = createEmptyComposeRule()
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val main = shadowOf(android.os.Looper.getMainLooper())
    private val core = Core.get(app)
    private val adapter = app.getSystemService(BluetoothManager::class.java).adapter
    private val music = Shadow.newInstanceOf(BluetoothA2dp::class.java)
    private val device: BluetoothDevice = adapter.getRemoteDevice("AA:BB:CC:DD:EE:1F")
    private var screen: ActivityScenario<MainActivity>? = null
    private val opened = AtomicInteger()
    private val headset get() = core.monitor.headset.value

    @Before fun fresh() {
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        shadowOf(adapter).setProfileProxy(BluetoothProfile.A2DP, music)
        core.store.update { AppState(onboarded = true, disclaimerAccepted = true, seenVersion = BuildConfig.VERSION_CODE) }
        ServiceDevice.open = { opened.incrementAndGet(); ServiceDevice.taken() }
    }
    @After fun off() { screen?.close(); core.monitor.stop(); shadowOf(device).setBluetoothClass(null); ServiceDevice.open = { ServiceDevice.taken() } }

    private fun named(name: String?, vararg services: UUID) { shadowOf(device).setName(name); shadowOf(device).setUuids(services.map(::ParcelUuid).toTypedArray()) }
    private fun send(action: String, more: Intent.() -> Unit = {}) { app.sendBroadcast(Intent(action).putExtra(BluetoothDevice.EXTRA_DEVICE, device).apply(more)); main.idle() }
    private fun state(v: Int) = send(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED) { putExtra(BluetoothProfile.EXTRA_STATE, v) }
    private fun connect() { shadowOf(music).addDevice(device, BluetoothProfile.STATE_CONNECTED); core.monitor.start(); main.idle(); state(BluetoothProfile.STATE_CONNECTED); main.idleFor(Duration.ofSeconds(5)) }
    private fun disconnect() { shadowOf(music).removeDevice(device); state(BluetoothProfile.STATE_DISCONNECTED) }
    private fun until(what: String, ok: () -> Boolean) {
        val end = System.nanoTime() + 12_000_000_000
        while (true) { main.idle(); if (ok()) return; assertTrue("$what: $headset ${core.store.state.value.devices}", System.nanoTime() < end); Thread.sleep(20) }
    }
    private fun there(id: Int) = compose.onAllNodes(hasText(app.getString(id), substring = true)).fetchSemanticsNodes().isNotEmpty()

    @Test fun theStrengthOutlivesTheConnection() {
        val buds = FakeHonorBuds()
        named("HONOR Earbuds 3 Pro", HuaweiBuds().uuids.single())
        ServiceDevice.open = { buds.open() }
        connect()
        until("connected") { headset?.brand?.run { noise == NoiseMode.ANC && inEar == true && wearTrusted } == true }
        until("remembered") { core.store.state.value.devices[device.address]?.noiseStrength == 2 }
        core.monitor.setNoise(NoiseMode.OFF)
        until("off") { buds.set.size == 1 && headset?.brand?.noise == NoiseMode.OFF }
        disconnect(); until("gone") { headset == null }
        // A new day: they are off, tell no strength, and still get theirs.
        connect()
        until("again") { headset?.brand?.noise == NoiseMode.OFF }
        core.monitor.setNoise(NoiseMode.TRANSPARENCY)
        until("transparency") { buds.set.size == 2 }
        core.monitor.setNoise(NoiseMode.ANC)
        until("on") { buds.set.size == 3 && headset?.brand?.noise == NoiseMode.ANC }
        assertEquals(listOf("0002", "0202", "0102"), buds.set)
        // Changed in HONOR's app meanwhile: the new one counts.
        disconnect(); until("gone") { headset == null }
        buds.strength = 0
        connect(); until("new one") { core.store.state.value.devices[device.address]?.noiseStrength == 0 }
    }

    private val speaker = arrayOf(UUID.fromString("0000110b-0000-1000-8000-00805f9b34fb"), Brands.TRIBIT_SPEAKER, UUID.fromString("0cf19831-fa08-4553-3680-3383357b3119"))
    private fun leftAlone(why: String) {
        until(why) { headset?.headphones == false && headset!!.link == "Not headphones: left alone" }
        until("set up") { core.store.state.value.devices[device.address]?.name?.isNotEmpty() == true }
        assertFalse(why, core.store.state.value.devices.getValue(device.address).eqEnabled)
        main.idleFor(Duration.ofSeconds(20)); Thread.sleep(200); main.idle()
        assertEquals(why, 0, opened.get())
        assertFalse(headset!!.canRetry || headset!!.linking)
    }

    @Test fun aSpeakerThatSaysItIsAHeadsetIsLeftAlone() {
        shadowOf(device).setBluetoothClass(ReflectionHelpers.callConstructor(BluetoothClass::class.java, ReflectionHelpers.ClassParameter.from(Int::class.javaPrimitiveType, 0x240404)))
        shadowOf(device).setBatteryLevel(70); named("Tribit StormBox Micro 2", *speaker)
        connect(); leftAlone("by its name")
        screen = ActivityScenario.launch(MainActivity::class.java); main.idle(); compose.waitForIdle()
        compose.onNode(hasText("70%")).assertExists()
        for (t in listOf(R.string.tile_noise, R.string.controls_not_connected, R.string.not_available_for_this_model_yet)) assertFalse(app.getString(t), there(t))
    }

    @Test fun alsoUnderAnotherName() { named("Kitchen", *speaker); connect(); leftAlone("by its service") }

    @Test fun alsoWhenTheNameComesLate() {
        named(null); shadowOf(music).addDevice(device, BluetoothProfile.STATE_CONNECTED)
        core.monitor.start(); main.idle(); state(BluetoothProfile.STATE_CONNECTED); main.idleFor(Duration.ofSeconds(1))
        assertTrue(headset!!.headphones)
        named("StormBox Micro 2"); send(BluetoothDevice.ACTION_NAME_CHANGED)
        leftAlone("once it has a name")
    }

    @Test fun headphonesOfTheSameBrandStayHeadphones() {
        for (n in listOf("Tribit QuietPlus 71", "Tribit XFree Go", "Tribit FlyBuds C1", "soundcore Space One")) assertTrue(n, Brands.isHeadphones(0x0404, n))
        for (n in listOf("Tribit StormBox Blast", "TRIBIT XSound Go", "MaxSound Plus")) assertFalse(n, Brands.isHeadphones(0x0404, n))
        assertFalse(SoundcoreBuds.isControlService(Brands.TRIBIT_SPEAKER))
        assertTrue(SoundcoreBuds.isControlService(UUID.fromString("0cf12d31-fac3-4553-bd80-d6832e7b3035")))
    }
}
