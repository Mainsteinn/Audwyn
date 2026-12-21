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

/** Every headset protocol, and the rules a headset's bytes must never be able to break. Shared by the fuzz tests. */
object FuzzTargets {
    val factories: List<() -> BrandProtocol> = listOf(
        { SonyMdr(v2 = true) }, { SonyMdr(v2 = false) },
        { SamsungBuds(SamsungBuds.modelFor("Galaxy Buds2 Pro")!!) }, { SamsungBuds(SamsungBuds.modelFor("Galaxy Buds+")!!) },
        { SamsungBuds(SamsungBuds.modelFor("Galaxy Buds")!!) },
        { QualcommGaia() }, { FastPairStream() }, { XiaomiBuds() }, { NothingEar(true) }, { NothingEar(false) },
        { SoundcoreBuds.forName("soundcore liberty 4 nc", emptyList()) }, { SoundcoreBuds.forName("soundcore a30i", emptyList()) },
        { OppoBuds() }, { HuaweiBuds() }, { SennheiserGaia() }, { BoseBmap() }, { JabraHeadset() },
        { BaseusBuds() }, { OneMoreSonoFlow() }, { UgreenHiTune() }, { LegacyGaia.earfun() }, { LegacyGaia.soundpeats() },
        { JblProtocol4() }, { QualcommGaia(ble = true) },
    )

    /** Feeds [chunks] to protocol [index] and throws on anything a headset must not be able to cause. */
    fun run(index: Int, chunks: List<ByteArray>, noise: Int) {
        val p = factories[index]()
        var s = p.initialState
        p.hello()
        var time = 1L
        for (c in chunks) {
            val (out, next) = p.receive(c, c.size, s)
            check(out.size < 64 && out.sumOf { it.size } < 8192) { "${p.name} replied too much" }
            if (next != null) s = next
            for (v in listOfNotNull(s.left, s.right, s.case, s.single)) check(v in 0..100) { "${p.name} level $v" }
            time += 1_000
            p.tick(time)
        }
        p.setNoise(NoiseMode.entries[noise.mod(NoiseMode.entries.size)], s)
    }
}
