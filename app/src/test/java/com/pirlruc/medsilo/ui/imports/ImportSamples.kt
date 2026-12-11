package com.pirlruc.medsilo.ui.imports

import com.pirlruc.medsilo.data.health.HealthReadResult
import com.pirlruc.medsilo.domain.reading.GlucoseContext
import com.pirlruc.medsilo.domain.reading.GlucoseUnit
import com.pirlruc.medsilo.domain.reading.ReadingDraft
import com.pirlruc.medsilo.domain.reading.ReadingKind
import com.pirlruc.medsilo.domain.reading.ReadingSource
import com.pirlruc.medsilo.domain.reading.csv.CsvNeed
import com.pirlruc.medsilo.domain.reading.csv.DateOrder
import java.io.File
import java.time.Instant
import java.time.ZoneId

/** Synthetic import inputs: the CSV fixtures under fixtures/synthetic/readings and made-up Health Connect samples. */
internal object ImportSamples {
    /** After every fixture date, so no fixture row is in the future. */
    val NOW: Instant = Instant.parse("2026-12-20T12:00:00Z")
    val ZONE: ZoneId = ZoneId.of("Europe/Lisbon")
    private const val HOUR = 3_600L

    fun csv(name: String): String = File("../fixtures/synthetic/readings/$name").readText()

    fun draft(key: String, hoursAgo: Long, value: String, kind: ReadingKind = ReadingKind.GLUCOSE, value2: String? = null) = ReadingDraft(
        kind,
        NOW.minusSeconds(hoursAgo * HOUR),
        0,
        value,
        value2,
        when (kind) {
            ReadingKind.GLUCOSE -> "mg/dL"
            ReadingKind.BLOOD_PRESSURE -> "mmHg"
            ReadingKind.WEIGHT -> "kg"
        },
        GlucoseContext.UNSPECIFIED.takeIf { kind == ReadingKind.GLUCOSE },
        key,
    )

    /** Three usable samples, one implausible, one with no key, and two the reader could not use. */
    val samples = HealthReadResult.Samples(
        listOf(draft("hc-1", 30, "98"), draft("hc-2", 20, "104"), draft("hc-3", 2, "112"), draft("hc-4", 1, "9000"), draft(" ", 1, "99")),
        skipped = 2,
        truncated = true,
    )

    fun summary(
        count: Int = 12,
        skipped: Int = 3,
        needs: Set<CsvNeed> = emptySet(),
        source: ReadingSource = ReadingSource.CSV_METER,
        kind: ReadingKind = ReadingKind.GLUCOSE,
    ) = ImportSummary(
        source = source,
        kind = kind,
        count = count,
        from = NOW.minusSeconds(72 * HOUR),
        to = NOW.minusSeconds(HOUR),
        skipped = skipped,
        reasons = listOf(SkipCount(ImportSkip.OUT_OF_METER_RANGE, 2), SkipCount(ImportSkip.NO_VALUE, 1)),
        needs = needs,
        unit = GlucoseUnit.MG_DL.takeIf { CsvNeed.UNIT !in needs },
        dateOrder = DateOrder.DAY_FIRST.takeIf { CsvNeed.DATE_ORDER !in needs },
        zone = ZONE.id,
        samples = List(minOf(count, 3)) { index ->
            SampleRow(NOW.minusSeconds((index + 1) * 5 * HOUR), 0, (95 + index * 7).toString(), null, "mg/dL", GlucoseContext.FASTING.takeIf { index == 0 })
        },
        truncated = false,
    )
}
