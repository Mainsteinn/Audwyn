package dev.mainstein.tunelace

import dev.mainstein.tunelace.bt.BaseusBuds
import dev.mainstein.tunelace.bt.BoseBmap
import dev.mainstein.tunelace.bt.BrandProtocol
import dev.mainstein.tunelace.bt.FastPairStream
import dev.mainstein.tunelace.bt.HuaweiBuds
import dev.mainstein.tunelace.bt.JabraHeadset
import dev.mainstein.tunelace.bt.JblProtocol4
import dev.mainstein.tunelace.bt.LegacyGaia
import dev.mainstein.tunelace.bt.NoiseMode
import dev.mainstein.tunelace.bt.NothingEar
import dev.mainstein.tunelace.bt.OneMoreSonoFlow
import dev.mainstein.tunelace.bt.OppoBuds
import dev.mainstein.tunelace.bt.QualcommGaia
import dev.mainstein.tunelace.bt.SamsungBuds
import dev.mainstein.tunelace.bt.SennheiserGaia
import dev.mainstein.tunelace.bt.SonyMdr
import dev.mainstein.tunelace.bt.SoundcoreBuds
import dev.mainstein.tunelace.bt.UgreenHiTune
import dev.mainstein.tunelace.bt.XiaomiBuds
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * Everything a headset sends is untrusted. Every protocol gets random and half-valid input and must neither throw
 * nor report impossible values, nor answer with an unbounded amount of data.
 */
class ProtocolFuzzTest {
    private val factories: List<() -> BrandProtocol> = listOf(
        { SonyMdr(v2 = true) }, { SonyMdr(v2 = false) },
        { SamsungBuds(SamsungBuds.modelFor("Galaxy Buds2 Pro")!!) }, { SamsungBuds(SamsungBuds.modelFor("Galaxy Buds+")!!) },
        { SamsungBuds(SamsungBuds.modelFor("Galaxy Buds")!!) },
        { QualcommGaia() }, { FastPairStream() }, { XiaomiBuds() }, { NothingEar(true) }, { NothingEar(false) },
        { SoundcoreBuds.forName("soundcore liberty 4 nc", emptyList()) }, { SoundcoreBuds.forName("soundcore a30i", emptyList()) },
        { OppoBuds() }, { HuaweiBuds() }, { SennheiserGaia() }, { BoseBmap() }, { JabraHeadset() },
        { BaseusBuds() }, { OneMoreSonoFlow() }, { UgreenHiTune() }, { LegacyGaia.earfun() }, { LegacyGaia.soundpeats() },
        { JblProtocol4() }, { QualcommGaia(ble = true) },
    )

    private val heads = listOf(
        "", "55", "AA", "FF04", "FF03", "FF0400", "FF0300", "5A", "5A00", "FEDCBA", "FFFF09", "FF090000 01", "0904", "DDEEFF",
        "858687", "00DD", "00DD0300", "00DD030001", "001D", "001D1A", "001D10", "010100", "3E", "FD", "0D", "BA", "AA02", "AA27", "0202", "0105", "0106", "0300",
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
                    if (next != null) s = next
                    for (v in listOfNotNull(s.left, s.right, s.case, s.single)) assertTrue("${p.name} level $v", v in 0..100)
                    time += r.nextLong(0, 120_000)
                    p.tick(time)
                }
                for (m in NoiseMode.entries) p.setNoise(m, s)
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
