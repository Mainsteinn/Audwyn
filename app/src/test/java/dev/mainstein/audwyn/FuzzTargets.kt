package dev.mainstein.audwyn

import dev.mainstein.audwyn.audio.EqCurve
import dev.mainstein.audwyn.audio.EqText
import dev.mainstein.audwyn.audio.FilterChannel
import dev.mainstein.audwyn.bt.AirPodsControl
import dev.mainstein.audwyn.bt.AirPodsParser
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
        { SamsungBuds(SamsungBuds.modelFor("Galaxy Buds Live")!!) },
        { QualcommGaia() }, { FastPairStream() }, { XiaomiBuds() }, { NothingEar(true) }, { NothingEar(false, hasNoise = false) },
        { SoundcoreBuds.forName("soundcore liberty 4 nc", emptyList()) }, { SoundcoreBuds.forName("soundcore a30i", emptyList()) },
        { SoundcoreBuds.forName("soundcore life q30", emptyList()) }, { SoundcoreBuds.forName("soundcore new", emptyList()) },
        { OppoBuds() }, { HuaweiBuds() }, { HuaweiBuds(HuaweiBuds.Kind.ONE_BATTERY) }, { HuaweiBuds.forName("honor earbuds 3 pro") }, { SennheiserGaia() }, { BoseBmap() }, { JabraHeadset() },
        { BaseusBuds() }, { OneMoreSonoFlow() }, { UgreenHiTune() }, { LegacyGaia.earfun() }, { LegacyGaia.soundpeats() },
        { JblProtocol4() }, { QualcommGaia(ble = true) }, { OppoBuds("realme buds") }, { AirPodsControl() },
    )

    /** Two more than the protocols: the AirPods broadcast parser, which anyone nearby can feed, and EQ text from files. */
    val count = factories.size + 2

    fun eqText(text: String) {
        val c = EqText.parse(text) ?: return
        check(c.filters.size in 1..EqCurve.MAX_FILTERS) { "${c.filters.size} filters" }
        check(c == c.sanitized() && c.preamp.isFinite()) { "values out of range" }
        for (f in listOf(20.0, 1000.0, 20000.0)) for (e in FilterChannel.entries) check(c.responseDb(f, e).isFinite()) { "response at $f" }
        check(EqText.parse(EqText.toParametric(c)) != null) { "own export unreadable" }
    }

    private fun eqText(chunks: List<ByteArray>) {
        val text = chunks.joinToString("\n") { it.decodeToString() }
        eqText(text)
        eqText("Channel: $text\nFilter 1: ON PK Fc 100 Hz Gain 1 dB Q 1")
        eqText("{\"bands\":[{\"type\":3,\"frequency\":100,\"gain\":1},$text")
    }

    private fun airPods(chunks: List<ByteArray>) {
        var state: dev.mainstein.audwyn.bt.BrandState? = null
        for (c in chunks) for (data in listOf(c, byteArrayOf(7, 0x19, 1, 0x0E, 0x20) + c.copyOf(22))) {
            val s = AirPodsParser.parse(data) ?: continue
            for (v in listOfNotNull(s.left, s.right, s.case, s.single)) check(v in 0..100) { "AirPods level $v" }
            state = s.toState(state)
            check(!state.wearTrusted && state.noiseModes.isEmpty()) { "AirPods claimed too much" }
        }
    }

    /** Feeds [chunks] to protocol [index] and throws on anything a headset must not be able to cause. */
    fun run(index: Int, chunks: List<ByteArray>, noise: Int) {
        if (index == factories.size) return airPods(chunks)
        if (index == factories.size + 1) return eqText(chunks)
        val p = factories[index]()
        var s = p.initialState
        p.hello()
        var time = 1L
        for (c in chunks) {
            val (out, next) = p.receive(c, c.size, s)
            check(out.size < 64 && out.sumOf { it.size } < 8192) { "${p.name} replied too much" }
            if (next != null) s = next
            for (v in listOfNotNull(s.left, s.right, s.case, s.single)) check(v in 0..100) { "${p.name} level $v" }
            p.hidden(c, c.size)
            time += 1_000
            p.tick(time)
        }
        for (x in s.extras) p.setExtra(x.id, noise, s)
        p.setNoise(NoiseMode.entries[noise.mod(NoiseMode.entries.size)], s)
        p.readNoise()
    }
}
