package com.pirlruc.medsilo.domain.reading

import java.math.BigDecimal
import java.time.Instant

/** Synthetic readings for the reading, stats, chart and mapper tests. */
internal object ReadingTestData {
    val NOW: Instant = Instant.parse("2026-12-11T12:00:00Z")

    fun reading(
        id: String,
        value: String,
        unit: String = "mg/dL",
        at: Instant = NOW,
        offsetSec: Int = 0,
        kind: ReadingKind = ReadingKind.GLUCOSE,
        value2: String? = null,
    ): Reading = Reading(
        id, kind, at, offsetSec, BigDecimal(value), value2?.let(::BigDecimal), unit, null, ReadingSource.MANUAL, null, null,
    )

    fun draft(
        kind: ReadingKind = ReadingKind.GLUCOSE,
        value: String = "100",
        value2: String? = null,
        unit: String = "mg/dL",
        at: Instant = NOW,
        context: GlucoseContext? = null,
    ): ReadingDraft = ReadingDraft(kind, at, 0, value, value2, unit, context, null)
}
