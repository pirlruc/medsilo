package com.pirlruc.medsilo.domain.reading

import java.math.BigDecimal
import java.time.Instant

/** The columns of one stored reading row, as text and numbers exactly as the database holds them. */
data class StoredReading(
    val id: String,
    val kind: String,
    val measuredAtMs: Long,
    val zoneOffsetSec: Int,
    val valueText: String,
    val value2Text: String?,
    val unit: String,
    val context: String?,
    val source: String,
    val sourceKey: String?,
    val batchId: String?,
)

/** Reads a [StoredReading] back into a [Reading]. Total: any malformed field gives null. */
object StoredReadings {
    private const val MAX_OFFSET_SEC = 64_800
    private const val MAX_INT_DIGITS = 15
    private const val MAX_FRACTION_DIGITS = 9

    /**
     * The reading [row] stands for, or null when the kind, source or context is not a known name, a number is not a
     * plain decimal, the unit or id is blank, the offset is beyond 18 hours, or a context sits on a non-glucose row.
     * There is no time-relative and no plausibility check on read: those belong to entry and import.
     */
    fun parse(row: StoredReading): Reading? {
        val kind = ReadingKind.entries.firstOrNull { it.name == row.kind }
        val source = ReadingSource.entries.firstOrNull { it.name == row.source }
        val context = row.context?.let { name -> GlucoseContext.entries.firstOrNull { it.name == name } }
        val value = decimal(row.valueText)
        val value2 = row.value2Text?.let(::decimal)
        val bad = kind == null ||
            source == null ||
            value == null ||
            !contextOk(row, kind, context) ||
            !fieldsOk(row, value2)
        if (bad) return null
        return Reading(
            row.id, kind, Instant.ofEpochMilli(row.measuredAtMs), row.zoneOffsetSec, value, value2, row.unit, context,
            source, row.sourceKey, row.batchId,
        )
    }

    private fun fieldsOk(row: StoredReading, value2: BigDecimal?): Boolean = (row.value2Text == null || value2 != null) &&
        row.id.isNotBlank() &&
        row.unit.isNotBlank() &&
        Math.abs(row.zoneOffsetSec) <= MAX_OFFSET_SEC

    private fun contextOk(row: StoredReading, kind: ReadingKind, context: GlucoseContext?): Boolean =
        row.context == null || (context != null && kind == ReadingKind.GLUCOSE)

    private fun decimal(text: String): BigDecimal? {
        val parts = text.split('.')
        val digits = parts.all { part -> part.isNotEmpty() && part.all { it in '0'..'9' } }
        val shape = parts.size <= 2 && parts[0].length <= MAX_INT_DIGITS && (parts.getOrNull(1)?.length ?: 0) <= MAX_FRACTION_DIGITS
        return if (digits && shape) BigDecimal(text) else null
    }
}
