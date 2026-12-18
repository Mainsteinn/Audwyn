package dev.mainstein.tunelace.bt

/** The A2DP codec in use, read from the platform's BluetoothCodecStatus. */
data class CodecInfo(val type: Int, val sampleRate: Int, val bits: Int, val specific1: Long) {

    val name: String get() = when (type) {
        0 -> "SBC"; 1 -> "AAC"; 2 -> "aptX"; 3 -> "aptX HD"; 4 -> "LDAC"; 5 -> "LC3"; 6 -> "Opus"
        else -> "Codec $type"
    }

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
        4 -> when (specific1 % 10) {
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
        if (k != null) append(" · ").append(k).append(" kbps") else if (type == 4) append(" · adaptive")
    }

    val detail: String get() = buildString {
        if (sampleRateHz > 0) append(sampleRateHz / 1000.0).append(" kHz")
        if (bitDepth > 0) { if (isNotEmpty()) append(" / "); append(bitDepth).append("-bit") }
    }.replace(".0 kHz", " kHz")

    companion object {
        /** Reads a BluetoothCodecStatus (hidden before API 33, public since) without linking against it. */
        fun from(status: Any?): CodecInfo? = runCatching {
            if (status == null) return null
            val cfg = status.javaClass.getMethod("getCodecConfig").invoke(status) ?: return null
            val c = cfg.javaClass
            CodecInfo(
                (c.getMethod("getCodecType").invoke(cfg) as Number).toInt(),
                (c.getMethod("getSampleRate").invoke(cfg) as Number).toInt(),
                (c.getMethod("getBitsPerSample").invoke(cfg) as Number).toInt(),
                (c.getMethod("getCodecSpecific1").invoke(cfg) as Number).toLong(),
            )
        }.getOrNull()
    }
}
