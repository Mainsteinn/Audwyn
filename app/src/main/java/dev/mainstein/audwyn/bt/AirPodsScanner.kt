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
import android.os.SystemClock
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat

/** Listens for the battery status AirPods broadcast, in low power mode and only while asked to. Main thread. */
@SuppressLint("MissingPermission")
@RequiresApi(31)
internal class AirPodsScanner(private val adapter: BluetoothAdapter?, private val onStatus: (AirPodsParser.Status) -> Unit) {
    private var callback: ScanCallback? = null

    val running: Boolean get() = callback != null

    fun start() {
        if (callback != null) return
        val scanner = runCatching { adapter?.bluetoothLeScanner }.getOrNull() ?: return
        val picker = AirPodsPicker()
        val cb = object : ScanCallback() {
            override fun onScanResult(type: Int, result: ScanResult) {
                // One last result can still arrive after stop().
                if (callback !== this) return
                val status = AirPodsParser.parse(result.scanRecord?.getManufacturerSpecificData(AirPodsParser.APPLE)) ?: return
                if (picker.accept(result.device.address, status.model, result.rssi, SystemClock.elapsedRealtime())) onStatus(status)
            }
            override fun onScanFailed(code: Int) { if (callback === this) callback = null }
        }
        val filter = ScanFilter.Builder().setManufacturerData(
            AirPodsParser.APPLE, byteArrayOf(AirPodsParser.TYPE.toByte(), AirPodsParser.LENGTH.toByte()), byteArrayOf(-1, -1),
        ).build()
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_POWER).build()
        callback = cb
        // Throws when Bluetooth is off or the permission was just taken back.
        runCatching { scanner.startScan(listOf(filter), settings, cb) }.onFailure { callback = null }
    }

    fun stop() {
        val cb = callback ?: return
        callback = null
        runCatching { adapter?.bluetoothLeScanner?.stopScan(cb) }
    }
}

/** Whether the optional scan permission is granted; it only exists on Android 12 and newer. */
internal fun mayScan(context: Context) = Build.VERSION.SDK_INT >= 31 &&
    ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
