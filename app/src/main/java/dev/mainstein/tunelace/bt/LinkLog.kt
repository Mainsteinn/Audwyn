package dev.mainstein.tunelace.bt

import android.os.SystemClock

/** A control connection to a headset, over RFCOMM or Bluetooth LE. */
interface ControlLink {
    fun start()
    fun setNoise(mode: NoiseMode)
    fun setExtra(id: String, value: Int)
    fun close()
}

/**
 * The last few hundred messages exchanged with the headset, kept in memory only, for the report a user can share to
 * get a model supported. The headset's address never appears in it, not even inside a message.
 */
class LinkLog(private val cap: Int = 300) {
    private val lines = ArrayDeque<String>()
    private var start = SystemClock.elapsedRealtime()
    private var hidden: ByteArray? = null

    @Synchronized fun reset(address: String?) {
        lines.clear()
        start = SystemClock.elapsedRealtime()
        hidden = address?.let { a ->
            runCatching { a.split(':').map { it.toInt(16).toByte() }.toByteArray().takeIf { it.size == 6 } }.getOrNull()
        }
    }

    /** Keeps whole messages (up to 1 KB) instead of the first 64 bytes, for reports on new models. */
    @Volatile var full = false

    fun event(text: String) = add("  ", text)

    /** A note from the user about what they just did, so the messages around it can be matched to it. */
    fun mark(text: String) = add("# ", "MARK: " + text.take(60))
    fun sent(bytes: ByteArray) = add("> ", hex(bytes, bytes.size))
    fun received(bytes: ByteArray, len: Int) = add("< ", hex(bytes, len))

    @Synchronized fun snapshot(): List<String> = lines.toList()

    @Synchronized private fun add(kind: String, text: String) {
        val t = SystemClock.elapsedRealtime() - start
        lines.addLast(String.format(java.util.Locale.ROOT, "%6.1f %s%s", t / 1000.0, kind, text))
        while (lines.size > cap) lines.removeFirst()
    }

    private fun hex(b: ByteArray, len: Int): String {
        val n = len.coerceIn(0, b.size)
        val shown = minOf(n, if (full) FULL_BYTES else MAX_BYTES)
        // Mask the whole message before cutting it, so an address across the cut is still hidden.
        val masked = maskAddress(b.copyOf(n))
        val sb = StringBuilder(shown * 3 + 12)
        for (i in 0 until shown) {
            if (i > 0) sb.append(' ')
            val v = masked[i]
            if (v == null) sb.append("xx") else sb.append(HEX[v shr 4]).append(HEX[v and 0x0F])
        }
        if (n > shown) sb.append(" …(+").append(n - shown).append(')')
        return sb.toString()
    }

    /** Bytes as unsigned ints, with any copy of the headset address (either byte order) replaced by null. */
    private fun maskAddress(b: ByteArray): Array<Int?> {
        val out = Array<Int?>(b.size) { b[it].toInt() and 0xFF }
        val a = hidden ?: return out
        for (pattern in listOf(a, a.reversedArray())) {
            var i = 0
            while (i + 6 <= b.size) {
                if ((0 until 6).all { b[i + it] == pattern[it] }) { for (k in 0 until 6) out[i + k] = null; i += 6 } else i++
            }
            // An address split over two reads: hide a partial copy at either edge of this one.
            for (k in 5 downTo 2) {
                if (k <= b.size && (0 until k).all { b[b.size - k + it] == pattern[it] }) { for (j in 0 until k) out[b.size - k + j] = null; break }
            }
            for (k in 5 downTo 2) {
                if (k <= b.size && (0 until k).all { b[it] == pattern[6 - k + it] }) { for (j in 0 until k) out[j] = null; break }
            }
        }
        return out
    }

    private companion object {
        const val MAX_BYTES = 64
        const val FULL_BYTES = 1024
        const val HEX = "0123456789ABCDEF"
    }
}
