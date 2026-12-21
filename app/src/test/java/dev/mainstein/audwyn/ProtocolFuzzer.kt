package dev.mainstein.audwyn

import com.code_intelligence.jazzer.api.FuzzedDataProvider

/**
 * Coverage-guided fuzz target for Jazzer. Each input picks one headset protocol and feeds it a series of
 * byte chunks, as a hostile headset could; any exception is a finding. Run with
 * `./gradlew :app:testDebugUnitTest --tests '*JazzerFuzzTest*' -PfuzzSeconds=300`.
 */
object ProtocolFuzzer {
    @JvmStatic
    fun fuzzerTestOneInput(data: FuzzedDataProvider) {
        val target = data.consumeInt(0, FuzzTargets.factories.size - 1)
        val noise = data.consumeInt(0, 2)
        val chunks = ArrayList<ByteArray>()
        while (data.remainingBytes() > 0 && chunks.size < 32) chunks.add(data.consumeBytes(data.consumeInt(1, 256)))
        FuzzTargets.run(target, chunks, noise)
    }
}
