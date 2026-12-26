package dev.mainstein.audwyn

import android.Manifest
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.os.ParcelUuid
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.mainstein.audwyn.bt.HeadsetMonitor
import dev.mainstein.audwyn.bt.NoiseMode
import dev.mainstein.audwyn.bt.OppoBuds
import dev.mainstein.audwyn.bt.QualcommGaia
import dev.mainstein.audwyn.bt.RetryPlan
import dev.mainstein.audwyn.data.AppState
import dev.mainstein.audwyn.data.BatteryMath
import dev.mainstein.audwyn.data.DeviceProfile
import dev.mainstein.audwyn.service.LowBatteryWatch
import dev.mainstein.audwyn.ui.MainActivity
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow

/** The whole phone: earbuds that are connected, Audwyn on screen, and the phone's own app that wants the same controls. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w400dp-h3000dp-mdpi", shadows = [ServiceDevice::class])
class PhoneTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val main = shadowOf(android.os.Looper.getMainLooper())
    private val core = Core.get(app)
    private val adapter = app.getSystemService(BluetoothManager::class.java).adapter
    private val music = Shadow.newInstanceOf(BluetoothA2dp::class.java)
    private val device: BluetoothDevice = adapter.getRemoteDevice("AA:BB:CC:DD:EE:0F")
    private val buds = FakeOnePlusBuds()
    private var screen: ActivityScenario<MainActivity>? = null

    private val headset get() = core.monitor.headset.value

    @Before fun fresh() {
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        shadowOf(adapter).setProfileProxy(BluetoothProfile.A2DP, music)
        core.store.update { AppState(onboarded = true, disclaimerAccepted = true, seenVersion = BuildConfig.VERSION_CODE) }
        named("OnePlus Buds 3", OppoBuds.UUID_VENDOR)
        ServiceDevice.open = { buds.open() }
    }

    @After fun off() { screen?.close(); core.monitor.stop(); ServiceDevice.open = { ServiceDevice.taken() } }

    private fun named(name: String?, vararg services: java.util.UUID) {
        shadowOf(device).setName(name)
        shadowOf(device).setUuids(services.map(::ParcelUuid).toTypedArray())
    }

    /** They were connected already, or [arrive] now. */
    private fun connect(arrive: Boolean = false) {
        if (arrive) { core.monitor.start(); main.idle() }
        shadowOf(music).addDevice(device, BluetoothProfile.STATE_CONNECTED)
        if (arrive) send(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED) { putExtra(BluetoothProfile.EXTRA_STATE, BluetoothProfile.STATE_CONNECTED) }
    }
    private fun send(action: String, more: Intent.() -> Unit = {}) { app.sendBroadcast(Intent(action).putExtra(BluetoothDevice.EXTRA_DEVICE, device).apply(more)); main.idle() }

    private fun open() { screen = ActivityScenario.launch(MainActivity::class.java); main.idle() }
    private fun leave() { screen!!.moveToState(Lifecycle.State.CREATED); main.idle(); assertFalse(core.foreground.value) }
    private fun back() { screen!!.moveToState(Lifecycle.State.RESUMED); main.idle(); assertTrue(core.foreground.value) }

    /** The link works in the background at its own pace; the screen follows on the main thread. */
    private fun until(what: String, ms: Long = 12_000, ok: () -> Boolean) {
        val end = System.nanoTime() + ms * 1_000_000
        while (true) {
            main.idle()
            if (ok()) return
            assertTrue("$what: $headset, set ${buds.set}, opened ${buds.opened}", System.nanoTime() < end)
            Thread.sleep(20)
        }
    }
    private fun text(id: Int) = app.getString(id)
    private fun there(id: Int) = compose.onAllNodes(hasText(text(id), substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun button(label: String) = compose.onNode(hasText(label) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
    private fun installPhonesOwnApp() = shadowOf(app.packageManager).installPackage(
        PackageInfo().apply { packageName = "com.oplus.melody"; applicationInfo = ApplicationInfo().also { it.packageName = packageName; it.nonLocalizedLabel = "Wireless Earphones"; it.enabled = true } },
    )

    @Test fun theButtonsSwitchTheEarbuds() {
        connect(); open()
        until("connected") { headset?.brand?.noise == NoiseMode.OFF && !headset!!.linking }
        compose.waitForIdle()
        for ((label, sent, mode) in listOf(
            Triple("ANC", "01 01 02", NoiseMode.ANC),
            Triple(text(R.string.transparency), "01 01 04", NoiseMode.TRANSPARENCY),
            Triple(text(R.string.off), "01 01 01", NoiseMode.OFF),
        )) {
            button(label).assertIsEnabled().performClick()
            until(label) { buds.set.lastOrNull() == sent && headset?.brand?.noise == mode }
            compose.waitForIdle()
            button(label).assertIsSelected()
        }
        assertEquals(3, buds.set.size)
        assertFalse(there(R.string.noise_kept))
        assertEquals(1, buds.opened.get())
    }

    @Test fun earbudsInTheHandSayNo() {
        buds.worn = false
        connect(); open()
        until("connected") { headset?.brand?.noise == NoiseMode.OFF && !headset!!.linking }
        compose.waitForIdle()
        button("ANC").performClick()
        until("refused") { headset?.brand?.noiseKept == true }
        compose.waitForIdle()
        button(text(R.string.off)).assertIsSelected()
        assertTrue(there(R.string.noise_kept))
    }

    @Test fun thePhonesOwnAppGetsThemWhileAudwynIsAway() {
        installPhonesOwnApp()
        connect(); open()
        until("connected") { headset?.brand?.noise != null }
        val first = buds.socket!!
        assertTrue(first.isConnected)
        leave()
        main.idleFor(Duration.ofSeconds(2)); assertTrue("only a glance", first.isConnected)
        main.idleFor(Duration.ofSeconds(2))
        until("let go") { !first.isConnected }
        assertEquals(HeadsetMonitor.HELD, headset!!.link)
        assertNull(headset!!.brand)
        // Nothing takes them back in the meantime.
        main.idleFor(Duration.ofMinutes(5)); Thread.sleep(300); main.idle()
        assertEquals(1, buds.opened.get())
        back()
        until("again") { headset?.brand?.noise != null }
        assertEquals(2, buds.opened.get())
    }

    @Test fun onOtherPhonesAudwynKeepsThem() {
        connect(); open()
        until("connected") { headset?.brand?.noise != null }
        leave()
        main.idleFor(Duration.ofMinutes(1))
        assertTrue(buds.socket!!.isConnected)
        assertEquals(NoiseMode.OFF, headset!!.brand!!.noise)
    }

    @Test fun openingAudwynAgainTriesAgain() {
        ServiceDevice.open = { ServiceDevice.taken() }
        connect(); open()
        until("busy") { headset?.busy == true && !headset!!.linking }
        compose.waitForIdle()
        assertTrue(there(R.string.controls_busy))
        // The other app is closed.
        ServiceDevice.open = { buds.open() }
        leave(); assertEquals(0, buds.opened.get())
        back()
        until("free") { headset?.brand?.noise != null }
        assertFalse(headset!!.busy)
        compose.waitForIdle()
        assertFalse(there(R.string.controls_busy))
        button("ANC").assertIsEnabled()
    }

    @Test fun thePhonesOwnAppIsNamedAndNoticedWhenItLetsGo() {
        installPhonesOwnApp()
        ServiceDevice.open = { ServiceDevice.taken() }
        connect(); open()
        until("busy") { headset?.busy == true && !headset!!.linking }
        compose.waitForIdle()
        assertTrue(compose.onAllNodes(hasText(app.getString(R.string.controls_busy_app, "Wireless Earphones"))).fetchSemanticsNodes().isNotEmpty())
        compose.onNode(hasText(text(R.string.app_info))).performClick()
        assertEquals("package:com.oplus.melody", shadowOf(app).nextStartedActivity.dataString)
        // It was left a moment ago and lets go now: nobody has to press anything.
        ServiceDevice.open = { buds.open() }
        main.idleFor(Duration.ofSeconds(6))
        until("connected") { headset?.brand?.noise != null }
        assertFalse(headset!!.busy)
        // And that was the last try: a link that works is left alone.
        main.idleFor(Duration.ofSeconds(60)); Thread.sleep(300); main.idle()
        assertEquals(1, buds.opened.get())
    }

    @Test fun aNameThatArrivesLateBringsTheControls() {
        named(null)
        ServiceDevice.open = { u -> if (u == OppoBuds.UUID_VENDOR) buds.open() else ServiceDevice.taken() }
        connect(); open()
        until("nothing known") { headset?.link == "No control protocol answered" }
        named("OnePlus Buds 3")
        send(BluetoothDevice.ACTION_NAME_CHANGED)
        until("connected") { headset?.brand?.noise != null }
        assertEquals("OnePlus Buds 3", headset!!.name)
    }

    /** As when they were only just paired: the name comes while the link still waits for the music. */
    @Test fun aNameThatArrivesWhileWaitingCounts() {
        named(null)
        ServiceDevice.open = { u -> if (u == OppoBuds.UUID_VENDOR) buds.open() else ServiceDevice.taken() }
        connect(arrive = true)
        main.idleFor(Duration.ofSeconds(1))
        named("OnePlus Buds 3")
        send(BluetoothDevice.ACTION_NAME_CHANGED)
        assertEquals("still waits", 0, buds.opened.get())
        main.idleFor(Duration.ofSeconds(4))
        until("connected") { headset?.brand?.noise != null }
        assertEquals(1, buds.opened.get())
    }

    @Test fun anotherAppStaysTheReasonWhenBluetoothLeHasNothing() {
        named("Moondrop Space Travel 2", QualcommGaia.UUID_GAIA)
        ServiceDevice.open = { ServiceDevice.taken() }
        connect(); core.monitor.start(); main.idle()
        until("Bluetooth LE") { shadowOf(device).bluetoothGatts.isNotEmpty() }
        assertTrue(headset!!.linking)
        // The LE side answers, but has no service for it.
        val gatt = shadowOf(shadowOf(device).bluetoothGatts.last())
        gatt.gattCallback.onConnectionStateChange(shadowOf(device).bluetoothGatts.last(), 0, BluetoothProfile.STATE_CONNECTED)
        gatt.gattCallback.onServicesDiscovered(shadowOf(device).bluetoothGatts.last(), 0)
        until("over") { !headset!!.linking }
        assertTrue(headset!!.busy)
        assertTrue(headset!!.canRetry)
    }

    @Test fun aRuleOutlivesALinkThatDrops() {
        core.store.update { it.copy(perAppEq = true) }
        core.store.updateDevice(device.address) { DeviceProfile(name = "Buds", appNoise = mapOf("music.app" to NoiseMode.ANC)) }
        connect(); open()
        until("connected") { headset?.switchable != null }
        core.onSession(1, "music.app", true)
        until("the app's mode") { buds.set.size == 1 && headset?.brand?.noise == NoiseMode.ANC }
        buds.drop()
        until("dropped") { headset!!.linking }
        compose.waitForIdle()
        button("ANC").assertIsNotEnabled()
        assertTrue(there(R.string.connecting_controls))
        // The music ends while they are out of reach: what was on before waits until they are back.
        core.onSession(1, "music.app", false)
        main.idleFor(Duration.ofSeconds(3))
        assertEquals(listOf("01 01 02"), buds.set)
        until("back") { buds.opened.get() == 2 && headset?.switchable != null }
        main.idleFor(Duration.ofSeconds(2))
        until("as before") { buds.set.size == 2 && headset?.brand?.noise == NoiseMode.OFF }
        assertEquals("01 01 01", buds.set.last())
        compose.waitForIdle()
        button(text(R.string.off)).assertIsEnabled().assertIsSelected()
        assertFalse(there(R.string.connecting_controls))
    }

    @Test fun theModeForConnectingWaitsForTheEars() {
        buds.worn = false
        core.store.updateDevice(device.address) { DeviceProfile(name = "Buds", connectNoise = NoiseMode.ANC) }
        connect(arrive = true)
        assertEquals("music goes first", 0, buds.opened.get())
        main.idleFor(Duration.ofSeconds(5))
        until("refused") { buds.set.size == 1 && headset?.brand?.noiseKept == true }
        main.idleFor(Duration.ofSeconds(30))
        assertEquals(1, buds.set.size)
        buds.wear(true)
        until("worn") { buds.set.size == 2 && headset?.brand?.noise == NoiseMode.ANC && !headset!!.brand!!.noiseKept }
        // Only once, whatever happens then.
        buds.wear(false); buds.wear(true)
        main.idleFor(Duration.ofSeconds(30)); Thread.sleep(300); main.idle()
        assertEquals(2, buds.set.size)
    }

    /** Earbuds left alone after their link kept dropping: what they last said mustn't stand still on the screen. */
    @Test fun aLostLinkLeavesTheBatteryToThePhone() {
        val delays = RetryPlan.DELAYS_MS.copyOf()
        RetryPlan.DELAYS_MS.fill(50)
        try {
            shadowOf(device).setBatteryLevel(90)
            connect(); open()
            until("connected") { headset?.brand?.run { left == 100 && noise != null && leftInEar != null } == true }
            assertEquals(90 to 3, BatteryMath.reading(headset!!))
            ServiceDevice.open = { ServiceDevice.taken() }
            buds.drop()
            until("lost") { headset!!.lost }
            send("android.bluetooth.device.action.BATTERY_LEVEL_CHANGED") { putExtra("android.bluetooth.device.extra.BATTERY_LEVEL", 15) }
            assertEquals(15 to 0, BatteryMath.reading(headset!!))
            assertEquals(listOf(R.string.headset to 15), LowBatteryWatch().check(headset, 20, case = true))
            headset!!.brand!!.run { assertEquals(listOf(null, null, null, null, false, null), listOf(left, right, case, single, caseCharging, inEar)) }
            compose.waitForIdle()
            compose.onNode(hasText("15%")).assertExists()
            // What they can do stays in sight, only out of reach.
            button("ANC").assertIsNotEnabled()
            assertTrue(there(R.string.controls_busy))
        } finally { delays.copyInto(RetryPlan.DELAYS_MS) }
    }
}
