package com.pirlruc.medsilo.data.local

import com.pirlruc.medsilo.domain.medication.AsNeededDose
import com.pirlruc.medsilo.domain.medication.DoseLog
import com.pirlruc.medsilo.domain.medication.DoseOutcome
import com.pirlruc.medsilo.domain.medication.DoseSchedule
import com.pirlruc.medsilo.domain.medication.DoseSlot
import com.pirlruc.medsilo.domain.medication.Medication
import com.pirlruc.medsilo.domain.medication.MedicationValidator
import com.pirlruc.medsilo.domain.medication.SchedulePattern
import com.pirlruc.medsilo.domain.medication.StockEvent
import com.pirlruc.medsilo.domain.medication.StockEventKind
import java.math.BigDecimal
import java.time.DayOfWeek

/**
 * Medication rows to domain models and back. A row that no longer reads back as a valid model is left out and not
 * logged (it carries a label, so nothing about it is written anywhere).
 */
internal object MedicationMapper {
    private const val SCHEDULED = "SCHEDULED"
    private const val AS_NEEDED = "AS_NEEDED"
    private const val DAILY = "DAILY"
    private const val WEEKDAYS = "WEEKDAYS"
    private const val EVERY_N = "EVERY_N"

    /** Source of a row logged in the app. */
    const val SOURCE_APP = "APP"

    /** Source of a row that came from a notification action through the queue. */
    const val SOURCE_NOTIFICATION = "NOTIFICATION"

    fun toEntity(m: Medication, createdAt: Long): MedicationEntity = MedicationEntity(
        id = m.id,
        label = m.label,
        kind = if (m.asNeeded) AS_NEEDED else SCHEDULED,
        stockUnit = m.doseUnitsText,
        refillLeadDays = m.refillLeadDays,
        archived = m.archived,
        createdAt = createdAt,
        remindersEnabled = m.remindersEnabled,
    )

    fun toDomain(row: MedicationEntity): Medication? {
        val asNeeded = when (row.kind) {
            AS_NEEDED -> true
            SCHEDULED -> false
            else -> return null
        }
        val medication = Medication(row.id, row.label, row.stockUnit, row.archived, asNeeded, row.refillLeadDays, row.remindersEnabled)
        return medication.takeIf { MedicationValidator.check(it).isEmpty() }
    }

    fun toEntity(s: DoseSchedule, sortOrder: Int): DoseScheduleEntity {
        val (name, arg, anchor) = when (val p = s.pattern) {
            SchedulePattern.Daily -> Triple(DAILY, 0, null)
            is SchedulePattern.Weekdays -> Triple(WEEKDAYS, mask(p.days), null)
            is SchedulePattern.EveryNDays -> Triple(EVERY_N, p.n, p.anchorEpochDay)
        }
        return DoseScheduleEntity(
            id = s.id,
            medicationId = s.medicationId,
            unitsPerDoseText = s.doseUnits.toPlainString(),
            timesMinutes = s.timesMinutes.joinToString(","),
            pattern = name,
            patternArg = arg,
            anchorEpochDay = anchor,
            startEpochDay = s.startDay,
            endEpochDay = s.endDay,
            sortOrder = sortOrder,
        )
    }

    fun toDomain(row: DoseScheduleEntity): DoseSchedule? {
        val times = row.timesMinutes.split(",").map { it.toIntOrNull() ?: return null }
        val pattern = pattern(row) ?: return null
        val dose = row.unitsPerDoseText.toBigDecimalOrNull() ?: return null
        val schedule = DoseSchedule(row.id, row.medicationId, times, pattern, row.startEpochDay, row.endEpochDay, dose)
        return schedule.takeIf { MedicationValidator.check(it).isEmpty() }
    }

    private fun pattern(row: DoseScheduleEntity): SchedulePattern? = when (row.pattern) {
        DAILY -> SchedulePattern.Daily
        WEEKDAYS -> SchedulePattern.Weekdays(days(row.patternArg))
        EVERY_N -> row.anchorEpochDay?.let { SchedulePattern.EveryNDays(row.patternArg, it) }
        else -> null
    }

    private fun mask(days: Set<DayOfWeek>): Int = days.fold(0) { acc, day -> acc or (1 shl (day.value - 1)) }

    private fun days(mask: Int): Set<DayOfWeek> = DayOfWeek.entries.filter { mask and (1 shl (it.value - 1)) != 0 }.toSet()

    fun toEntity(log: DoseLog, source: String, unitsText: String?): DoseLogEntity = DoseLogEntity(
        id = log.id,
        medicationId = log.medicationId,
        scheduleId = log.slot.scheduleId,
        schedEpochDay = log.slot.epochDay,
        schedMinute = log.slot.minute,
        schedUtcMs = log.schedUtcMs,
        zoneId = log.zoneId,
        outcome = log.outcome.name,
        loggedAtMs = log.loggedAtMs,
        source = source,
        unitsText = unitsText,
    )

    /** The log of [row], or null for a PRN row (no schedule) or an unknown outcome. */
    fun toDomain(row: DoseLogEntity): DoseLog? {
        val schedule = row.scheduleId ?: return null
        val outcome = DoseOutcome.entries.firstOrNull { it.name == row.outcome } ?: return null
        val slot = DoseSlot(schedule, row.schedEpochDay, row.schedMinute)
        return DoseLog(row.id, row.medicationId, slot, outcome, row.loggedAtMs, row.zoneId, row.schedUtcMs)
    }

    /** The row of an as-needed dose: no schedule, the local day and minute the person saw, TAKEN, logged in the app. */
    fun toEntity(d: AsNeededDose): DoseLogEntity = DoseLogEntity(
        id = d.id,
        medicationId = d.medicationId,
        scheduleId = null,
        schedEpochDay = d.localDay(),
        schedMinute = d.localMinute(),
        schedUtcMs = d.takenAtMs,
        zoneId = d.zoneId,
        outcome = DoseOutcome.TAKEN.name,
        loggedAtMs = d.loggedAtMs,
        source = SOURCE_APP,
        unitsText = d.units?.toPlainString(),
    )

    /**
     * The as-needed dose of [row], or null for a row with a schedule, a skipped outcome or a value that no longer
     * reads back as valid. It is checked as of the instant it was taken, so an old dose stays readable.
     */
    fun toAsNeeded(row: DoseLogEntity): AsNeededDose? {
        if (row.scheduleId != null || row.outcome != DoseOutcome.TAKEN.name) return null
        val units = row.unitsText?.let { it.toBigDecimalOrNull() ?: return null }
        val dose = AsNeededDose(row.id, row.medicationId, row.schedUtcMs, row.zoneId, units, row.loggedAtMs)
        return dose.takeIf { MedicationValidator.check(it, it.takenAtMs).isEmpty() }
    }

    fun toEntity(e: StockEvent): StockEventEntity = StockEventEntity(e.id, e.medicationId, e.kind.name, e.units.toPlainString(), e.atMs)

    fun toDomain(row: StockEventEntity): StockEvent? {
        val kind = StockEventKind.entries.firstOrNull { it.name == row.kind } ?: return null
        val units: BigDecimal = row.unitsText.toBigDecimalOrNull() ?: return null
        return StockEvent(row.id, row.medicationId, kind, units, row.atMs).takeIf { MedicationValidator.check(it).isEmpty() }
    }
}
