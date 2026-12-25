package dev.mainstein.audwyn

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.mainstein.audwyn.bt.BrandState
import dev.mainstein.audwyn.bt.Brands
import dev.mainstein.audwyn.bt.FastPairStream
import dev.mainstein.audwyn.bt.LinkLog
import dev.mainstein.audwyn.bt.LinkStatus
import dev.mainstein.audwyn.bt.NoiseMode
import dev.mainstein.audwyn.bt.OppoBuds
import dev.mainstein.audwyn.bt.RfcommLink
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowBluetoothDevice

/** Opens the services of a make-believe headset, or fails like Android does while another app has them. */
@Implements(BluetoothDevice::class)
class ServiceDevice : ShadowBluetoothDevice() {
    @Implementation public override fun createRfcommSocketToServiceRecord(uuid: UUID): BluetoothSocket = open(uuid)
    @Implementation fun createInsecureRfcommSocketToServiceRecord(uuid: UUID): BluetoothSocket = open(uuid)
    companion object {
        @Volatile var open: (UUID) -> BluetoothSocket = { taken() }

        /** A service that is there but can't be opened. */
        fun taken(): BluetoothSocket = Shadow.newInstanceOf(BluetoothSocket::class.java).also {
            shadowOf(it).setConnectException(IOException("read failed, socket might closed or timeout, read ret: -1"))
            it.close() // the make-believe socket only fails once it is closed
        }
    }
}

/** OnePlus earbuds that answer like the real ones, as far as Audwyn asks. */
class FakeOnePlusBuds {
    @Volatile var mode = "08"
    @Volatile var worn = true
    /** What was asked to be set, whether it was done or not. */
    val set = CopyOnWriteArrayList<String>()
    val opened = AtomicInteger()
    @Volatile var socket: BluetoothSocket? = null

    fun open(): BluetoothSocket = Shadow.newInstanceOf(BluetoothSocket::class.java).also { s ->
        socket = s
        opened.incrementAndGet()
        val from = shadowOf(s).outputStreamSink
        val to = shadowOf(s).inputStreamFeeder
        thread(isDaemon = true) {
            runCatching {
                while (true) {
                    while (from.read().also { if (it < 0) return@thread } != 0xAA) Unit
                    val rest = ByteArray(from.read()).also { b -> b.indices.forEach { b[it] = from.read().toByte() } }
                    val command = "%02X%02X".format(rest[3], rest[2])
                    val payload = rest.drop(7).joinToString(" ") { "%02X".format(it) }
                    val answer = when (command) {
                        "0106" -> "00 03 01 64 02 5A 03 B2"
                        "0100" -> "00 FF 77 5A EA 67 0E 20 07"
                        "010C" -> if (payload.startsWith("01")) "00 01 01 $mode" else "00 02 01 07"
                        "0200" -> "00 03 01 02 03"
                        "0109" -> "00 " + wear()
                        "0404" -> {
                            set += payload
                            if (!worn) "0E" else { mode = if (payload.endsWith("02")) "10" else if (payload.endsWith("04")) "00 01" else "08"; "00" }
                        }
                        else -> "00"
                    }
                    send(to, "%02X %02X".format(rest[2], rest[3].toInt() or 0x80 and 0xFF), "%02X".format(rest[4]), answer)
                }
            }
        }
    }

    private fun wear() = if (worn) "02 01 03 02 03" else "02 01 01 02 01"
    private fun send(to: java.io.OutputStream, command: String, number: String, payload: String) = synchronized(this) {
        val p = hex(payload)
        to.write(hex("AA %02X 00 00 %s %s %02X 00".format(7 + p.size, command, number, p.size)) + p)
        to.flush()
    }

    /** Puts them in the ears or takes them out, which they tell on their own. */
    fun wear(on: Boolean) { worn = on; send(shadowOf(socket).inputStreamFeeder, "04 02", "FF", "02 " + wear()) }

    /** Out of reach. */
    fun drop() { runCatching { shadowOf(socket).inputStreamFeeder.close() } }

    companion object { fun hex(s: String) = s.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray() }
}

