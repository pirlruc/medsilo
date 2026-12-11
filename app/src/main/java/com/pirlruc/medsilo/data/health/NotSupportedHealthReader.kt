package com.pirlruc.medsilo.data.health

import androidx.activity.result.contract.ActivityResultContract
import com.pirlruc.medsilo.domain.reading.ReadingKind
import java.time.Instant

/** A reader for a device without Health Connect: nothing is available, nothing is granted, nothing is read. */
internal object NotSupportedHealthReader : HealthReaderPort {
    override fun availability(): HealthAvailability = HealthAvailability.NOT_SUPPORTED

    override fun permissionFor(kind: ReadingKind): String = ""

    override suspend fun granted(): Set<ReadingKind> = emptySet()

    override fun requestContract(): ActivityResultContract<Set<String>, Set<String>> = error("Health Connect is not supported")

    override suspend fun read(kind: ReadingKind, from: Instant, to: Instant, limit: Int): HealthReadResult = HealthReadResult.Unavailable
}
