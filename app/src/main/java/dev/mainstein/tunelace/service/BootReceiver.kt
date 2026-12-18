package dev.mainstein.tunelace.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Starts the service after boot, and when a Bluetooth device connects if the system allows it. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.bluetooth.device.action.ACL_CONNECTED" -> TunelaceService.start(context)
        }
    }
}
