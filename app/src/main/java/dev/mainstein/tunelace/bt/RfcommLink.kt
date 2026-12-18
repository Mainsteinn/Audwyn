package dev.mainstein.tunelace.bt

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.util.Log
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * One RFCOMM connection to a headset, driving a [BrandProtocol]. The protocol is only touched under [lock], from
 * the reader thread, the one-second ticker or a caller of [setNoise], so it needs no synchronisation of its own.
 */
@SuppressLint("MissingPermission")
class RfcommLink(
    private val device: BluetoothDevice,
    private val factory: () -> BrandProtocol,
    private val onState: (BrandState) -> Unit,
) {
    private val lock = Any()
    @Volatile private var closed = false
    private var socket: BluetoothSocket? = null
    private var out: OutputStream? = null
    private var protocol = factory()
    private var state = protocol.initialState
    private val ticker: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "brand-tick").apply { isDaemon = true }
    }
    private val reader = Thread(::run, "brand-link").apply { isDaemon = true }

    fun start() {
        onState(state)
        reader.start()
        ticker.scheduleWithFixedDelay({ runCatching { synchronized(lock) { write(protocol.tick(System.currentTimeMillis())) } } }, 1, 1, TimeUnit.SECONDS)
    }

    fun setNoise(mode: NoiseMode) {
        synchronized(lock) {
            val frames = runCatching { protocol.setNoise(mode, state) }.getOrDefault(emptyList())
            if (frames.isNotEmpty() && out != null) {
                write(frames)
                state = state.copy(noise = mode)
                onState(state)
            }
        }
    }

    fun close() {
        closed = true
        ticker.shutdownNow()
        runCatching { socket?.close() }
        reader.interrupt()
    }

    private fun run() {
        var attempt = 0
        while (!closed && attempt < RETRY_DELAYS_MS.size) {
            try {
                connectAndRead()
                attempt = 0
            } catch (e: IOException) {
                if (closed) return
                Log.i(TAG, "Link dropped: ${e.message}")
            } catch (e: SecurityException) {
                Log.w(TAG, "Bluetooth permission missing", e)
                return
            } catch (e: RuntimeException) {
                // A reply the protocol couldn't handle must never take the app down; drop the link and retry.
                Log.w(TAG, "Protocol error", e)
                runCatching { socket?.close() }
            }
            synchronized(lock) { out = null }
            runCatching { Thread.sleep(RETRY_DELAYS_MS[attempt++]) }.onFailure { return }
        }
    }

    private fun connectAndRead() {
        val fresh = factory()
        synchronized(lock) { protocol = fresh; state = state.copy(noiseModes = fresh.initialState.noiseModes) }
        val s = try {
            device.createRfcommSocketToServiceRecord(protocol.uuid).also { it.connect() }
        } catch (e: IOException) {
            if (closed) throw e
            device.createInsecureRfcommSocketToServiceRecord(protocol.uuid).also { it.connect() }
        }
        socket = s
        if (closed) { s.close(); return }
        val input = s.inputStream
        synchronized(lock) {
            out = s.outputStream
            write(protocol.hello())
        }
        val buffer = ByteArray(1024)
        while (!closed) {
            val n = input.read(buffer)
            if (n < 0) throw IOException("closed by device")
            synchronized(lock) {
                val (reply, next) = protocol.receive(buffer, n, state)
                write(reply)
                if (next != null) { state = next; onState(next) }
            }
        }
    }

    private fun write(frames: List<ByteArray>) {
        val o = out ?: return
        try {
            for (f in frames) o.write(f)
            o.flush()
        } catch (e: IOException) {
            Log.i(TAG, "Write failed: ${e.message}")
            runCatching { socket?.close() }
        }
    }

    private companion object {
        const val TAG = "RfcommLink"
        val RETRY_DELAYS_MS = longArrayOf(2_000, 5_000, 15_000)
    }
}
