package com.pirlruc.medsilo.ui.readings

import com.pirlruc.medsilo.data.ImportBatch
import com.pirlruc.medsilo.domain.reading.GlucoseContext
import com.pirlruc.medsilo.domain.reading.Reading
import com.pirlruc.medsilo.domain.reading.ReadingKind
import com.pirlruc.medsilo.domain.reading.ReadingSource
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId

/** Synthetic readings around a fixed clock. Nothing here is real data. */
internal object ReadingSamples {
    val NOW: Instant = Instant.parse("2026-03-04T12:00:00Z")
    val ZONE: ZoneId = ZoneId.of("Europe/Lisbon")
    private const val HOUR = 3_600L

    fun glucose(
        id: String,
        hoursAgo: Long,
        value: String,
        unit: String = "mg/dL",
        context: GlucoseContext? = GlucoseContext.UNSPECIFIED,
        source: ReadingSource = ReadingSource.MANUAL,
        batchId: String? = null,
    ) = Reading(id, ReadingKind.GLUCOSE, NOW.minusSeconds(hoursAgo * HOUR), 0, BigDecimal(value), null, unit, context, source, null, batchId)

    fun pressure(id: String, hoursAgo: Long, systolic: String, diastolic: String) = Reading(id, ReadingKind.BLOOD_PRESSURE, NOW.minusSeconds(hoursAgo * HOUR), 0, BigDecimal(systolic), BigDecimal(diastolic), "mmHg", null, ReadingSource.MANUAL, null, null)

    fun weight(id: String, hoursAgo: Long, kg: String) = Reading(id, ReadingKind.WEIGHT, NOW.minusSeconds(hoursAgo * HOUR), 0, BigDecimal(kg), null, "kg", null, ReadingSource.MANUAL, null, null)

    /** Three days of glucose: one value below 70, one above 180, one entered in mmol/L, one imported. */
    val glucoseWeek = listOf(
        glucose("g1", 1, "96", context = GlucoseContext.FASTING),
        glucose("g2", 4, "7.2", unit = "mmol/L", context = GlucoseContext.AFTER_MEAL),
        glucose("g3", 26, "64"),
        glucose("g4", 30, "188", context = GlucoseContext.BEDTIME),
        glucose("g5", 50, "110", source = ReadingSource.CSV_LIBREVIEW, batchId = "b1"),
    )

    val pressures = listOf(pressure("p1", 2, "121", "79"), pressure("p2", 28, "118", "76"), pressure("p3", 52, "125", "82"))

    val weights = listOf(weight("w1", 3, "72.4"), weight("w2", 75, "72.9"))

    val batch = ImportBatch("b1", ReadingSource.CSV_LIBREVIEW, ReadingKind.GLUCOSE, 1, NOW.minusSeconds(HOUR), NOW.minusSeconds(50 * HOUR), NOW.minusSeconds(50 * HOUR))
}
