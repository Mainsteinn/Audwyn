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
 * The RFCOMM connection to a headset, or the L2CAP one to AirPods. It tries the [candidates] protocols in order, each on
 * its RFCOMM services in order, and keeps the first one that answers within [PROBE_MS]; after that it reconnects to the
 * same one when the link drops. The protocol is only touched under [lock], from the reader thread, the one-second ticker
 * or a caller of [setNoise], so it needs no synchronisation of its own.
 */
@SuppressLint("MissingPermission")
class RfcommLink(
    private val device: BluetoothDevice,
    private val candidates: List<() -> BrandProtocol>,
    /** The RFCOMM services the headset lists. */
    private val services: Collection<UUID>,
    private val onStatus: (LinkStatus) -> Unit,
    private val onState: (BrandState) -> Unit,
    private val log: LinkLog,
    /** Called when no candidate answered, so another transport can be tried. */
    private val onGiveUp: () -> Unit = {},
    /** What an earlier connection learnt, see [BrandState.noiseStrength]. */
    noiseStrength: Int? = null,
) : ControlLink {
    private val lock = Any()
    @Volatile private var closed = false
    @Volatile private var socket: BluetoothSocket? = null
    private var out: OutputStream? = null
    private var protocol: BrandProtocol? = null
    private var state = BrandState(noiseStrength = noiseStrength)
    @Volatile private var confirmed = false
    @Volatile private var openedAt = 0L
    private val pick = NoisePick()
    private val ticker: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "brand-tick").apply { isDaemon = true }
    }
    // The ticker only matters while the reader runs; stopping it with the reader keeps no idle thread behind.
    private val reader = Thread({ try { run() } finally { ticker.shutdownNow() } }, "brand-link").apply { isDaemon = true }

    override fun start() {
        // The reader ends the ticker, and with nothing to open it can be done at once: the ticker has to be there first.
        ticker.scheduleWithFixedDelay(::tick, 1, 1, TimeUnit.SECONDS)
        reader.start()
    }

    /** Writes can wait on a congested link, so they run on the ticker's thread and never on the caller's. */
    private fun later(block: () -> Unit) { runCatching { ticker.execute { runCatching(block) } } }

    override fun setNoise(mode: NoiseMode) = later {
        synchronized(lock) {
            val p = protocol ?: return@later
            // Only modes the headset reported, and only when it lets apps switch them.
            if (out == null || !state.noiseSettable || mode !in state.noiseModes) return@later
            write(runCatching { p.setNoise(mode, state) }.getOrDefault(emptyList()))
            state = pick.start(mode, state, monotonicMs())
            onState(state)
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
            synchronized(lock) {
                val p = protocol ?: return
                val now = monotonicMs()
                write(p.tick(now))
                val (ask, kept) = pick.settle(now, p, state)
                write(ask)
                if (kept != null) { state = kept; onState(state) }
            }
        }
    }

    private enum class Outcome { SHUT, SILENT, ANSWERED }

    private fun run() {
        // A phone opens a headset's service only once: one that is there but can't be opened belongs to another app now.
        var taken = false
        for ((i, factory) in candidates.withIndex()) {
            if (closed) return
            val probe = runCatching { factory() }.getOrNull() ?: continue
            onStatus(LinkStatus("Trying ${probe.name}…", trying = true))
            val via = if (probe.psm != null) "L2CAP" else "RFCOMM"
            log.event("$via: trying ${probe.name}")
            // Google's own service, which only reports, is often taken by the phone itself. That is no loss.
            // Why AirPods' channel stays shut can't be told from here, and often it is the phone: no other app is blamed for it.
            val listed = probe.psm == null && probe.initialState.noiseSettable && probe.uuids.any { it in services }
            var again = listed || probe.psm != null
            var first = true
            var everConfirmed = false
            val retry = RetryPlan()
            while (!closed) {
                val p = if (first) probe else runCatching { factory() }.getOrNull() ?: break
                first = false
                val outcome = try {
                    session(p, taken)
                } catch (e: SecurityException) {
                    Log.w(TAG, "Bluetooth permission missing", e)
                    onStatus(LinkStatus("Bluetooth permission missing"))
                    return
                } catch (e: RuntimeException) {
                    Log.w(TAG, "Protocol error", e)
                    if (confirmed) Outcome.ANSWERED else Outcome.SILENT
                }
                synchronized(lock) { out = null }
                runCatching { socket?.close() }
                if (closed) return
                val ok = outcome == Outcome.ANSWERED
                val shut = outcome == Outcome.SHUT && listed
                if (!ok && !everConfirmed) {
                    // Once more after a moment: a connection that just ended, even our own, can still be on its way out.
                    if (outcome == Outcome.SHUT && again) { again = false; if (pause(AGAIN_MS)) continue else return }
                    if (shut) { taken = true; log.event("$via: another app may be using ${p.name}") }
                    break // never answered: try the next candidate
                }
                if (ok) everConfirmed = true
                val wait = retry.next(if (ok) monotonicMs() - openedAt else 0L)
                if (wait == null) { log.event("$via: ${p.name} lost"); onStatus(LinkStatus("${p.name}: ${Headset.LOST}", busy = shut)); return }
                log.event("$via: ${p.name} dropped")
                // Nothing can be switched until it is back.
                onStatus(LinkStatus("${p.name}: reconnecting…", trying = true))
                if (!pause(wait)) return
            }
            if (i == candidates.lastIndex) {
                onStatus(LinkStatus("No control protocol answered", busy = taken))
                log.event("RFCOMM: nothing answered")
                onGiveUp()
            }
        }
        if (candidates.isEmpty()) onStatus(LinkStatus("No control protocol known for this model"))
    }

    private fun pause(ms: Long) = runCatching { Thread.sleep(ms) }.isSuccess

    /** One connection with [p]. [taken]: a better protocol than this one couldn't be reached. */
    private fun session(p: BrandProtocol, taken: Boolean): Outcome {
        confirmed = false
        openedAt = 0L
        val s = (p.psm?.let { open(it, p.uuids.first()) } ?: p.uuids.takeIf { p.psm == null }?.firstNotNullOfOrNull { open(it) }) ?: run { log.event("${if (p.psm != null) "L2CAP" else "RFCOMM"}: ${p.name} has no open service"); return Outcome.SHUT }
        socket = s
        if (closed) { s.close(); return Outcome.SILENT }
        val input = s.inputStream
        synchronized(lock) {
            protocol = p
            pick.clear()
            state = p.initialState.copy(left = state.left, right = state.right, case = state.case, single = state.single, noiseStrength = state.noiseStrength)
            out = s.outputStream
            openedAt = monotonicMs()
            write(p.hello())
        }
        val buffer = ByteArray(1024)
        try {
            while (!closed) {
                val n = input.read(buffer)
                if (n < 0) break
                synchronized(lock) {
                    p.hidden(buffer, n)?.let(log::event) ?: log.received(buffer, n)
                    val (reply, next) = p.receive(buffer, n, pick.before(state))
                    write(reply)
                    if (next != null) {
                        if (!confirmed) { confirmed = true; onStatus(LinkStatus(p.name, busy = taken)) }
                        state = pick.after(next, monotonicMs()).present()
                        onState(state)
                    }
                }
            }
        } catch (e: IOException) {
            if (!closed) Log.i(TAG, "Link dropped: ${e.message}")
        }
        return if (confirmed) Outcome.ANSWERED else Outcome.SILENT
    }

    private fun open(uuid: UUID): BluetoothSocket? = connect { device.createRfcommSocketToServiceRecord(uuid) }
        ?: connect { device.createInsecureRfcommSocketToServiceRecord(uuid) }

    private fun open(psm: Int, service: UUID): BluetoothSocket? = try {
        connect { ClassicL2cap.open(device, psm, service) }
    } catch (e: RuntimeException) {
        // No way that Android promises: whatever it throws at it means no, a missing permission too.
        log.event("L2CAP: ${e.javaClass.simpleName}")
        runCatching { socket?.close() }
        null
    }

    private fun connect(create: () -> BluetoothSocket): BluetoothSocket? {
        if (closed) return null
        val s = runCatching(create).onFailure { if (it !is IOException || it.cause != null) log.event("No socket: ${it.message}") }.getOrNull() ?: return null
        // Published before connect() so close() can abort a connection attempt that is still waiting.
        socket = s
        if (closed) { runCatching { s.close() }; return null }
        return try {
            s.connect()
            s
        } catch (e: IOException) {
            runCatching { s.close() }
            null
        }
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
        const val PROBE_MS = 6_000L
        const val AGAIN_MS = 1_500L
    }
}
