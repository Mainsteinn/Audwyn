package dev.mainstein.audwyn.bt

import java.util.UUID

/**
 * OnePlus Buds, OPPO Enco and realme Buds (the same HeyTap protocol).
 *
 * Frame: `AA`, length of the rest as an unsigned LEB128 number, flags (0 from the phone; the lowest two bits mark a
 * slice of a long message, 8 can mean two more bytes after the payload), 0, then little endian: command (16 bit),
 * number, payload length (16 bit), payload. An answer has command bit 0x8000 and, most of the time, the number of the
 * question; its payload starts with a status, 0 for accepted. There is no checksum.
 *
 * The earbuds are asked one thing at a time: a question waits in [queue] until the one before it is answered. What a
 * model can do is in its answer to the first one (0100): bits, lowest first, that each stand for a few commands. A
 * command it doesn't know gets no answer at all, and neither does a subscription to something it doesn't offer (0200).
 *
 * Noise control (010C to read, 0404 to set, pushed as 03) has two dialects, see [realme].
 */
class OppoBuds(
    /** The model's name in lower case. */
    model: String = "",
    services: Collection<UUID> = emptyList(),
    private val clock: () -> Long = ::monotonicMs,
    private val unixSeconds: () -> Long = { System.currentTimeMillis() / 1000 },
) : BrandProtocol {
    override val name = "HeyTap"
    /** Where a headset has the maker's service, its plain serial port belongs to something else. */
    override val uuids: List<UUID> = when {
        UUID_VENDOR in services -> listOf(UUID_VENDOR)
        UUID_OLDER in services -> listOf(UUID_OLDER)
        else -> listOf(UUID_VENDOR, UUID_SPP)
    }
    override val initialState = BrandState()

    private class Ask(val command: Int, val payload: ByteArray = ByteArray(0), val again: Boolean = false, val instead: ByteArray? = null)

    private val buf = FrameBuffer()
    private var number = 0
    private val queue = ArrayDeque<Ask>()
    private var waiting: Ask? = null
    private var askedAt = 0L

    /** The commands this model has, one bit for each group; null until it said so. */
    private var able: ByteArray? = null
    private var asked = false
    private var knowsBattery = false
    /** What the earbuds said they would tell on their own. */
    private var told = emptyList<Int>()
    private var batteryAt = 0L
    private var noiseAt = 0L

    /**
     * Which numbers stand for which noise mode. realme sets and reports a mode with the same one: 1 off, 2 transparency,
     * 4, 8, 16 and 32 cancelling. OnePlus and OPPO set 1 off, 2 cancelling at its last strength, 4 transparency, and
     * report 8 off, 2, 16, 32, 64, 128 or 2048 cancelling, 256 or 512 transparency.
     */
    private var realme = model.contains("realme") || model.contains("dizo")
    /** Whether the dialect is settled, by the name or by a number only one of them has. */
    private var certain = realme
    /** The last mode as the earbuds put it, in case the dialect is only settled after it. */
    private var reported = 0
    /** realme: the cancelling strength last in use, which switching it back on returns to. */
    private var strength = 0x08
    /** OnePlus and OPPO: whether cancelling was last set to adapt by itself, a mode of its own there. */
    private var adaptive = false
    /** Whether this model tells ears from air at all: one without a sensor always says "out". */
    private var senses = false

    override fun hello(): List<ByteArray> {
        queue += Ask(CMD_BATTERY)
        queue += Ask(CMD_ABLE)
        return next()
    }

    private fun can(bit: Int): Boolean {
        val b = able ?: return true
        return bit / 8 < b.size && b[bit / 8].toInt() shr (bit % 8) and 1 != 0
    }

    /** Queues everything else, once it is known what this model can do, or that it won't say. */
    private fun askRest() {
        if (asked) return
        asked = true
        if (can(BIT_NOISE)) { askNoise(); queue += Ask(CMD_NOISE_GET, bytes(TYPE_CYCLE, 1)) }
        queue += Ask(CMD_OFFERS)
        if (can(BIT_WEAR)) queue += Ask(CMD_WEAR)
        if (can(BIT_FIRMWARE)) queue += Ask(CMD_FIRMWARE)
        // The very first question can come before the earbuds are ready to listen.
        if (!knowsBattery) queue += Ask(CMD_BATTERY)
    }

    private fun askNoise(first: Boolean = false) {
        queue.removeAll { it.command == CMD_NOISE_GET && it.payload[0].toInt() == TYPE_MODE }
        val ask = Ask(CMD_NOISE_GET, bytes(TYPE_MODE, 1), again = true)
        if (first) queue.addFirst(ask) else queue += ask
    }

    /** Asks to be told about changes. One question for all of them, or one each for models without that. */
    private fun subscribe(offered: List<Int>) {
        told = listOf(BATTERY, WEAR, NOISE).filter { it in offered }
        if (told.isEmpty()) return
        if (can(BIT_SUBSCRIBE)) queue.addFirst(Ask(CMD_SUBSCRIBE, bytes(told.size, *told.toIntArray())))
        else told.reversed().forEach { queue.addFirst(Ask(CMD_SUBSCRIBE_ONE, bytes(it))) }
    }

    override fun readNoise(): List<ByteArray> { askNoise(first = true); return next() }

    /** Sends the next question, unless the last one is still open. */
    private fun next(): List<ByteArray> {
        if (waiting != null) return emptyList()
        val ask = queue.removeFirstOrNull() ?: return emptyList()
        waiting = ask
        askedAt = clock()
        return listOf(frame(ask.command, ask.payload))
    }

    override fun tick(now: Long): List<ByteArray> {
        val open = waiting
        if (open != null) {
            if (now - askedAt < WAIT_MS) return emptyList()
            waiting = null
            // A mode that nobody wants any more isn't worth a second try.
            val old = open.command == CMD_NOISE_SET && queue.any { it.command == CMD_NOISE_SET }
            if (open.again && !old) queue.addFirst(Ask(open.command, open.payload, instead = open.instead))
            else when (open.command) {
                CMD_ABLE -> askRest()
                CMD_OFFERS -> subscribe(listOf(BATTERY, WEAR, NOISE))
            }
            return next()
        }
        if (batteryAt == 0L) { batteryAt = now; noiseAt = now }
        if (now - batteryAt >= (if (BATTERY in told) TOLD_MS else POLL_MS)) { batteryAt = now; queue += Ask(CMD_BATTERY) }
        // Without a word about it when the wearer switches the mode on the earbuds, it has to be looked up.
        if (reported != 0 && NOISE !in told && now - noiseAt >= NOISE_MS) { noiseAt = now; askNoise() }
        return next()
    }

    override fun setNoise(mode: NoiseMode, state: BrandState): List<ByteArray> {
        val value = when (mode) {
            NoiseMode.OFF -> 0x01
            NoiseMode.TRANSPARENCY -> if (realme) 0x02 else 0x04
            NoiseMode.ANC -> if (realme) strength else if (adaptive) 0x0800 else 0x02
            NoiseMode.ADAPTIVE -> return emptyList()
        }
        // For models that turn the general one down: the number of one certain kind.
        val instead = when (mode) {
            NoiseMode.OFF, NoiseMode.ADAPTIVE -> null
            NoiseMode.TRANSPARENCY -> if (realme) null else 0x0100
            NoiseMode.ANC -> if (realme) 0x08 else 0x10
        }.takeIf { it != value }
        queue.removeAll { it.command == CMD_NOISE_SET }
        // Nobody should wait for a question that may never be answered: it is asked again afterwards.
        waiting?.takeIf { it.command != CMD_NOISE_SET }?.let { queue.addFirst(it); waiting = null }
        queue.addFirst(Ask(CMD_NOISE_SET, modeBytes(value), again = true, instead = instead?.let(::modeBytes)))
        return next()
    }

    /** As few bytes as the number needs, lowest first. */
    private fun modeBytes(value: Int) = if (value > 0xFF) bytes(TYPE_MODE, 1, value, value shr 8) else bytes(TYPE_MODE, 1, value)

    override fun receive(data: ByteArray, len: Int, state: BrandState): Pair<List<ByteArray>, BrandState?> {
        buf.append(data, len)
        val out = ArrayList<ByteArray>()
        var s = state
        var any = false
        while (buf.size >= 2) {
            if (buf[0] != PREAMBLE) { buf.drop(1); continue }
            var total = 0
            var shift = 0
            var at = 1
            var complete = false
            while (at < buf.size && at <= 3) {
                val b = buf[at++]
                total = total or ((b and 0x7F) shl shift)
                shift += 7
                if (b and 0x80 == 0) { complete = true; break }
            }
            if (!complete) { if (at > 3) { buf.drop(1); continue }; break }
            if (total < 4 || total > MAX_FRAME) { buf.drop(1); continue }
            if (buf.size < at + total) break
            val packet = buf.bytes.copyOfRange(at, at + total)
            // Slices belong to long messages, which nothing here asks for.
            if (packet[1].toInt() == 0 && packet[0].toInt() and SLICE != 0) { buf.drop(at + total); continue }
            val size = if (total < HEADER) -1 else u16(packet, 5)
            if (packet[1].toInt() != 0 || size < 0 || total - HEADER - size !in 0..2) { buf.drop(1); continue }
            buf.drop(at + total)
            any = true
            val command = u16(packet, 2)
            val p = packet.copyOfRange(HEADER, HEADER + size)
            if (command and ANSWER == 0) {
                if (command == CMD_PUSH) s = pushed(p, s)
                else reply(command)?.let { out += frame(command or ANSWER, it, packet[4].toInt()) }
                continue
            }
            // Some realme models count for themselves instead of repeating the question's number.
            val question = command and ANSWER.inv()
            val open = waiting?.takeIf { it.command == question }
            s = answered(question, open, p, s)
            if (open != null) waiting = null
            out += next()
        }
        return out.capped() to if (any) s.copy(protocol = name) else null
    }

    /**
     * What the earbuds ask the phone. Some drop the connection when nobody tells them the time; the others are whether
     * the app in front matters to them, what this app can do beyond the basics, and its kind of spatial sound: none.
     */
    private fun reply(command: Int): ByteArray? = when (command) {
        ASKS_TIME -> unixSeconds().let { t -> bytes(0, t.toInt(), (t shr 8).toInt(), (t shr 16).toInt(), (t shr 24).toInt()) }
        ASKS_APP -> bytes(0, 1, 0)
        ASKS_ABLE -> bytes(0, 0, 0)
        ASKS_SPATIAL -> bytes(1)
        else -> null
    }

    private fun answered(command: Int, open: Ask?, p: ByteArray, s: BrandState): BrandState {
        val ok = p.isNotEmpty() && p[0].toInt() == 0
        val rest = if (p.isEmpty()) p else p.copyOfRange(1, p.size)
        when (command) {
            CMD_BATTERY -> if (ok) return battery(rest, s)
            CMD_ABLE -> { if (ok && rest.isNotEmpty()) able = rest; askRest() }
            CMD_OFFERS -> if (told.isEmpty()) {
                val codes = if (ok && rest.isNotEmpty()) rest.drop(1).take(rest[0].toInt() and 0xFF).map { it.toInt() and 0xFF } else listOf(BATTERY, WEAR, NOISE)
                subscribe(codes)
            }
            CMD_WEAR -> return wear(if (ok && rest.isNotEmpty()) rest else p, s)
            CMD_FIRMWARE -> if (ok) return s.copy(firmware = firmware(rest) ?: s.firmware)
            CMD_NOISE_GET -> if (ok) return noise(rest, s)
            CMD_NOISE_SET -> {
                // A newer pick is on its way: this answer no longer matters.
                if (open == null || queue.any { it.command == CMD_NOISE_SET }) return s
                val status = p.firstOrNull()?.toInt() ?: 0
                if (status != 0 && status != NOT_WORN && open.instead != null) { queue.addFirst(Ask(CMD_NOISE_SET, open.instead, again = true)); return s }
                // "Accepted" is no promise either: what counts is the mode it reports afterwards.
                askNoise(first = true)
                if (status != 0) return s.copy(noiseKept = true)
            }
        }
        return s
    }

    private fun pushed(p: ByteArray, s: BrandState): BrandState {
        if (p.isEmpty()) return s
        val rest = p.copyOfRange(1, p.size)
        return when (p[0].toInt()) {
            BATTERY -> battery(rest, s)
            WEAR -> wear(rest, s)
            NOISE -> noise(rest, s)
            else -> s
        }
    }

    /** `count, (part, level) …`: 1 left, 2 right, 3 case, top bit = charging. A case with its lid closed is left out. */
    private fun battery(p: ByteArray, s: BrandState): BrandState {
        var out = s
        val parts = parts(p) ?: return s
        knowsBattery = true
        for ((part, raw) in parts) {
            val level = (raw and 0x7F).takeIf { it <= 100 }
            val charging = raw and 0x80 != 0
            out = when (part) {
                1 -> out.copy(left = level, leftCharging = charging)
                2 -> out.copy(right = level, rightCharging = charging)
                3 -> out.copy(case = level, caseCharging = charging)
                else -> out
            }
        }
        return out
    }

    /** `count, (part, state) …`: bit 0 out of the case, bit 1 in an ear, bit 2 lid open. */
    private fun wear(p: ByteArray, s: BrandState): BrandState {
        val parts = parts(p)?.takeIf { l -> l.all { it.first in 1..3 } } ?: return s
        if (parts.any { it.first < 3 && it.second and IN_EAR != 0 }) senses = true
        if (!senses) return s
        return parts.fold(s) { out, (part, state) ->
            when (part) {
                1 -> out.copy(leftInEar = state and IN_EAR != 0)
                2 -> out.copy(rightInEar = state and IN_EAR != 0)
                else -> out
            }
        }
    }

    private fun parts(p: ByteArray): List<Pair<Int, Int>>? {
        val n = p.firstOrNull()?.toInt()?.and(0xFF) ?: return null
        if (n == 0 || p.size < 1 + n * 2) return null
        return List(n) { (p[1 + it * 2].toInt() and 0xFF) to (p[2 + it * 2].toInt() and 0xFF) }
    }

    /** `type, 1, number` with one to four bytes for the number; the shortest messages leave the 1 out. */
    private fun noise(p: ByteArray, s: BrandState): BrandState {
        if (p.size < 2) return s
        val value = if (p.size == 2) p[1].toInt() and 0xFF else {
            var v = 0
            for (i in 2 until minOf(p.size, 6)) v = v or ((p[i].toInt() and 0xFF) shl (8 * (i - 2)))
            v
        }
        when (p[0].toInt()) {
            TYPE_MODE -> {
                // 2 to 5 tell a strength or a list here, not the mode.
                if (p.size > 2 && p[1].toInt() != 1) return s
                // realme has no number this high.
                if (!certain && value >= 0x40) { realme = false; certain = true }
                reported = value
            }
            // The modes a long press steps through, in the numbers that set them: only realme's cancelling has bit 3.
            TYPE_CYCLE -> if (!certain) realme = when {
                value >= 0x40 -> false
                value and 0x08 != 0 -> true
                value and 0x04 != 0 -> false
                else -> realme
            }
            else -> return s
        }
        val mode = modeOf(reported) ?: return s
        return s.copy(noise = if (p[0].toInt() == TYPE_MODE || s.noise != null) mode else null, noiseModes = ALL_MODES)
    }

    private fun modeOf(value: Int): NoiseMode? {
        val bit = Integer.lowestOneBit(value)
        return when {
            bit == 0 -> null
            realme -> when (bit) { 0x01 -> NoiseMode.OFF; 0x02 -> NoiseMode.TRANSPARENCY; else -> { if (bit <= 0xFF) strength = bit; NoiseMode.ANC } }
            bit == 0x01 || bit == 0x08 -> NoiseMode.OFF
            bit == 0x04 || bit == 0x0100 || bit == 0x0200 -> NoiseMode.TRANSPARENCY
            else -> { adaptive = bit == 0x0800; NoiseMode.ANC }
        }
    }

    /** `count`, then text: part, kind, version, part, kind, version … Kind 2 is what the maker's app shows, joined by dots. */
    private fun firmware(p: ByteArray): String? {
        val fields = p.drop(1).toByteArray().decodeToString().split(',')
        val versions = fields.chunked(3).filter { it.size == 3 && it[1].trim() == "2" }.map { it[2].trim() }
        return firmwareText(versions.joinToString(".").encodeToByteArray())
    }

    internal fun frame(command: Int, payload: ByteArray, id: Int? = null): ByteArray {
        val total = HEADER + payload.size
        val length = buildList {
            var v = total
            do { val b = v and 0x7F; v = v ushr 7; add(if (v != 0) b or 0x80 else b) } while (v != 0)
        }
        // 0 and the highest numbers have a meaning of their own.
        if (id == null) number = if (number >= LAST_NUMBER) 1 else number + 1
        return bytes(PREAMBLE, *length.toIntArray(), 0, 0, command, command shr 8, id ?: number, payload.size, payload.size shr 8) + payload
    }

    companion object {
        val UUID_VENDOR: UUID = UUID.fromString("0000079a-d102-11e1-9b23-00025b00a5a5")
        /** Older models have the protocol on the chip maker's service instead. */
        private val UUID_OLDER: UUID = QualcommGaia.UUID_GAIA
        private const val PREAMBLE = 0xAA
        /** Flags, zero, command, number and payload length. */
        private const val HEADER = 7
        private const val SLICE = 0x03
        private const val MAX_FRAME = 2048
        private const val LAST_NUMBER = 0xBF
        private const val ANSWER = 0x8000

        const val CMD_ABLE = 0x0100
        const val CMD_FIRMWARE = 0x0105
        const val CMD_BATTERY = 0x0106
        const val CMD_WEAR = 0x0109
        const val CMD_NOISE_GET = 0x010C
        const val CMD_OFFERS = 0x0200
        const val CMD_SUBSCRIBE_ONE = 0x0201
        const val CMD_PUSH = 0x0204
        const val CMD_SUBSCRIBE = 0x0205
        const val CMD_NOISE_SET = 0x0404
        private const val ASKS_TIME = 0x0500
        private const val ASKS_APP = 0x050C
        private const val ASKS_ABLE = 0x051C
        private const val ASKS_SPATIAL = 0x051D

        private const val BIT_FIRMWARE = 0
        private const val BIT_WEAR = 4
        private const val BIT_NOISE = 8
        private const val BIT_SUBSCRIBE = 22

        /** What the earbuds can tell on their own. */
        private const val BATTERY = 1
        private const val WEAR = 2
        private const val NOISE = 3

        private const val TYPE_MODE = 1
        private const val TYPE_CYCLE = 2
        private const val IN_EAR = 2
        /** Status of a noise mode that was turned down because no earbud is in an ear. */
        private const val NOT_WORN = 0x0E

        private const val WAIT_MS = 1_500L
        private const val POLL_MS = 120_000L
        private const val TOLD_MS = 300_000L
        private const val NOISE_MS = 30_000L

        private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
        private fun u16(b: ByteArray, i: Int) = (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8)

        private val BRANDS = listOf("oneplus ", "oppo ", "realme ", "dizo ", "enco ")
        fun matches(n: String) = BRANDS.any { n.startsWith(it) }
    }
}
