package dev.mainstein.audwyn.service

import dev.mainstein.audwyn.S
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
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dev.mainstein.audwyn.Core
import dev.mainstein.audwyn.R
import dev.mainstein.audwyn.Strings
import dev.mainstein.audwyn.audio.SleepTimer
import dev.mainstein.audwyn.ui.MainActivity
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Keeps the EQ alive while music plays in other apps: it listens for the standard "audio session opened" broadcasts
 * that players send and attaches the EQ to each session. Runs as a foreground service of type connectedDevice.
 */
class AudwynService : Service() {
    private lateinit var core: Core
    private var job: Job? = null
    private val lowBattery = LowBatteryWatch()
    private val earPause = EarPause()

    private val sessions = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            val session = intent.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, AudioEffect.ERROR)
            if (session <= 0) return
            val pkg = intent.getStringExtra(AudioEffect.EXTRA_PACKAGE_NAME)?.takeIf { it.length in 1..255 && PKG.matches(it) }
            when (intent.action) {
                AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION -> core.onSession(session, pkg, true)
                AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION -> core.onSession(session, pkg, false)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        core = Core.get(this)
        createChannel()
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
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
            launch {
                combine(
                    core.monitor.headset,
                    core.store.state.map { it.lockScreenBattery }.distinctUntilChanged(),
                    core.batteryHistory.all,
                    combine(core.target, core.store.state.map { s -> s.devices.mapValues { it.value.nickname } }.distinctUntilChanged(), Strings.language) { t, names, l -> Triple(t, names, l) },
                    core.sleepTimer.remainingMin,
                ) { h, lock, history, t, sleep ->
                    // The history counts too: the time-left estimate appears once enough samples exist.
                    listOf(t, sleep, h?.let { Triple(it.name, it.brand?.let { b -> listOf(b.left, b.right, b.case, b.single) }, it.battery) }, lock, h?.let { history[it.address]?.lastOrNull() })
                }.distinctUntilChanged()
                    .collect { getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification()) }
            }
            // The channels' names stand in Android's settings.
            launch { Strings.language.drop(1).collect { createChannel() } }
            launch {
                val settings = core.store.state.map { Triple(it.lowBatteryAlert, it.lowBatteryLevel, it.caseAlert) }.distinctUntilChanged()
                combine(core.monitor.headset, settings) { h, s -> h to s }.collect { (h, s) ->
                    val (on, level, case) = s
                    // Off: forget what was seen, so turning alerts on with a low battery warns at once.
                    if (!on) { lowBattery.reset(); return@collect }
                    val warn = lowBattery.check(h, level.coerceIn(5, 50), case)
                    if (h != null) BatteryAlerts.show(this@AudwynService, nameOf(h.address, h.name), warn)
                }
            }
            launch {
                core.monitor.headset.collect { h ->
                    val s = core.store.state.value
                    val act = earPause.update(h?.address, h?.brand?.takeIf { it.wearTrusted }?.inEar, s.earPause, EarPause.isPlaying(this@AudwynService), SystemClock.elapsedRealtime())
                    EarPause.send(this@AudwynService, act)
                }
            }
            launch { SpeechDuck(this@AudwynService).follow(core.monitor.headset.map { it?.brand?.talking == true }) }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Every startForegroundService call must be answered with startForeground, even when already running.
        if (job != null) runCatching {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        job?.cancel()
        runCatching { unregisterReceiver(sessions) }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, S(R.string.channel_name), NotificationManager.IMPORTANCE_MIN).apply {
            setShowBadge(false)
        })
        // Channel importance can't change after creation, so the visible variant is its own channel.
        nm.createNotificationChannel(NotificationChannel(CHANNEL_VISIBLE, S(R.string.channel_battery_status), NotificationManager.IMPORTANCE_LOW).apply {
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        })
        BatteryAlerts.createChannel(this)
    }

    private fun nameOf(key: String, name: String) =
        dev.mainstein.audwyn.ui.Labels.of(core.store.state.value.devices, key, name)

    private fun notification(): Notification {
        val h = core.monitor.headset.value
        val t = core.target.value
        val sleep = SleepTimer.minutes(core.sleepTimer.remainingSec.value)?.let { S(R.string.sleep_notif, dev.mainstein.audwyn.ui.formatDuration(it)) }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val status = when {
            h == null && t != null -> nameOf(t.key, t.name)
            h == null -> S(if (sleep == null) R.string.no_headset else R.string.no_headset_2)
            else -> {
                val b = h.brand
                val parts = listOfNotNull(
                    b?.left?.let { "L $it%" }, b?.right?.let { "R $it%" }, b?.case?.let { S(R.string.case_1, it) },
                    (b?.single ?: h.battery)?.takeIf { b?.left == null && b?.right == null }?.let { "$it%" },
                )
                val left = core.batteryHistory.all.value[h.address]?.let { dev.mainstein.audwyn.data.BatteryMath.minutesLeft(it, System.currentTimeMillis() / 1000) }
                val all = parts + listOfNotNull(left?.let { S(R.string.about_left_2, dev.mainstein.audwyn.ui.formatDuration(it)) })
                val name = nameOf(h.address, h.name)
                if (all.isEmpty()) name else "$name · ${all.joinToString(" · ")}"
            }
        }
        val text = listOfNotNull(status, sleep).joinToString(" · ")
        val visible = core.store.state.value.lockScreenBattery
        return NotificationCompat.Builder(this, if (visible) CHANNEL_VISIBLE else CHANNEL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(S(R.string.app_name))
            .setContentText(text)
            // Battery, time left and timer can be more than one line holds: opened up, all of it shows.
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    companion object {
        private const val TAG = "AudwynService"
        private const val CHANNEL = "status"
        private const val CHANNEL_VISIBLE = "battery_status"
        private const val NOTIFICATION_ID = 1
        private val PKG = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")

        fun start(context: Context) {
            if (!Core.get(context).monitor.hasPermission()) return
            try {
                ContextCompat.startForegroundService(context, Intent(context, AudwynService::class.java))
            } catch (e: Exception) {
                Log.i(TAG, "Service start refused: ${e.message}")
            }
        }
    }
}
