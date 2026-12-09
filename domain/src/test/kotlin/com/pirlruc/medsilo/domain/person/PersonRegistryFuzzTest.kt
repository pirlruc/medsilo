package com.pirlruc.medsilo.domain.person

import com.pirlruc.medsilo.domain.lock.SlotBlobFuzz
import java.util.Random
import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Test

/**
 * Seeded regression run of [PersonRegistryFuzz] and [SlotBlobFuzz]. ClusterFuzzLite calls the companion directly;
 * this class stays on the normal :domain:test run and starts no libFuzzer campaign.
 */
class PersonRegistryFuzzTest {
    @Test
    fun registryParserStaysInsideTheSeed() {
        val raw = System.getenv("FUZZ_ITERATIONS") ?: System.getenv("MEDSILO_FUZZ_ITERATIONS")
        val iterations = raw?.toIntOrNull()?.coerceIn(1, 500) ?: REGRESSION
        val random = Random(SEED)
        repeat(iterations) {
            val body = ByteArray(random.nextInt(MAX_BYTES))
            random.nextBytes(body)
            assertDoesNotThrow { PersonRegistryFuzz.fuzzerTestOneInput(body) }
            assertDoesNotThrow { SlotBlobFuzz.fuzzerTestOneInput(body) }
        }
        listOf("a|b|c\n|\n||\n\n#x", "default|x|\u0000\nanna|y|z|w\n", "‮|a|b").forEach {
            assertDoesNotThrow { PersonRegistryFuzz.fuzzerTestOneInput(it.toByteArray()) }
        }
    }

    private companion object {
        const val REGRESSION: Int = 64
        const val MAX_BYTES: Int = 180
        const val SEED: Long = 4242L
    }
}
