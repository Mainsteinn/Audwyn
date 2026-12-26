package dev.mainstein.audwyn.bt

/**
 * The AirPods and Beats that are told apart. Their Bluetooth name often isn't enough: "AirPods Pro" are three models with
 * a sound of their own each. They say which one they are in the status they broadcast and, once connected, by the
 * number Apple prints on them.
 */
internal enum class AppleModel(
    val title: String,
    /** The number in the broadcast. */
    val code: Int?,
    /** Apple's model numbers. */
    private val numbers: List<String> = emptyList(),
    /** The AutoEq measurement made of this very model. */
    val measured: String? = null,
    /** Whether it has noise control, or null where that isn't certain. */
    val noise: Boolean? = null,
    /** Whether it can blend cancelling and transparency by itself. */
    val adaptive: Boolean = false,
    /** Headphones have one battery and no case. */
    val headphones: Boolean = false,
) {
    AIRPODS_1("AirPods 1", 0x0220, listOf("A1523", "A1722"), "Apple AirPods (1st generation)", noise = false),
    AIRPODS_2("AirPods 2", 0x0F20, listOf("A2032", "A2031"), "Apple AirPods (2nd generation)", noise = false),
    AIRPODS_3("AirPods 3", 0x1320, listOf("A2565", "A2564"), "Apple AirPods (3rd generation)", noise = false),
    AIRPODS_4("AirPods 4", 0x1920, listOf("A3053", "A3050", "A3054"), "Apple AirPods 4", noise = false),
    AIRPODS_4_ANC("AirPods 4 (ANC)", 0x1B20, listOf("A3056", "A3055", "A3057"), "Apple AirPods 4 (ANC on)", noise = true, adaptive = true),
    // Its number in the broadcast isn't known yet, nor what it can do: it says that itself.
    AIRPODS_5("AirPods 5", null, listOf("A3531", "A3532", "A3533", "A3439", "A3440", "A3441")),
    PRO_1("AirPods Pro", 0x0E20, listOf("A2084", "A2083"), "Apple AirPods Pro", noise = true),
    PRO_2("AirPods Pro 2", 0x1420, listOf("A2931", "A2699", "A2698"), "Apple AirPods Pro 2 (ANC mode)", noise = true, adaptive = true),
    PRO_2_USB("AirPods Pro 2 (USB-C)", 0x2420, listOf("A3047", "A3048", "A3049"), "Apple AirPods Pro 2 (ANC mode)", noise = true, adaptive = true),
    PRO_3("AirPods Pro 3", 0x2720, listOf("A3063", "A3064", "A3065"), noise = true, adaptive = true),
    MAX_1("AirPods Max", 0x0A20, listOf("A2096"), "Apple AirPods Max", noise = true, headphones = true),
    MAX_1_USB("AirPods Max (USB-C)", 0x1F20, listOf("A3184"), "Apple AirPods Max", noise = true, headphones = true),
    MAX_2("AirPods Max 2", 0x2D20, listOf("A3454"), noise = true, adaptive = true, headphones = true),

    POWERBEATS_PRO("Powerbeats Pro", 0x0B20, measured = "Beats Powerbeats Pro", noise = false),
    POWERBEATS_PRO_2("Powerbeats Pro 2", 0x1D20, measured = "Beats PowerBeats Pro 2"),
    STUDIO_BUDS("Beats Studio Buds", 0x1120, measured = "Beats Studio Buds"),
    STUDIO_BUDS_PLUS("Beats Studio Buds +", 0x1620, measured = "Beats Studio Buds +"),
    FIT_PRO("Beats Fit Pro", 0x1220, measured = "Beats Fit Pro"),
    SOLO_BUDS("Beats Solo Buds", 0x2620, measured = "Beats Solo Buds", noise = false),
    POWERBEATS_3("Powerbeats3", 0x0320, measured = "Beats Powerbeats3 Wireless", noise = false, headphones = true),
    POWERBEATS_4("Powerbeats", 0x0D20, measured = "Beats Beats Powerbeats 4", noise = false, headphones = true),
    BEATS_X("BeatsX", 0x0520, measured = "Beats X", noise = false, headphones = true),
    FLEX("Beats Flex", 0x1020, measured = "Beats Flex", noise = false, headphones = true),
    SOLO_3("Beats Solo3", 0x0620, measured = "Beats Solo3 Wireless (2018)", noise = false, headphones = true),
    SOLO_PRO("Beats Solo Pro", 0x0C20, measured = "Beats Solo Pro", headphones = true),
    SOLO_4("Beats Solo 4", 0x2520, measured = "Beats Solo 4", noise = false, headphones = true),
    STUDIO_3("Beats Studio3", 0x0920, measured = "Beats Studio3 Wireless", headphones = true),
    STUDIO_PRO("Beats Studio Pro", 0x1720, measured = "Beats Studio Pro", headphones = true);

    /**
     * Whether a headset that calls itself [name] can be this one. A broadcast may come from someone else's: AirPods that
     * say "Pro" are never taken for the plain ones next to them, and a name without a model fits none.
     */
    fun fits(name: String): Boolean {
        val n = squeeze(name); val t = squeeze(title.substringBefore('('))
        val family = FAMILIES.firstOrNull { it in n } ?: return n.contains(t)
        return t.startsWith(family) && FAMILIES.first { t.startsWith(it) } == family
    }

    companion object {
        /** The names AirPods go by, the longer ones first. */
        private val FAMILIES = listOf("airpodspro", "airpodsmax", "airpods")
        private fun squeeze(s: String) = s.lowercase().filter { it.isLetterOrDigit() || it == '+' }

        fun ofCode(code: Int): AppleModel? = entries.firstOrNull { it.code == code }
        fun ofNumber(number: String): AppleModel? = entries.firstOrNull { number in it.numbers }
        fun ofTitle(title: String?): AppleModel? = entries.firstOrNull { it.title == title }
    }
}

/**
 * Works out from broadcasts which AirPods are connected. Those of a stranger nearby look the same, so it takes many in a
 * row that name one model, which fits the name of the connected ones and their battery level as Android reads it.
 */
internal class AppleModelGuess {
    private var model: AppleModel? = null
    private var count = 0

    /** The exact model once [status] settles it, or null while it is open. */
    fun add(status: AirPodsParser.Status, h: Headset): String? {
        val m = AppleModel.ofCode(status.model)
        val level = listOfNotNull(status.left, status.right).minOrNull() ?: status.single
        val near = h.battery == null || level == null || kotlin.math.abs(h.battery - level) <= NEAR
        if (m == null || !near || !m.fits(h.model)) { clear(); return null }
        if (m == model) count++ else { model = m; count = 1 }
        return m.title.takeIf { count >= ENOUGH }
    }

    fun clear() { model = null; count = 0 }

    companion object {
        const val ENOUGH = 10
        /** In percent. Both readings are rounded to tenths. */
        private const val NEAR = 10
    }
}
