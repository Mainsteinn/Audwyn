package dev.mainstein.audwyn.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Settings backup to a file the user picks. Android backup is off for this app, so this is how settings survive a
 * reinstall or move to a new phone. A restored file is untrusted input: its size is capped and every value bounded.
 */
object Backup {
    const val MAX_BYTES = 1024 * 1024
    private const val FORMAT = "audwyn-settings"
    /** Backups saved before the app was renamed. */
    private const val OLD_FORMAT = "tunelace-settings"
    private const val VERSION = 2
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; encodeDefaults = false; prettyPrint = true }

    @Serializable
    private data class File(val format: String = "", val version: Int = 1, val state: AppState = AppState())

    fun export(state: AppState): String = json.encodeToString(File.serializer(), File(FORMAT, VERSION, state.copy(lastBackup = 0, appleLink = false)))

    /** The settings in [text], or null when it isn't an Audwyn backup. The notices already seen on this phone ([current]) stay seen, even with an older backup. */
    fun restore(text: String, current: AppState? = null): AppState? {
        if (text.length > MAX_BYTES) return null
        val f = runCatching { json.decodeFromString(File.serializer(), text) }.getOrNull() ?: return null
        if (f.format != FORMAT && f.format != OLD_FORMAT) return null
        // Older backups are upgraded; a newer one is read as far as this version understands it.
        val s = sanitize(f.state.upgraded())
        return s.copy(
            onboarded = true,
            askView = false,
            lastBackup = current?.lastBackup ?: 0,
            disclaimerAccepted = s.disclaimerAccepted || current?.disclaimerAccepted == true,
            seenVersion = maxOf(s.seenVersion, current?.seenVersion ?: 0),
            // Counting listening time is a privacy choice made on this phone: a backup never turns it on by itself.
            listeningTime = current?.listeningTime ?: false,
            theme = s.theme.coerceIn(0, 3),
            // About the phone, not about the settings.
            appleLink = current?.appleLink ?: false,
        )
    }

    fun sanitize(s: AppState): AppState = s.copy(
        devices = s.devices.entries.take(MAX_DEVICES).associate { (address, p) ->
            address.take(MAX_KEY) to p.copy(
                name = p.name.take(100),
                preset = p.preset.copy(name = p.preset.name.take(200)),
                custom = p.custom.sanitized(),
                model = p.model?.take(200),
                appPresets = p.appPresets.entries.take(MAX_APPS).associate { (k, v) -> k.take(255) to v.copy(name = v.name.take(200)) },
                appNoise = p.appNoise.entries.take(MAX_APPS).associate { (k, v) -> k.take(255) to v },
                bass = finite(p.bass).coerceIn(-6f, 6f),
                treble = finite(p.treble).coerceIn(-6f, 6f),
                balance = finite(p.balance).coerceIn(-AppState.BALANCE, AppState.BALANCE),
                measurement = p.measurement?.take(100),
                exact = p.exact?.take(100),
                strength = (if (p.strength.isFinite()) p.strength else 1f).coerceIn(0f, 1f),
                connectVolume = p.connectVolume?.coerceIn(0, 100),
                noiseStrength = p.noiseStrength?.takeIf { it in dev.mainstein.audwyn.bt.HuaweiBuds.STRENGTHS },
                limiterThreshold = (if (p.limiterThreshold.isFinite()) p.limiterThreshold else -0.5f).coerceIn(AppState.LIMITER, 0f),
                tilt = dev.mainstein.audwyn.audio.Tilt.clean(p.tilt),
                nightStart = night(p).first,
                nightEnd = night(p).second,
                nickname = DeviceProfile.cleanNickname(p.nickname),
                hearing = p.hearing?.let(::hearing)?.takeIf { it.isValid },
            )
        },
        hearing = hearing(s.hearing) ?: HearingProfile(),
        saved = s.saved.entries.filter { it.key.isNotBlank() }.take(AppState.MAX_SAVED).associate { (k, v) -> k.trim().take(AppState.MAX_NAME) to v.sanitized() },
        lowBatteryLevel = s.lowBatteryLevel.coerceIn(5, 50),
    )

    private fun hearing(h: HearingProfile): HearingProfile? = h.takeIf {
        h.freqs.size <= 32 && h.left.size <= 32 && h.right.size <= 32 && (h.freqs + h.left + h.right).all { it.isFinite() } && h.freqs.all { it in 20f..20000f }
    }?.let { h.copy(left = h.left.map { it.coerceIn(-20f, 100f) }, right = h.right.map { it.coerceIn(-20f, 100f) }) }

    /** Hours of the day; a window without length becomes the default one. */
    private fun night(p: DeviceProfile): Pair<Int, Int> {
        val start = p.nightStart.coerceIn(0, 23); val end = p.nightEnd.coerceIn(0, 23)
        return if (start == end) NightWindow.START to NightWindow.END else start to end
    }

    private fun finite(v: Float) = if (v.isFinite()) v else 0f
    private const val MAX_DEVICES = 64
    /** A Bluetooth address, or "wired:usb:" and the name of a USB device, see WiredWatch. */
    private const val MAX_KEY = 100
    private const val MAX_APPS = 200
}
