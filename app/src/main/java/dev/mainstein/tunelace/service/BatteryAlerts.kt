package dev.mainstein.tunelace.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import dev.mainstein.tunelace.R
import dev.mainstein.tunelace.bt.Headset
import dev.mainstein.tunelace.ui.MainActivity

/**
 * Decides when a battery is low enough to tell the user: once when a part drops to the chosen level and once more at
 * 10 %, again only after it has charged well above the level. Pure, so it can be tested without Android.
 */
class LowBatteryWatch {
    private val alerted = HashMap<String, Int>()
    private var address: String? = null

    /** Returns the parts to warn about now, as (label, level), e.g. ("Left earbud", 18). */
    fun check(h: Headset?, threshold: Int, case: Boolean = false): List<Pair<String, Int>> {
        if (h == null) return emptyList()
        if (h.address != address) { address = h.address; alerted.clear() }
        val b = h.brand
        val parts = buildList {
            if (b?.left != null || b?.right != null) {
                b.left?.let { add(Triple("left", "Left earbud", it to b.leftCharging)) }
                b.right?.let { add(Triple("right", "Right earbud", it to b.rightCharging)) }
                if (case) b.case?.let { add(Triple("case", "Case", it to b.caseCharging)) }
            } else (b?.single ?: h.battery)?.let { add(Triple("main", "Headset", it to (b?.leftCharging == true))) }
        }
        val out = ArrayList<Pair<String, Int>>()
        for ((key, label, v) in parts) {
            val (level, charging) = v
            if (level !in 0..100) continue
            val stage = when {
                charging -> 0
                level <= CRITICAL && threshold > CRITICAL -> 2
                level <= threshold -> 1
                else -> 0
            }
            val before = alerted[key] ?: 0
            if (stage > before) out += label to level
            // Drop the memory once it charged clearly above the level, so the next discharge warns again.
            if (stage > before) alerted[key] = stage
            else if (charging || level > threshold + 5) alerted.remove(key)
        }
        return out
    }

    companion object { const val CRITICAL = 10 }
}

object BatteryAlerts {
    private const val CHANNEL = "low_battery"
    private const val ID = 2

    fun createChannel(context: Context) {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.channel_low_battery), NotificationManager.IMPORTANCE_DEFAULT),
        )
    }

    fun show(context: Context, headsetName: String, parts: List<Pair<String, Int>>) {
        if (parts.isEmpty()) return
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val text = parts.joinToString(" · ") { (label, level) -> "$label $level%" }
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("$headsetName battery low")
            .setContentText(text)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()
        runCatching { context.getSystemService(NotificationManager::class.java).notify(ID, n) }
    }
}
