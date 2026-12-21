package dev.mainstein.audwyn

import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Runs [ProtocolFuzzer] under Jazzer for -PfuzzSeconds seconds; skipped in normal test runs. */
class JazzerFuzzTest {
    @Test fun fuzzProtocols() {
        val seconds = System.getProperty("fuzz.seconds")?.toIntOrNull() ?: 0
        assumeTrue("Pass -PfuzzSeconds to run Jazzer", seconds > 0)
        val out = File(System.getProperty("fuzz.dir") ?: "build/fuzz").apply { mkdirs() }
        val corpus = File(out, "corpus").apply { mkdirs() }
        val log = File(out, "jazzer.log")
        val java = File(System.getProperty("java.home"), "bin/java").path
        val code = ProcessBuilder(
            java, "-cp", System.getProperty("java.class.path"),
            "com.code_intelligence.jazzer.Jazzer",
            "--target_class=dev.mainstein.audwyn.ProtocolFuzzer",
            "--reproducer_path=${out.path}",
            "-artifact_prefix=${out.path}/",
            "-max_total_time=$seconds",
            corpus.path,
        ).redirectErrorStream(true).redirectOutput(log).start().waitFor()
        assertEquals("Jazzer found a problem, see $log", 0, code)
    }
}
