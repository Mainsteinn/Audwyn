package dev.mainstein.tunelace.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.audiofx.AudioEffect
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dev.mainstein.tunelace.Core
import dev.mainstein.tunelace.R
import dev.mainstein.tunelace.bt.Headset
import dev.mainstein.tunelace.ui.MainActivity
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Keeps the EQ alive while music plays in other apps: it listens for the standard "audio session opened" broadcasts
 * that players send and attaches the EQ to each session. Runs as a foreground service of type connectedDevice.
 */
class TunelaceService : Service() {
    private lateinit var core: Core
    private var job: Job? = null

    private val sessions = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            val session = intent.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, AudioEffect.ERROR)
            if (session <= 0) return
            val pkg = intent.getStringExtra(AudioEffect.EXTRA_PACKAGE_NAME)?.takeIf { it.length in 1..255 && PKG.matches(it) }
            when (intent.action) {
                AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION -> core.engine.open(session, pkg)
                AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION -> core.engine.close(session)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        core = Core.get(this)
        createChannel()
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(core.monitor.headset.value), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } catch (e: Exception) {
            // Missing Bluetooth permission or a background start the system refuses: try again when the app opens.
            Log.w(TAG, "Can't start in foreground: ${e.message}")
            stopSelf()
            return
        }
        // Players send these as implicit broadcasts from their own uid, so the receiver must be exported. Only an
        // audio session id and a package name are read, and both are validated above.
        ContextCompat.registerReceiver(this, sessions, IntentFilter().apply {
            addAction(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION)
            addAction(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION)
        }, ContextCompat.RECEIVER_EXPORTED)
        core.monitor.start()
        job = core.scope.launch {
            core.monitor.headset.map { h -> h?.let { Triple(it.name, it.brand?.let { b -> Triple(b.left, b.right, b.case) }, it.battery) } }
                .distinctUntilChanged()
                .collect { getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(core.monitor.headset.value)) }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        job?.cancel()
        runCatching { unregisterReceiver(sessions) }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.channel_name), NotificationManager.IMPORTANCE_MIN).apply {
            setShowBadge(false)
        })
    }

    private fun notification(h: Headset?): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val text = when {
            h == null -> getString(R.string.no_headset)
            else -> {
                val b = h.brand
                val parts = listOfNotNull(
                    b?.left?.let { "L $it%" }, b?.right?.let { "R $it%" }, b?.case?.let { "Case $it%" },
                    (b?.single ?: h.battery)?.takeIf { b?.left == null }?.let { "$it%" },
                )
                if (parts.isEmpty()) h.name else "${h.name} · ${parts.joinToString(" · ")}"
            }
        }
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    companion object {
        private const val TAG = "TunelaceService"
        private const val CHANNEL = "status"
        private const val NOTIFICATION_ID = 1
        private val PKG = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")

        fun start(context: Context) {
            if (!Core.get(context).monitor.hasPermission()) return
            try {
                ContextCompat.startForegroundService(context, Intent(context, TunelaceService::class.java))
            } catch (e: Exception) {
                Log.i(TAG, "Service start refused: ${e.message}")
            }
        }
    }
}
