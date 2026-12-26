package dev.mainstein.audwyn.bt

/**
 * Reads the status AirPods, and Beats with Apple's chip, broadcast over Bluetooth LE: Apple's "proximity pairing" message inside the manufacturer
 * data. Anyone nearby can send such a message, so every field is checked and nothing here is trusted to control music.
 */
object AirPodsParser {
    const val APPLE = 0x004C
    const val TYPE = 0x07
    const val LENGTH = 0x19
    /** Shown in the headset report as the source of the levels. */
    const val PROTOCOL = "AirPods and Beats broadcast"

    /** Battery levels in percent, null when AirPods don't report them. */
    data class Status(
        val model: Int,
        val left: Int?, val right: Int?, val case: Int?, val single: Int?,
        val leftCharging: Boolean, val rightCharging: Boolean, val caseCharging: Boolean,
        val leftInEar: Boolean?, val rightInEar: Boolean?,
    ) {
        /** Adds this to what was known. The case only reports while an earbud is in it, so its last level is kept. */
        fun toState(before: BrandState?) = BrandState(
            left = left, right = right, case = case ?: before?.case, single = single,
            leftCharging = leftCharging, rightCharging = rightCharging, caseCharging = caseCharging,
            noiseSettable = false, protocol = PROTOCOL,
            leftInEar = leftInEar, rightInEar = rightInEar, wearTrusted = false,
            model = before?.model,
        )

        /** Adds this to [before], what their controls said while they could be reached. */
        fun over(before: BrandState) = toState(before).let {
            before.copy(
                left = it.left, right = it.right, case = it.case, single = it.single,
                leftCharging = it.leftCharging, rightCharging = it.rightCharging, caseCharging = it.caseCharging,
                leftInEar = it.leftInEar, rightInEar = it.rightInEar, wearTrusted = false,
            )
        }
    }

    fun matches(name: String): Boolean = name.contains("airpods", ignoreCase = true) || name.contains("beats", ignoreCase = true)

    /** [data] is the manufacturer data after Apple's company number. Null for anything but a whole, known message. */
    fun parse(data: ByteArray?): Status? {
        if (data == null || data.size != LENGTH + 2) return null
        fun at(i: Int) = data[i].toInt() and 0xFF
        // Byte 2 is 1 for the status of paired AirPods; other values are pairing requests with another layout.
        if (at(0) != TYPE || at(1) != LENGTH || at(2) != 0x01) return null
        val model = at(3) shl 8 or at(4)
        val known = AppleModel.ofCode(model)
        if (known == null && !apples(model)) return null
        val status = at(5)
        val high = at(6) shr 4; val low = at(6) and 0xF
        val charging = at(7) shr 4
        fun bit(v: Int, n: Int) = v shr n and 1 == 1
        // One battery, normally in the low half; the other half is only a fallback.
        if (known?.headphones == true) return Status(
            model, left = null, right = null, case = null, single = level(low) ?: level(high),
            leftCharging = (level(low) ?: level(high)) != null && bit(charging, 0), rightCharging = false, caseCharging = false, leftInEar = null, rightInEar = null,
        )
        // The earbud that talks to the phone comes first; when that is the right one, both sides swap places.
        val flipped = !bit(status, 5)
        val inCase = bit(status, 6)
        val left = level(if (flipped) high else low); val right = level(if (flipped) low else high)
        val case = level(at(7) and 0xF)
        return Status(
            model, left, right, case, single = null,
            leftCharging = left != null && bit(charging, if (flipped) 1 else 0),
            rightCharging = right != null && bit(charging, if (flipped) 0 else 1),
            caseCharging = case != null && bit(charging, 2),
            leftInEar = bit(status, if (flipped xor inCase) 3 else 1),
            rightInEar = bit(status, if (flipped xor inCase) 1 else 3),
        )
    }

    /** Tenths, 0 to 10; 15 means unknown, and anything between is not a level. */
    private fun level(nibble: Int): Int? = (nibble * 10).takeIf { nibble in 0..10 }

    /** Every number so far ends like this. One that isn't known yet is a newer pair of earbuds. */
    private fun apples(model: Int) = model and 0xFF == 0x20 && model shr 8 in 0x01..0x3F
}

/**
 * Decides which broadcast belongs to the connected AirPods. They hide behind a changing address, so the closest ones
 * win: weak signals are ignored, and another pair takes over only when it is clearly stronger or the first fell silent.
 */
class AirPodsPicker {
    private var address: String? = null
    private var model = 0
    private var rssi = 0
    private var seen = 0L

    fun accept(from: String, model: Int, rssi: Int, now: Long): Boolean {
        if (rssi < MIN_RSSI || rssi > 20) return false
        val same = from == address
        // While the first one still talks, a different model can only be someone else's. After a silence the choice is
        // open again, in case the first one was the stranger.
        val silent = now - seen >= SILENT_MS
        if (address != null && !same && !silent && (model != this.model || rssi < this.rssi + MARGIN)) return false
        if (address != null && same && model != this.model) return false
        address = from; this.model = model; this.rssi = rssi; seen = now
        return true
    }

    /** Leaves out [ms] in which nobody listened. */
    fun skip(ms: Long) { seen += ms }

    fun reset() { address = null }

    companion object {
        const val MIN_RSSI = -70
        private const val MARGIN = 15
        const val SILENT_MS = 30_000L
    }
}
