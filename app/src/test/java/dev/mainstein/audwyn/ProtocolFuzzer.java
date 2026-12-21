package dev.mainstein.audwyn;

import com.code_intelligence.jazzer.api.FuzzedDataProvider;
import java.util.ArrayList;
import java.util.List;

/**
 * Coverage-guided fuzz target for Jazzer. Each input picks one headset protocol and feeds it a series of
 * byte chunks, as a hostile headset could; any exception is a finding. Run with
 * {@code ./gradlew :app:testDebugUnitTest --tests '*JazzerFuzzTest*' -PfuzzSeconds=300}.
 */
public final class ProtocolFuzzer {
    private ProtocolFuzzer() {}

    public static void fuzzerTestOneInput(FuzzedDataProvider data) {
        int target = data.consumeInt(0, FuzzTargets.INSTANCE.getFactories().size() - 1);
        int noise = data.consumeInt(0, 2);
        List<byte[]> chunks = new ArrayList<>();
        while (data.remainingBytes() > 0 && chunks.size() < 32) {
            chunks.add(data.consumeBytes(data.consumeInt(1, 256)));
        }
        FuzzTargets.INSTANCE.run(target, chunks, noise);
    }
}
