package dev.mainstein.audwyn.bt

import dev.mainstein.audwyn.R

/** The A2DP codec in use, read from the platform's BluetoothCodecStatus. */
data class CodecInfo(
    /** Android's number for it: the place in [NAMES], or another one for a codec that only some phones have. */
    val type: Int,
    val sampleRate: Int,
    val bits: Int,
    val specific1: Long,
    /** What the phone calls a codec that isn't in [NAMES], such as LHDC. */
    val title: String? = null,
) {
    val name: String get() = title ?: NAMES.getOrNull(type) ?: dev.mainstein.audwyn.S(R.string.codec_unknown, type)

    val sampleRateHz: Int get() = when (sampleRate) {
        0x1 -> 44100; 0x2 -> 48000; 0x4 -> 88200; 0x8 -> 96000; 0x10 -> 176400; 0x20 -> 192000; else -> 0
    }

    val bitDepth: Int get() = when (bits) { 0x1 -> 16; 0x2 -> 24; 0x4 -> 32; else -> 0 }

    /** Nominal bit rate in kbps, or null when the codec varies it (LDAC adaptive, LC3, Opus). */
    val kbps: Int? get() = when (type) {
        0 -> 328
        1 -> 256
        2 -> if (sampleRateHz == 44100) 352 else 384
        3 -> if (sampleRateHz == 44100) 529 else 576
        // 0 means the phone didn't say; the quality index is then unknown.
        4 -> if (specific1 <= 0L || sampleRateHz == 0) null else when (specific1 % 10) {
            0L -> if (sampleRateHz % 44100 == 0) 909 else 990
            1L -> if (sampleRateHz % 44100 == 0) 606 else 660
            2L -> if (sampleRateHz % 44100 == 0) 303 else 330
            else -> null
        }
        else -> null
    }

    val label: String get() = buildString {
        append(name)
        val k = kbps
        // SBC and AAC change their rate with the signal and the link: the number is their ceiling.
        if (k != null) append(" · ").append(if (type == 0 || type == 1) "≤" else "").append(k).append(" kbps") else if (type == 4) append(" · ").append(dev.mainstein.audwyn.S(R.string.codec_adaptive))
    }

    /** A plain explanation of the codec, for the info dialog. */
    @get:androidx.annotation.StringRes
    val about: Int get() = when (type) {
        0 -> R.string.codec_about_sbc
        1 -> R.string.codec_about_aac
        2, 3 -> R.string.codec_about_aptx
        4 -> R.string.codec_about_ldac
        5 -> R.string.codec_about_lc3
        6 -> R.string.codec_about_opus
        else -> R.string.codec_about_other
    }

    val detail: String get() = buildString {
        if (sampleRateHz > 0) append(sampleRateHz / 1000.0).append(" kHz")
        if (bitDepth > 0) { if (isNotEmpty()) append(" / "); append(bitDepth).append("-bit") }
    }.replace(".0 kHz", " kHz")

    companion object {
        private val NAMES = listOf("SBC", "AAC", "aptX", "aptX HD", "LDAC", "LC3", "Opus")
        /** For a codec the phone names but Android has no number for. */
        private const val OTHER = -1

        /** Reads a BluetoothCodecStatus (hidden before API 33, public since) without linking against it. */
        fun from(status: Any?): CodecInfo? = runCatching {
            if (status == null) return null
            val cfg = status.javaClass.getMethod("getCodecConfig").invoke(status) ?: return null
            val c = cfg.javaClass
            val number = (c.getMethod("getCodecType").invoke(cfg) as Number).toInt()
            // Phone makers count their own codecs as they like, even with numbers Android has since given to others: the name decides.
            val title = nameOf(cfg)
            val known = NAMES.indexOfFirst { plain(it) == title?.let(::plain) }
            CodecInfo(
                if (known >= 0) known else if (title != null) OTHER else number,
                (c.getMethod("getSampleRate").invoke(cfg) as Number).toInt(),
                (c.getMethod("getBitsPerSample").invoke(cfg) as Number).toInt(),
                (c.getMethod("getCodecSpecific1").invoke(cfg) as Number).toLong(),
                title.takeIf { known < 0 },
            )
        }.getOrNull()

        /** The phone's name for the codec of [config]: asked for on Android 15 and newer, read from its description before. */
        private fun nameOf(config: Any): String? = (
            runCatching { config.javaClass.getMethod("getExtendedCodecType").invoke(config)!!.let { it.javaClass.getMethod("getCodecName").invoke(it) as String } }.getOrNull()
                ?: Regex("codecName:([^,}]+)").find(config.toString())?.groupValues?.get(1)
            )?.trim()?.take(24)?.takeIf { plain(it).isNotEmpty() && !it.contains("unknown", ignoreCase = true) && !it.contains("invalid", ignoreCase = true) }

        private fun plain(name: String) = name.lowercase().filter { it.isLetterOrDigit() }
    }
}
