package dev.mainstein.audwyn.service

import dev.mainstein.audwyn.S
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import dev.mainstein.audwyn.R
import dev.mainstein.audwyn.bt.Headset
import dev.mainstein.audwyn.ui.MainActivity

/**
 * Decides when a battery is low enough to tell the user: once when a part drops to the chosen level and once more at
 * 10 %, again only after it has charged well above the level. Pure, so it can be tested without Android.
 */
class LowBatteryWatch {
    /** What was warned about, per headset: going back and forth between two of them must not warn twice. */
    private val seen = HashMap<String, HashMap<String, Int>>()

    fun reset() = seen.clear()

    /** Returns the parts to warn about now, as (label string id, level), e.g. (R.string.left_earbud, 18). */
    fun check(h: Headset?, threshold: Int, case: Boolean = false): List<Pair<Int, Int>> {
        if (h == null) return emptyList()
        val alerted = seen.getOrPut(h.address) { HashMap() }
        val b = h.brand
        // Android knows one level at first, the earbuds report theirs later and stop when the link drops:
        // the same low battery under another name is no news.
        if (b?.left != null || b?.right != null) alerted.remove("main")?.let { s -> for (k in BUDS) alerted[k] = maxOf(s, alerted[k] ?: 0) }
        else if (b?.single != null || h.battery != null) BUDS.mapNotNull(alerted::remove).maxOrNull()?.let { alerted["main"] = maxOf(it, alerted["main"] ?: 0) }
        val parts = buildList {
            if (b?.left != null || b?.right != null) {
                b.left?.let { add(Triple("left", R.string.left_earbud, it to b.leftCharging)) }
                b.right?.let { add(Triple("right", R.string.right_earbud, it to b.rightCharging)) }
                if (case) b.case?.let { add(Triple("case", R.string.case_label, it to b.caseCharging)) }
            } else (b?.single ?: h.battery)?.let { add(Triple("main", R.string.headset, it to (b?.leftCharging == true))) }
        }
        val out = ArrayList<Pair<Int, Int>>()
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

    companion object {
        const val CRITICAL = 10
        private val BUDS = listOf("left", "right")
    }
}

object BatteryAlerts {
    private const val CHANNEL = "low_battery"
    private const val ID = 2

    fun createChannel(context: Context) {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, S(R.string.channel_low_battery), NotificationManager.IMPORTANCE_DEFAULT),
        )
    }

    fun show(context: Context, headsetName: String, parts: List<Pair<Int, Int>>) {
        if (parts.isEmpty()) return
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val text = parts.joinToString(" · ") { (label, level) -> S(label) + " $level%" }
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(S(R.string.battery_low, headsetName))
            .setContentText(text)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()
        runCatching { context.getSystemService(NotificationManager::class.java).notify(ID, n) }
    }
}
