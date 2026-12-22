package dev.mainstein.audwyn.bt

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.util.Log
import java.io.IOException
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * The RFCOMM connection to a headset. It tries the [candidates] protocols in order, each on its RFCOMM services in
 * order, and keeps the first one that answers within [PROBE_MS]; after that it reconnects to the same one when the
 * link drops. The protocol is only touched under [lock], from the reader thread, the one-second ticker or a caller
 * of [setNoise], so it needs no synchronisation of its own.
 */
@SuppressLint("MissingPermission")
class RfcommLink(
    private val device: BluetoothDevice,
    private val candidates: List<() -> BrandProtocol>,
    /** The link status in English (for the headset report), and whether it is still trying to connect. */
    private val onStatus: (String, Boolean) -> Unit,
    private val onState: (BrandState) -> Unit,
    private val log: LinkLog,
    /** Called when no candidate answered, so another transport can be tried. */
    private val onGiveUp: () -> Unit = {},
) : ControlLink {
    private val lock = Any()
    @Volatile private var closed = false
    @Volatile private var socket: BluetoothSocket? = null
    private var out: OutputStream? = null
    private var protocol: BrandProtocol? = null
    private var state = BrandState()
    @Volatile private var confirmed = false
    @Volatile private var openedAt = 0L
    private var chosen: NoiseMode? = null
    private var chosenAt = 0L
    private val ticker: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "brand-tick").apply { isDaemon = true }
    }
    // The ticker only matters while the reader runs; stopping it with the reader keeps no idle thread behind.
    private val reader = Thread({ try { run() } finally { ticker.shutdownNow() } }, "brand-link").apply { isDaemon = true }

    override fun start() {
        reader.start()
        ticker.scheduleWithFixedDelay(::tick, 1, 1, TimeUnit.SECONDS)
    }

    /** Writes can wait on a congested link, so they run on the ticker's thread and never on the caller's. */
    private fun later(block: () -> Unit) { runCatching { ticker.execute { runCatching(block) } } }

    override fun setNoise(mode: NoiseMode) = later {
        synchronized(lock) {
            val p = protocol ?: return@later
            // Only modes the headset reported, and only when it lets apps switch them.
            if (out == null || !state.noiseSettable || mode !in state.noiseModes) return@later
            val frames = runCatching { p.setNoise(mode, state) }.getOrDefault(emptyList())
            if (frames.isNotEmpty()) {
                write(frames)
                chosen = mode
                chosenAt = monotonicMs()
                state = state.copy(noise = mode)
                onState(state)
            }
        }
    }

    override fun setExtra(id: String, value: Int) = later {
        synchronized(lock) {
            val p = protocol ?: return@later
            if (out == null || state.extras.none { it.id == id }) return@later
            val frames = runCatching { p.setExtra(id, value, state) }.getOrDefault(emptyList())
            if (frames.isEmpty()) return@later
            write(frames)
            state = state.withExtra(id, value)
            onState(state)
        }
    }

    override fun close() {
        closed = true
        ticker.shutdownNow()
        runCatching { socket?.close() }
        reader.interrupt()
    }

    private fun tick() {
        runCatching {
            // A protocol that connected but never answered is the wrong one: drop it so the next can be tried.
            if (!confirmed && openedAt != 0L && monotonicMs() - openedAt > PROBE_MS) {
                runCatching { socket?.close() }
                return
            }
            synchronized(lock) { protocol?.let { write(it.tick(monotonicMs())) } }
        }
    }

    private fun run() {
        for ((i, factory) in candidates.withIndex()) {
            if (closed) return
            val probe = runCatching { factory() }.getOrNull() ?: continue
            onStatus("Trying ${probe.name}…", true)
            log.event("RFCOMM: trying ${probe.name}")
            var first = true
            var everConfirmed = false
            var retry = 0
            while (!closed) {
                val p = if (first) probe else runCatching { factory() }.getOrNull() ?: break
                first = false
                val ok = try {
                    session(p)
                } catch (e: SecurityException) {
                    Log.w(TAG, "Bluetooth permission missing", e)
                    onStatus("Bluetooth permission missing", false)
                    return
                } catch (e: RuntimeException) {
                    Log.w(TAG, "Protocol error", e)
                    confirmed
                }
                synchronized(lock) { out = null }
                runCatching { socket?.close() }
                if (closed) return
                if (!ok && !everConfirmed) break // never answered: try the next candidate
                if (ok) { everConfirmed = true; retry = 0 }
                if (retry >= RETRY_DELAYS_MS.size) { onStatus("${p.name}: connection lost", false); return }
                if (!pause(RETRY_DELAYS_MS[retry++])) return
            }
            if (i == candidates.lastIndex) {
                onStatus("No control protocol answered", false)
                log.event("RFCOMM: nothing answered")
                onGiveUp()
            }
        }
        if (candidates.isEmpty()) onStatus("No control protocol known for this model", false)
    }

    private fun pause(ms: Long) = runCatching { Thread.sleep(ms) }.isSuccess

    /** One connection with [p]. Returns whether the headset answered at all. */
    private fun session(p: BrandProtocol): Boolean {
        confirmed = false
        openedAt = 0L
        val s = p.uuids.firstNotNullOfOrNull { open(it) } ?: run { log.event("RFCOMM: ${p.name} has no open service"); return false }
        socket = s
        if (closed) { s.close(); return false }
        val input = s.inputStream
        synchronized(lock) {
            protocol = p
            state = p.initialState.copy(left = state.left, right = state.right, case = state.case, single = state.single)
            out = s.outputStream
            openedAt = monotonicMs()
            write(p.hello())
        }
        val buffer = ByteArray(1024)
        try {
            while (!closed) {
                val n = input.read(buffer)
                if (n < 0) break
                log.received(buffer, n)
                synchronized(lock) {
                    val (reply, next) = p.receive(buffer, n, state)
                    write(reply)
                    if (next != null) {
                        if (!confirmed) { confirmed = true; onStatus(p.name, false) }
                        // Headsets often echo the old mode before switching: keep the user's pick for a moment.
                        val pick = chosen
                        val shown = if (pick != null && next.noise != pick && monotonicMs() - chosenAt < HOLD_MS && pick in next.noiseModes)
                            next.copy(noise = pick) else next
                        if (pick != null && (next.noise == pick || monotonicMs() - chosenAt >= HOLD_MS)) chosen = null
                        state = shown
                        onState(shown)
                    }
                }
            }
        } catch (e: IOException) {
            if (!closed) Log.i(TAG, "Link dropped: ${e.message}")
        }
        return confirmed
    }

    private fun open(uuid: UUID): BluetoothSocket? {
        for (secure in listOf(true, false)) {
            if (closed) return null
            val s = runCatching {
                if (secure) device.createRfcommSocketToServiceRecord(uuid) else device.createInsecureRfcommSocketToServiceRecord(uuid)
            }.getOrNull() ?: continue
            // Published before connect() so close() can abort a connection attempt that is still waiting.
            socket = s
            if (closed) { runCatching { s.close() }; return null }
            try {
                s.connect()
                return s
            } catch (e: IOException) {
                runCatching { s.close() }
            }
        }
        return null
    }

    private fun write(frames: List<ByteArray>) {
        val o = out ?: return
        if (frames.isEmpty()) return
        try {
            for (f in frames) { o.write(f); log.sent(f) }
            o.flush()
        } catch (e: IOException) {
            Log.i(TAG, "Write failed: ${e.message}")
            runCatching { socket?.close() }
        }
    }

    private companion object {
        const val TAG = "RfcommLink"
        const val HOLD_MS = 2_500L
        const val PROBE_MS = 6_000L
        val RETRY_DELAYS_MS = longArrayOf(2_000, 5_000, 15_000)
    }
}
