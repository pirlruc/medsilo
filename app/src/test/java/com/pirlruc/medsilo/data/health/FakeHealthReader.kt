package com.pirlruc.medsilo.data.health

import android.content.Context
import android.content.Intent
import androidx.activity.result.contract.ActivityResultContract
import com.pirlruc.medsilo.domain.reading.ReadingKind
import java.time.Instant

/** A scripted [HealthReaderPort]. [reads] records every call; [launches] is for tests of the permission contract. */
class FakeHealthReader(
    var availability: HealthAvailability = HealthAvailability.AVAILABLE,
    var granted: Set<ReadingKind> = emptySet(),
    var result: (ReadingKind) -> HealthReadResult = { HealthReadResult.Samples(emptyList(), 0, false) },
) : HealthReaderPort {
    data class Read(val kind: ReadingKind, val from: Instant, val to: Instant, val limit: Int)

    val reads = mutableListOf<Read>()

    override fun availability(): HealthAvailability = availability

    override fun permissionFor(kind: ReadingKind): String = "fake.permission.${kind.name}"

    override suspend fun granted(): Set<ReadingKind> = granted

    /** The permission sets passed to the contract's `createIntent`. */
    val launches = mutableListOf<Set<String>>()

    override fun requestContract(): ActivityResultContract<Set<String>, Set<String>> = object : ActivityResultContract<Set<String>, Set<String>>() {
        override fun createIntent(context: Context, input: Set<String>): Intent {
            launches += input
            return Intent("fake.REQUEST")
        }

        override fun parseResult(resultCode: Int, intent: Intent?): Set<String> = granted.map(::permissionFor).toSet()
    }

    override suspend fun read(kind: ReadingKind, from: Instant, to: Instant, limit: Int): HealthReadResult {
        reads += Read(kind, from, to, limit)
        return if (availability != HealthAvailability.AVAILABLE) HealthReadResult.Unavailable else result(kind)
    }
}
