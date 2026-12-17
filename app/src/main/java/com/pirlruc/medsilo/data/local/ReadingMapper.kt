package com.pirlruc.medsilo.data.local

import com.pirlruc.medsilo.data.GlucoseSetting
import com.pirlruc.medsilo.data.ImportBatch
import com.pirlruc.medsilo.domain.reading.GlucoseRange
import com.pirlruc.medsilo.domain.reading.GlucoseUnit
import com.pirlruc.medsilo.domain.reading.Reading
import com.pirlruc.medsilo.domain.reading.ReadingKind
import com.pirlruc.medsilo.domain.reading.ReadingSource
import com.pirlruc.medsilo.domain.reading.StoredReading
import com.pirlruc.medsilo.domain.reading.StoredReadings
import java.math.BigDecimal
import java.time.Instant

/**
 * Reading rows to domain models and back. Reading applies no time-relative and no plausibility check (those belong to
 * entry and import); a row that no longer parses is left out and not logged.
 */
internal object ReadingMapper {
    private const val MANUAL_PREFIX = "manual:"
    private val PLAIN_DECIMAL = Regex("""\d{1,15}(\.\d{1,9})?""")

    /** The row of a checked [reading]. A manual row stores `manual:<id>` as its key, so the unique index always applies. */
    fun toEntity(reading: Reading, createdAt: Long): ReadingEntity = ReadingEntity(
        id = reading.id,
        kind = reading.kind.name,
        measuredAt = reading.measuredAt.toEpochMilli(),
        zoneOffsetSec = reading.zoneOffsetSec,
        valueText = reading.value.toPlainString(),
        value2Text = reading.value2?.toPlainString(),
        unit = reading.unit,
        context = reading.context?.name,
        source = reading.source.name,
        sourceKey = if (reading.source == ReadingSource.MANUAL) MANUAL_PREFIX + reading.id else checkNotNull(reading.sourceKey),
        batchId = reading.batchId,
        createdAt = createdAt,
    )

    /** The reading of [row], or null when it no longer parses. A manual row reads back with `sourceKey == null`. */
    fun toDomain(row: ReadingEntity): Reading? {
        val stored = StoredReading(
            id = row.id,
            kind = row.kind,
            measuredAtMs = row.measuredAt,
            zoneOffsetSec = row.zoneOffsetSec,
            valueText = row.valueText,
            value2Text = row.value2Text,
            unit = row.unit,
            context = row.context,
            source = row.source,
            sourceKey = row.sourceKey.takeUnless { row.source == ReadingSource.MANUAL.name },
            batchId = row.batchId,
        )
        return StoredReadings.parse(stored)
    }

    fun toEntity(setting: GlucoseSetting): GlucoseSettingEntity = GlucoseSettingEntity(
        id = GlucoseSettingEntity.ROW_ID,
        displayUnit = setting.displayUnit.symbol,
        rangeUnit = setting.range.unit.symbol,
        rangeLowText = setting.range.low.toPlainString(),
        rangeHighText = setting.range.high.toPlainString(),
    )

    /** The setting of [row], or null when any field is not what [toEntity] writes (the caller then shows the defaults). */
    fun toDomain(row: GlucoseSettingEntity): GlucoseSetting? {
        val display = unit(row.displayUnit)
        val rangeUnit = unit(row.rangeUnit)
        val low = decimal(row.rangeLowText)
        val high = decimal(row.rangeHighText)
        if (display == null || rangeUnit == null || low == null || high == null || low.signum() <= 0 || low >= high) return null
        return GlucoseSetting(display, GlucoseRange(low, high, rangeUnit))
    }

    /** The batch of [row], or null for an unknown kind or source. */
    fun toDomain(row: ImportBatchRow): ImportBatch? {
        val source = ReadingSource.entries.firstOrNull { it.name == row.source }
        val kind = ReadingKind.entries.firstOrNull { it.name == row.kind }
        if (source == null || kind == null) return null
        return ImportBatch(
            row.batchId,
            source,
            kind,
            row.rowCount,
            Instant.ofEpochMilli(row.importedAt),
            Instant.ofEpochMilli(row.fromMs),
            Instant.ofEpochMilli(row.toMs),
        )
    }

    private fun unit(symbol: String): GlucoseUnit? = GlucoseUnit.entries.firstOrNull { it.symbol == symbol }

    private fun decimal(text: String): BigDecimal? = if (PLAIN_DECIMAL.matches(text)) BigDecimal(text) else null
}
