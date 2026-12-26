package dev.mainstein.audwyn

import dev.mainstein.audwyn.bt.BaseusBuds
import dev.mainstein.audwyn.bt.BoseBmap
import dev.mainstein.audwyn.bt.BrandProtocol
import dev.mainstein.audwyn.bt.FastPairStream
import dev.mainstein.audwyn.bt.HuaweiBuds
import dev.mainstein.audwyn.bt.JabraHeadset
import dev.mainstein.audwyn.bt.JblProtocol4
import dev.mainstein.audwyn.bt.LegacyGaia
import dev.mainstein.audwyn.bt.NoiseMode
import dev.mainstein.audwyn.bt.NothingEar
import dev.mainstein.audwyn.bt.OneMoreSonoFlow
import dev.mainstein.audwyn.bt.OppoBuds
import dev.mainstein.audwyn.bt.QualcommGaia
import dev.mainstein.audwyn.bt.SamsungBuds
import dev.mainstein.audwyn.bt.SennheiserGaia
import dev.mainstein.audwyn.bt.SonyMdr
import dev.mainstein.audwyn.bt.SoundcoreBuds
import dev.mainstein.audwyn.bt.UgreenHiTune
import dev.mainstein.audwyn.bt.XiaomiBuds
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * Everything a headset sends is untrusted. Every protocol gets random and half-valid input and must neither throw
 * nor report impossible values, nor answer with an unbounded amount of data.
 */
class ProtocolFuzzTest {
    private val factories = FuzzTargets.factories

    private val heads = listOf(
        "", "55", "AA", "FF04", "FF03", "FF0400", "FF0300", "5A", "5A00", "FEDCBA", "FFFF09", "FF090000 01", "0904", "DDEEFF",
        "858687", "00DD", "00DD0300", "00DD030001", "001D", "001D1A", "001D10", "010100", "3E", "FD", "0D", "BA", "AA02", "AA27", "0202", "0105", "0106", "0300",
        "040004000400", "0400040006 00", "0400040009000D", "040004000900", "040004001D00", "040004004B00", "01000400",
    ).map { h -> h.replace(" ", "").chunked(2).filter { it.isNotEmpty() }.map { it.toInt(16).toByte() }.toByteArray() }

    private fun chunk(r: Random): ByteArray {
        val head = heads[r.nextInt(heads.size)]
        val tail = ByteArray(r.nextInt(0, 40)) { r.nextInt(256).toByte() }
        // Plausible small lengths reach deeper into the parsers than random ones.
        if (tail.size > 2 && r.nextBoolean()) tail[r.nextInt(tail.size)] = r.nextInt(0, 12).toByte()
        return head + tail
    }

    @Test fun noProtocolThrowsOnHostileInput() {
        for ((index, f) in factories.withIndex()) {
            val r = Random(1000 + index)
            repeat(300) {
                val p = f()
                var s = p.initialState
                p.hello()
                var time = 1L
                repeat(200) {
                    val data = chunk(r)
                    val (out, next) = p.receive(data, data.size, s)
                    assertTrue("${p.name} replied too much", out.size < 64 && out.sumOf { it.size } < 8192)
                    p.hidden(data, data.size)
                    if (next != null) s = next
                    for (v in listOfNotNull(s.left, s.right, s.case, s.single)) assertTrue("${p.name} level $v", v in 0..100)
                    time += r.nextLong(0, 120_000)
                    p.tick(time)
                }
                for (m in NoiseMode.entries) p.setNoise(m, s)
                for (x in s.extras) for (v in -1..16) p.setExtra(x.id, v, s)
            }
        }
    }

    /** Well formed frames with a few bytes changed get past the framing checks into the payload parsers. */
    @Test fun mutatedFramesAreSafe() {
        for ((index, f) in factories.withIndex()) {
            val r = Random(5000 + index)
            val templates = f().let { p -> p.hello() + NoiseMode.entries.flatMap { p.setNoise(it, p.initialState.copy(noiseModes = NoiseMode.entries)) } }
            if (templates.isEmpty()) continue
            repeat(20_000) {
                val p = f()
                val t = templates[r.nextInt(templates.size)].copyOf()
                repeat(r.nextInt(1, 4)) { if (t.isNotEmpty()) t[r.nextInt(t.size)] = r.nextInt(256).toByte() }
                val data = if (r.nextBoolean()) t else t.copyOf(r.nextInt(0, t.size + 8))
                val (_, next) = p.receive(data, data.size, p.initialState)
                if (next != null) for (v in listOfNotNull(next.left, next.right, next.case, next.single)) assertTrue("${p.name} level $v", v in 0..100)
            }
        }
    }

    @Test fun airPodsBroadcastsAreSafe() {
        val r = Random(9000)
        repeat(100_000) { FuzzTargets.run(FuzzTargets.factories.size, listOf(chunk(r)), 0) }
    }

    /** Files and the clipboard are untrusted too: real presets with characters changed, cut, doubled and moved around. */
    @Test fun eqTextIsSafe() {
        val r = Random(9100)
        val real = listOf(
            """[{"name":"A","preamp":-3.5,"parametric":true,"bands":[{"type":0,"channels":0,"frequency":90,"q":0.8,"gain":1,"color":0},{"type":3,"channels":1,"frequency":2500,"q":1.8,"gain":-3.1},{"type":5,"channels":2,"frequency":9000,"gain":2}]}]""",
            "Preamp: -3.0 dB\nChannel: L\nFilter 1: ON PK Fc 100 Hz Gain 3.0 dB Q 1.00\nChannel: R\nFilter 2: OFF LSC Fc 90 Hz Gain -2 dB\nChannel: all\nFilter 3: ON HSC Fc 9000 Hz Gain 2 dB Q 0.7",
            "GraphicEQ: 20 -3; 100 2.5; 1000 0; 9000 -4",
        )
        val bits = listOf("{", "}", "[", "]", ",", ":", "\"", "-", "9", "e99", "NaN", "null", "true", "\\u", "\n", "Channel:", "L", "R", "all", "\uFEFF", "Q", ";", "0", ".")
        repeat(20_000) {
            val t = StringBuilder(real[r.nextInt(real.size)])
            repeat(r.nextInt(1, 6)) {
                val i = r.nextInt(t.length + 1)
                when (r.nextInt(4)) {
                    0 -> t.insert(i, bits[r.nextInt(bits.size)])
                    1 -> t.delete(i, minOf(t.length, i + r.nextInt(1, 12)))
                    2 -> if (i < t.length) t.setCharAt(i, r.nextInt(32, 127).toChar())
                    else -> t.insert(i, t.substring(i, minOf(t.length, i + r.nextInt(1, 60))))
                }
            }
            FuzzTargets.eqText(t.toString())
        }
        repeat(20_000) { FuzzTargets.run(FuzzTargets.factories.size + 1, listOf(chunk(r)), 0) }
    }

    @Test fun oversizedReadsAreSafe() {
        for (f in factories) {
            val p = f()
            val big = ByteArray(100_000) { 0x55 }
            p.receive(big, big.size, p.initialState)
            val zeros = ByteArray(5000)
            p.receive(zeros, zeros.size, p.initialState)
        }
    }
}
