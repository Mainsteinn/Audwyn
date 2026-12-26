package dev.mainstein.audwyn.bt

import android.content.Context

/**
 * The headset makers' own apps. A phone opens a headset's controls for one app at a time, so none of these can reach
 * them while Audwyn holds the link (see DeviceProfile.shareLink).
 */
object MakerApps {
    /**
     * Earbud settings that are part of a phone: OnePlus, OPPO and realme open the first from their Bluetooth settings,
     * OnePlus phones with Android 11 had the second.
     */
    private val BUILT_IN = listOf("com.oplus.melody", "com.oneplus.twspods")

    data class App(val pkg: String, val name: String)

    /** The apps for [h], the one its owner most likely uses first. Empty for a brand whose app isn't known here. */
    internal fun packages(h: Headset): List<String> {
        val n = h.model.lowercase()
        fun lists(vararg service: java.util.UUID) = service.any { it.toString() in h.services }
        return when {
            isHeyTap(h) -> BUILT_IN + listOf("com.heytap.headset", "com.realme.link")
            lists(SamsungBuds.SPP_NEW) || n.contains("galaxy") -> listOf("com.samsung.android.app.watchmanager")
            lists(SonyMdr.V2_UUID, SonyMdr.V1_UUID) -> listOf("com.sony.songpal.mdr")
            lists(NothingEar.UUID_NOTHING) || NothingEar.matches(n) -> listOf("com.nothing.smartcenter")
            lists(XiaomiBuds.UUID_CTRL) || n.contains("redmi buds") || n.contains("xiaomi buds") -> listOf("com.mi.earphone")
            SoundcoreBuds.matches(n) -> listOf("com.oceanwing.soundcore")
            SennheiserGaia.matches(n) -> listOf("com.sennheiser.control")
            JblProtocol4.matches(n) -> listOf("jbl.stc.com")
            n.contains("beats") -> listOf("com.apple.bnd")
            else -> emptyList()
        }
    }

    private fun isHeyTap(h: Headset) = OppoBuds.UUID_VENDOR.toString() in h.services || OppoBuds.matches(h.model.lowercase())

    /** Whether this phone comes with settings for [h] of its own. Its owner never installed them and expects them to work. */
    fun builtIn(context: Context, h: Headset): Boolean = h.headphones && isHeyTap(h) && BUILT_IN.any { find(context, it) != null }

    /** The app for [h] that is on this phone, or null. */
    fun installed(context: Context, h: Headset): App? = packages(h).firstNotNullOfOrNull { find(context, it) }

    private fun find(context: Context, pkg: String): App? = runCatching {
        val pm = context.packageManager
        pm.getApplicationInfo(pkg, 0).takeIf { it.enabled }?.let { App(pkg, pm.getApplicationLabel(it).toString()) }
    }.getOrNull()
}
