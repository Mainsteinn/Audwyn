package dev.mainstein.audwyn.bt

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat

/**
 * Listens for the battery status AirPods broadcast, in low power mode and only while asked to. With Audwyn on screen it
 * listens all the time; in the background only [WINDOW_MS] out of every minute, which still keeps the notification and
 * widget fresh. Main thread.
 */
@SuppressLint("MissingPermission")
@RequiresApi(31)
internal class AirPodsScanner(
    private val adapter: BluetoothAdapter?,
    /** They haven't been heard for [SILENCE_MS]: out of the phone's hearing, or it can't listen. */
    private val onSilence: () -> Unit = {},
    private val onStatus: (AirPodsParser.Status) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private val picker = AirPodsPicker()
    /** Wanted, also during the pauses in between, when [callback] is null. */
    private var active = false
    private var foreground = false
    private var callback: ScanCallback? = null
    private var pausedAt = 0L

    private val pause = Runnable { endScan(); rest() }
    private val wake = Runnable { listen() }
    private val silence = Runnable { onSilence() }

    val running: Boolean get() = active

    fun start() {
        if (active) return
        active = true
        pausedAt = 0L
        listen()
    }

    fun stop() {
        active = false
        main.removeCallbacks(pause)
        main.removeCallbacks(wake)
        main.removeCallbacks(silence)
        endScan()
        picker.reset()
    }

    fun setForeground(on: Boolean) {
        if (foreground == on) return
        foreground = on
        if (!active) return
        if (on) {
            main.removeCallbacks(pause)
            if (callback == null) listen()
        } else if (callback != null) main.postDelayed(pause, WINDOW_MS) // Not at once: a short switch of apps restarts nothing.
    }

    private fun listen() {
        main.removeCallbacks(wake)
        if (!active || callback != null) return
        // Silence during our own pause says nothing about the AirPods.
        if (pausedAt != 0L) { picker.skip(SystemClock.elapsedRealtime() - pausedAt); pausedAt = 0L }
        val cb = object : ScanCallback() {
            override fun onScanResult(type: Int, result: ScanResult) {
                // One last result can still arrive after the scan ended.
                if (callback !== this) return
                val status = AirPodsParser.parse(result.scanRecord?.getManufacturerSpecificData(AirPodsParser.APPLE)) ?: return
                if (picker.accept(result.device.address, status.model, result.rssi, SystemClock.elapsedRealtime())) {
                    main.removeCallbacks(silence)
                    main.postDelayed(silence, SILENCE_MS)
                    onStatus(status)
                }
            }
            override fun onScanFailed(code: Int) {
                if (callback !== this) return
                callback = null
                main.removeCallbacks(pause)
                rest()
            }
        }
        val filter = ScanFilter.Builder().setManufacturerData(
            AirPodsParser.APPLE, byteArrayOf(AirPodsParser.TYPE.toByte(), AirPodsParser.LENGTH.toByte()), byteArrayOf(-1, -1),
        ).build()
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_POWER).build()
        callback = cb
        // Throws when Bluetooth is off or the permission was just taken back; the scanner is null when it is off.
        val ok = runCatching { adapter?.bluetoothLeScanner?.startScan(listOf(filter), settings, cb) }.getOrNull() != null
        if (!ok) { callback = null; rest() } else if (!foreground) main.postDelayed(pause, WINDOW_MS)
    }

    /** Nothing until the next try: the pause in the background, and the wait after a scan that couldn't start. */
    private fun rest() {
        if (!active) return
        pausedAt = SystemClock.elapsedRealtime()
        main.postDelayed(wake, PAUSE_MS)
    }

    private fun endScan() {
        val cb = callback ?: return
        callback = null
        runCatching { adapter?.bluetoothLeScanner?.stopScan(cb) }
    }

    companion object {
        /** One start a minute stays far below Android's limit of five in 30 seconds. */
        const val WINDOW_MS = 10_000L
        const val PAUSE_MS = 50_000L
        /** Ten windows in the background without a word. Close by, one is enough. */
        const val SILENCE_MS = 600_000L
    }
}

/** Whether the optional scan permission is granted; it only exists on Android 12 and newer. */
internal fun mayScan(context: Context) = Build.VERSION.SDK_INT >= 31 &&
    ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
