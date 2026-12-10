package com.pirlruc.medsilo.domain.lab

import java.util.Random
import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Test

/**
 * Seeded regression run of [LabReportFuzz]. ClusterFuzzLite calls the companion directly; this class stays on the
 * normal :domain:test run and starts no libFuzzer campaign. Set `FUZZ_ITERATIONS` to run more.
 */
class LabReportFuzzTest {
    private fun iterations(): Int {
        val raw = System.getenv("FUZZ_ITERATIONS") ?: System.getenv("MEDSILO_FUZZ_ITERATIONS")
        return raw?.toIntOrNull()?.coerceIn(1, 500) ?: REGRESSION
    }

    private fun fixtureBytes(name: String): ByteArray = (byteArrayOf(1, 0, 3, 9) + LabFixtures.lines(name).joinToString("\n").toByteArray())

    @Test
    fun reportParserStaysInsideTheSeed() {
        val random = Random(SEED)
        repeat(iterations()) {
            val body = ByteArray(random.nextInt(MAX_BYTES))
            random.nextBytes(body)
            assertDoesNotThrow { LabReportFuzz.fuzzerTestOneInput(body) }
        }
        val words = listOf("Glicose", "95", "mg/dL", "<", "70", "-", "110", "1E5", "x10^3/µL", "Leucócitos", "250", "000", "%", ",")
        repeat(iterations()) {
            val line = (0 until random.nextInt(8)).joinToString(" ") { words[random.nextInt(words.size)] }
            assertDoesNotThrow { LabReportFuzz.fuzzerTestOneInput(byteArrayOf(random.nextInt().toByte(), random.nextInt().toByte(), 5, 9) + "$line\n$line".toByteArray()) }
        }
        for (name in listOf("report-hemograma.txt", "report-noisy.txt", "report-hostile.txt", "report-bioquimica.txt")) {
            assertDoesNotThrow { LabReportFuzz.fuzzerTestOneInput(fixtureBytes(name)) }
        }
        assertDoesNotThrow { LabReportFuzz.fuzzerTestOneInput(ByteArray(0)) }
        assertDoesNotThrow { LabReportFuzz.fuzzerTestOneInput(ByteArray(2)) }
    }

    private companion object {
        const val REGRESSION: Int = 64
        const val MAX_BYTES: Int = 400
        const val SEED: Long = 4242L
    }
}
