package dev.mainstein.audwyn.bt

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import java.util.UUID

/**
 * The Bluetooth LE control connection. It connects to the headset's LE side, looks at the services it has, and uses
 * the first of [candidates] whose service is there, so nothing is sent to a headset that doesn't speak the protocol.
 * GATT allows one operation at a time, so writes go through a queue. Callbacks arrive on a binder thread; the protocol
 * and the queue are only touched under [lock]. Reconnects after a drop, like [RfcommLink].
 */
@SuppressLint("MissingPermission")
class GattLink(
    private val context: Context,
    private val device: BluetoothDevice,
    private val candidates: List<() -> BrandProtocol>,
    /** The link status in English (for the headset report), and whether it is still trying to connect. */
    private val onStatus: (String, Boolean) -> Unit,
    private val onState: (BrandState) -> Unit,
    private val log: LinkLog,
    private val onGiveUp: () -> Unit = {},
) : ControlLink {
    private sealed interface Op {
        class Notify(val c: BluetoothGattCharacteristic) : Op
        class Write(val c: BluetoothGattCharacteristic, val bytes: ByteArray, val type: Int) : Op
    }

    private val lock = Any()
    // Its own thread: the stack's calls and the lock shared with its callbacks never hold up the screen.
    private val thread = HandlerThread("gatt-link").apply { start() }
    private val worker = Handler(thread.looper)
    @Volatile private var closed = false
    private var gatt: BluetoothGatt? = null
    private var protocol: BrandProtocol? = null
    private var writeChar: BluetoothGattCharacteristic? = null
    private var state = BrandState()
    private val queue = ArrayDeque<Op>()
    private var busySince = 0L
    private var mtu = 23
    private var confirmed = false
    private var everConfirmed = false
    private var openedAt = 0L
    private val retry = RetryPlan()
    /** The very first connection may fail once without a word: it is tried a second time. */
    private var triedTwice = false
    private var chosen: NoiseMode? = null
    private var chosenAt = 0L

    private val ticker = object : Runnable {
        override fun run() {
            if (closed) return
            tick()
            // tick() may have ended the link for good.
            if (!closed) worker.postDelayed(this, 1_000)
        }
    }

    override fun start() {
        onStatus("Trying Bluetooth LE…", true)
        log.event("LE: connecting")
        worker.post { connect() }
        worker.postDelayed(ticker, 1_000)
    }

    private fun connect() {
        // Held across connectGatt so a callback that comes at once still finds [gatt] set.
        synchronized(lock) {
            if (closed) return
            val g = runCatching {
                device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
            }.onFailure { Log.w(TAG, "connectGatt failed", it) }.getOrNull()
            if (g == null) { giveUpLocked("LE: can't connect"); return }
            gatt = g
            openedAt = monotonicMs()
        }
    }

    private fun later(block: () -> Unit) { worker.post { runCatching(block) } }

    override fun setNoise(mode: NoiseMode) = later {
        synchronized(lock) {
            val p = protocol ?: return@later
            if (writeChar == null || !state.noiseSettable || mode !in state.noiseModes) return@later
            val frames = runCatching { p.setNoise(mode, state) }.getOrDefault(emptyList())
            if (frames.isEmpty()) return@later
            send(frames)
            chosen = mode
            chosenAt = monotonicMs()
            state = state.copy(noise = mode)
            onState(state)
        }
    }

    override fun setExtra(id: String, value: Int) = later {
        synchronized(lock) {
            val p = protocol ?: return@later
            if (writeChar == null || state.extras.none { it.id == id }) return@later
            val frames = runCatching { p.setExtra(id, value, state) }.getOrDefault(emptyList())
            if (frames.isEmpty()) return@later
            send(frames)
            state = state.withExtra(id, value)
            onState(state)
        }
    }

    override fun close() {
        closed = true
        worker.removeCallbacksAndMessages(null)
        // The caller may be the main thread, and the stack can be slow to let go. A thread that has already ended
        // takes no more work: then there is at most a leftover to clear, right here.
        if (!worker.post { release(); thread.quitSafely() }) release()
    }

    private fun release() = synchronized(lock) {
        val g = gatt
        gatt = null
        protocol = null
        queue.clear()
        runCatching { g?.disconnect() }
        runCatching { g?.close() }
        Unit
    }

    private fun tick() {
        synchronized(lock) {
            val now = monotonicMs()
            // A connection that never got as far as an answer is not going to.
            if (!confirmed && openedAt != 0L && now - openedAt > PROBE_MS) {
                if (!everConfirmed) { giveUpLocked("LE: no answer"); return }
                drop()
                return
            }
            // An operation the stack never confirmed would block the queue forever.
            if (busySince != 0L && now - busySince > OP_TIMEOUT_MS) { busySince = 0L; next() }
            protocol?.let { p -> if (writeChar != null) send(runCatching { p.tick(now) }.getOrDefault(emptyList())) }
        }
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            synchronized(lock) {
                if (closed || g != gatt) return
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    log.event("LE: connected")
                    if (!g.requestMtu(WANTED_MTU)) g.discoverServices()
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    log.event("LE: disconnected ($status)")
                    if (!everConfirmed && protocol == null && !triedTwice) { triedTwice = true; reconnectLater(2_000); return }
                    if (!everConfirmed) { giveUpLocked("LE: disconnected before answering"); return }
                    drop()
                }
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, value: Int, status: Int) {
            synchronized(lock) {
                if (closed || g != gatt) return
                if (status == BluetoothGatt.GATT_SUCCESS) mtu = value
                // The headset may renegotiate later: the services are known by then.
                if (protocol != null) return
                g.discoverServices()
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            synchronized(lock) {
                // Asked for twice, when the size of messages was settled twice: the first answer is in use.
                if (closed || g != gatt || protocol != null) return
                if (status != BluetoothGatt.GATT_SUCCESS) { giveUpLocked("LE: service discovery failed ($status)"); return }
                log.event("LE services: " + g.services.joinToString { it.uuid.toString() })
                for (f in candidates) {
                    val p = runCatching { f() }.getOrNull() ?: continue
                    val spec = p.gatt ?: continue
                    val svc = g.getService(spec.service) ?: continue
                    val w = svc.getCharacteristic(spec.write) ?: continue
                    use(g, p, spec, svc.characteristics.filter { it.uuid in spec.notify }, w)
                    return
                }
                giveUpLocked("LE: no known control service")
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            synchronized(lock) { if (g == gatt) { busySince = 0L; next() } }
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            synchronized(lock) { if (g == gatt) { busySince = 0L; next() } }
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            received(g, value)
        }

        @Deprecated("Used before Android 13")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT >= 33) return
            @Suppress("DEPRECATION") val v = c.value ?: return
            received(g, v.copyOf())
        }
    }

    private fun use(g: BluetoothGatt, p: BrandProtocol, spec: GattSpec, notify: List<BluetoothGattCharacteristic>, w: BluetoothGattCharacteristic) {
        log.event("LE: using ${p.name}")
        onStatus("Trying ${p.name}…", true)
        protocol = p
        writeChar = w
        confirmed = false
        openedAt = monotonicMs()
        state = p.initialState.copy(left = state.left, right = state.right, case = state.case, single = state.single)
        val type = if (spec.withResponse && w.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        } else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        writeType = type
        for (c in notify) {
            g.setCharacteristicNotification(c, true)
            queue.addLast(Op.Notify(c))
        }
        send(runCatching { p.hello() }.getOrDefault(emptyList()))
    }

    private var writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT

    private fun received(g: BluetoothGatt, value: ByteArray) {
        log.received(value, value.size)
        synchronized(lock) {
            if (closed || g != gatt) return
            val p = protocol ?: return
            val (reply, next) = runCatching { p.receive(value, value.size, state) }
                .onFailure { Log.w(TAG, "Protocol error", it) }
                .getOrDefault(emptyList<ByteArray>() to null)
            send(reply)
            if (next == null) return
            if (!confirmed) {
                confirmed = true; everConfirmed = true
                onStatus(p.name, false)
            }
            val pick = chosen
            val now = monotonicMs()
            val shown = if (pick != null && next.noise != pick && now - chosenAt < HOLD_MS && pick in next.noiseModes) next.copy(noise = pick) else next
            if (pick != null && (next.noise == pick || now - chosenAt >= HOLD_MS)) chosen = null
            state = shown
            onState(shown)
        }
    }

    /** Queues [frames], split to fit the connection's MTU. */
    private fun send(frames: List<ByteArray>) {
        val w = writeChar ?: return
        val max = (mtu - 3).coerceAtLeast(20)
        for (f in frames) {
            // A stuck link: skip whole messages rather than cut one, or a notification setup, in half.
            if (queue.size + f.size / max + 1 > MAX_QUEUE) { log.event("LE: queue full, message skipped"); break }
            var i = 0
            while (i < f.size) {
                val end = minOf(f.size, i + max)
                queue.addLast(Op.Write(w, f.copyOfRange(i, end), writeType))
                i = end
            }
            if (f.isEmpty()) queue.addLast(Op.Write(w, f, writeType))
        }
        if (busySince == 0L) next()
    }

    private fun next() {
        val g = gatt ?: return
        while (queue.isNotEmpty()) {
            val ok = when (val op = queue.removeFirst()) {
                is Op.Notify -> {
                    val d = op.c.getDescriptor(CCCD) ?: continue
                    val v = if (op.c.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) {
                        BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    } else BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
                    if (Build.VERSION.SDK_INT >= 33) g.writeDescriptor(d, v) == android.bluetooth.BluetoothStatusCodes.SUCCESS
                    else @Suppress("DEPRECATION") run { d.value = v; g.writeDescriptor(d) }
                }
                is Op.Write -> {
                    log.sent(op.bytes)
                    if (Build.VERSION.SDK_INT >= 33) g.writeCharacteristic(op.c, op.bytes, op.type) == android.bluetooth.BluetoothStatusCodes.SUCCESS
                    else @Suppress("DEPRECATION") run { op.c.writeType = op.type; op.c.value = op.bytes; g.writeCharacteristic(op.c) }
                }
            }
            if (ok) { busySince = monotonicMs(); return }
        }
        busySince = 0L
    }

    /** Closes this connection and reconnects later, keeping the protocol that worked. */
    private fun drop() {
        val held = if (confirmed && openedAt != 0L) monotonicMs() - openedAt else 0L
        // The next connection has to answer for itself, or one that stays silent would never be noticed.
        confirmed = false
        val g = gatt
        gatt = null
        protocol = null
        writeChar = null
        queue.clear()
        busySince = 0L
        openedAt = 0L
        runCatching { g?.close() }
        if (closed) return
        val wait = retry.next(held)
        if (wait == null) {
            // Out of retries: the link is over, so its thread and its once-a-second check end too.
            closed = true
            worker.removeCallbacksAndMessages(null)
            thread.quitSafely()
            onStatus("Bluetooth LE: ${Headset.LOST}", false)
            return
        }
        reconnectLater(wait)
    }

    private fun reconnectLater(ms: Long) {
        val g = gatt
        gatt = null
        runCatching { g?.close() }
        openedAt = 0L
        worker.postDelayed({ connect() }, ms)
    }

    private fun giveUpLocked(why: String) {
        if (closed) return
        log.event(why)
        closed = true
        worker.removeCallbacksAndMessages(null)
        thread.quitSafely()
        val g = gatt
        gatt = null
        protocol = null
        queue.clear()
        runCatching { g?.disconnect() }
        runCatching { g?.close() }
        onGiveUp()
    }

    private companion object {
        const val TAG = "GattLink"
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        const val WANTED_MTU = 247
        const val PROBE_MS = 10_000L
        const val OP_TIMEOUT_MS = 2_000L
        const val HOLD_MS = 2_500L
        const val MAX_QUEUE = 64
    }
}