/** The control link to a headset, over Android's Bluetooth sockets. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], shadows = [ServiceDevice::class])
class LinkTest {
    private val vendor = OppoBuds.UUID_VENDOR
    private val statuses = CopyOnWriteArrayList<LinkStatus>()
    private val states = CopyOnWriteArrayList<BrandState>()
    private val gaveUp = AtomicInteger()
    private var link: RfcommLink? = null

    private fun start(vararg services: UUID, open: (UUID) -> BluetoothSocket): RfcommLink {
        ServiceDevice.open = open
        val device = BluetoothAdapter.getDefaultAdapter().getRemoteDevice("AA:BB:CC:DD:EE:0F")
        val list = services.toList()
        return RfcommLink(device, Brands.candidates("OnePlus Buds 3", list), list, { statuses += it }, { states += it }, LinkLog(), { gaveUp.incrementAndGet() }).also { link = it; it.start() }
    }

    private fun until(what: String, ms: Long = 10_000, ok: () -> Boolean) {
        val end = System.nanoTime() + ms * 1_000_000
        while (!ok()) { assertTrue("$what: $statuses ${states.lastOrNull()}", System.nanoTime() < end); Thread.sleep(20) }
    }

    @After fun close() { link?.close() }

    @Test fun aTapReachesTheEarbuds() {
        val buds = FakeOnePlusBuds()
        val link = start(vendor) { buds.open() }
        until("connected") { states.lastOrNull()?.noise == NoiseMode.OFF }
        assertEquals(LinkStatus("HeyTap"), statuses.last())
        states.last().let { assertEquals(listOf(100, 90, 50, true), listOf(it.left, it.right, it.case, it.caseCharging)) }
        link.setNoise(NoiseMode.ANC)
        until("set") { buds.set.isNotEmpty() }
        assertEquals("01 01 02", buds.set.single())
        // It reports the strength it chose, which is still cancelling.
        until("told") { states.last().noise == NoiseMode.ANC && !states.last().noiseKept }
        link.setNoise(NoiseMode.TRANSPARENCY)
        until("set") { buds.set.size == 2 }
        assertEquals("01 01 04", buds.set.last())
        Thread.sleep(500)
        assertEquals(NoiseMode.TRANSPARENCY, states.last().noise)
        assertEquals("one connection does it all", 1, buds.opened.get())
    }

    @Test fun aServiceAnotherAppHasIsCalledBusy() {
        // Google's service opens and only tells the battery.
        val stream = Shadow.newInstanceOf(BluetoothSocket::class.java)
        start(vendor, FastPairStream.UUID_STREAM) { u -> if (u == vendor) ServiceDevice.taken() else stream.also { shadowOf(it).inputStreamFeeder.write(FakeOnePlusBuds.hex("03 03 00 03 50 4B 7F")) } }
        until("Fast Pair") { states.lastOrNull()?.left == 80 }
        assertEquals(LinkStatus("Google Fast Pair", busy = true), statuses.last())
    }

    @Test fun nothingElseToTryStillSaysBusy() {
        start(vendor) { ServiceDevice.taken() }
        until("over") { gaveUp.get() == 1 }
        assertEquals(LinkStatus("No control protocol answered", busy = true), statuses.last())
        assertTrue(states.isEmpty())
    }

    @Test fun aServiceThatOpensTheSecondTimeIsFree() {
        val buds = FakeOnePlusBuds(); val tries = AtomicInteger()
        // Secure and insecure, then once more a moment later.
        start(vendor) { if (tries.incrementAndGet() <= 2) ServiceDevice.taken() else buds.open() }
        until("connected") { states.lastOrNull()?.noise != null }
        assertEquals(LinkStatus("HeyTap"), statuses.last())
    }

    @Test fun aServiceThatIsntListedIsNobodysFault() {
        // Over before it began, again and again: the app crashed when the link was done before start() was.
        repeat(300) { start { throw IOException("no such service") } }
        until("over") { gaveUp.get() == 300 }
        assertTrue(statuses.none { it.busy })
    }

    @Test fun aDroppedLinkComesBack() {
        val buds = FakeOnePlusBuds()
        start(vendor) { buds.open() }
        until("connected") { states.lastOrNull()?.noise == NoiseMode.OFF }
        buds.drop()
        until("dropped") { statuses.last() == LinkStatus("HeyTap: reconnecting…", trying = true) }
        // Meanwhile a pick can't reach anyone.
        link!!.setNoise(NoiseMode.ANC)
        until("back") { statuses.last() == LinkStatus("HeyTap") && buds.opened.get() == 2 }
        until("read again") { states.last().noise == NoiseMode.OFF }
        assertTrue(buds.set.isEmpty())
    }
}
