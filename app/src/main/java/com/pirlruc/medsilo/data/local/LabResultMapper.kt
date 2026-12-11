package com.pirlruc.medsilo.data.local

import com.pirlruc.medsilo.domain.lab.Comparator
import com.pirlruc.medsilo.domain.lab.LabResult
import com.pirlruc.medsilo.domain.lab.LabResultDraft
import com.pirlruc.medsilo.domain.lab.LabResultValidator
import com.pirlruc.medsilo.domain.lab.trend.TrendRow

/**
 * Lab rows to domain models and back, through the one decimal grammar of [LabResultValidator] in both directions.
 *
 * Invariant: the stored-value grammar and catalogue ids never narrow. Ids are a pinned contract and Room refuses
 * downgrades (no destructive fallback), so [toDomain] can return null only when that invariant is broken.
 */
internal object LabResultMapper {
    fun toEntity(result: LabResult): LabResultEntity = LabResultEntity(
        id = result.id,
        recordId = result.recordId,
        attachmentId = result.attachmentId,
        sortOrder = result.sortOrder,
        analyteId = result.analyteId,
        rawName = result.rawName,
        comparator = result.comparator.symbol,
        valueText = result.value.toPlainString(),
        unit = result.unit,
        refLowText = result.reference?.low?.toPlainString(),
        refHighText = result.reference?.high?.toPlainString(),
        refLowOpen = result.reference?.lowOpen ?: false,
        refHighOpen = result.reference?.highOpen ?: false,
    )

    /** The result of [row], or null when its text no longer passes the validator (the row is left out, not logged). */
    fun toDomain(row: LabResultEntity): LabResult? {
        val comparator = Comparator.fromSymbol(row.comparator) ?: return null
        val draft = LabResultDraft(
            analyteId = row.analyteId,
            rawName = row.rawName,
            comparator = comparator,
            value = row.valueText,
            unit = row.unit,
            referenceLow = row.refLowText,
            referenceHigh = row.refHighText,
            referenceLowOpen = row.refLowOpen,
            referenceHighOpen = row.refHighOpen,
        )
        return LabResultValidator.toResult(draft, row.id, row.recordId, row.attachmentId, row.sortOrder)
    }

    /** The trend row of [row], or null when its text no longer passes the validator (the row is left out, not logged). */
    fun toTrendRow(row: TrendRowEntity): TrendRow? {
        val comparator = Comparator.fromSymbol(row.comparator) ?: return null
        val draft = LabResultDraft(
            analyteId = null,
            rawName = TREND_NAME,
            comparator = comparator,
            value = row.valueText,
            unit = row.unit,
            referenceLow = row.refLowText,
            referenceHigh = row.refHighText,
            referenceLowOpen = row.refLowOpen,
            referenceHighOpen = row.refHighOpen,
        )
        val result = LabResultValidator.toResult(draft, row.id, row.recordId, null, 0) ?: return null
        return TrendRow(row.id, row.recordId, row.dateEpochDay, result.comparator, result.value, result.unit, result.reference)
    }

    private const val TREND_NAME = "trend"
}
