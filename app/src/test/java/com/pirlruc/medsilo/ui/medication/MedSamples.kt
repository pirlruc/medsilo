package com.pirlruc.medsilo.ui.medication

import com.pirlruc.medsilo.data.DoseHistoryEntry
import com.pirlruc.medsilo.domain.medication.AsNeededDose
import com.pirlruc.medsilo.domain.medication.DoseLog
import com.pirlruc.medsilo.domain.medication.DoseOutcome
import com.pirlruc.medsilo.domain.medication.DoseSchedule
import com.pirlruc.medsilo.domain.medication.DoseSlot
import com.pirlruc.medsilo.domain.medication.Medication
import com.pirlruc.medsilo.domain.medication.ScheduleExpander
import com.pirlruc.medsilo.domain.medication.SchedulePattern
import com.pirlruc.medsilo.domain.medication.StockEvent
import com.pirlruc.medsilo.domain.medication.StockEventKind
import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId

/** Synthetic medicines, schedules, logs and stock for the medication screens. No real person or medicine. */
internal object MedSamples {
    val ZONE: ZoneId = ZoneId.of("UTC")
    val NOW: Instant = Instant.parse("2026-12-11T12:00:00Z")
    val TODAY: Long = ScheduleExpander.localDay(NOW.toEpochMilli(), ZONE)

    fun uuid(n: Int): String = "00000000-0000-4000-8000-%012x".format(n)

    val MED_A = uuid(1)
    val MED_B = uuid(2)
    val MED_PRN = uuid(3)
    val MED_OLD = uuid(4)
    val SCHED_A = uuid(0xa1)
    val SCHED_B = uuid(0xa2)

    val tabletA = Medication(MED_A, "Test tablet A", "tablets", archived = false, asNeeded = false)
    val syrupB = Medication(MED_B, "Test syrup B", "ml", archived = false, asNeeded = false, refillLeadDays = 3)
    val prn = Medication(MED_PRN, "Test drops C", "drops", archived = false, asNeeded = true)
    val archived = Medication(MED_OLD, "Test capsule D", "capsules", archived = true, asNeeded = false)

    val daily = DoseSchedule(SCHED_A, MED_A, listOf(480, 1200), SchedulePattern.Daily, TODAY - 10, null, BigDecimal.ONE)
    val weekdays = DoseSchedule(
        SCHED_B,
        MED_B,
        listOf(540),
        SchedulePattern.Weekdays(setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY)),
        TODAY - 3,
        TODAY + 30,
        BigDecimal("2.5"),
    )
    val everyN = DoseSchedule(uuid(0xa3), MED_A, listOf(1290), SchedulePattern.EveryNDays(3, TODAY), TODAY, null, BigDecimal("0.5"))

    fun count(units: String, id: Int = 0xc1, med: String = MED_A, kind: StockEventKind = StockEventKind.BASELINE, atMs: Long = NOW.toEpochMilli() - 3_600_000) = StockEvent(uuid(id), med, kind, BigDecimal(units), atMs)

    fun log(id: Int, day: Long, minute: Int, outcome: DoseOutcome, fromReminder: Boolean = false, schedule: String = SCHED_A, med: String = MED_A) = DoseHistoryEntry.Planned(
        DoseLog(uuid(id), med, DoseSlot(schedule, day, minute), outcome, NOW.toEpochMilli(), "UTC", 0),
        fromReminder,
    )

    /** An as-needed dose taken on local [day] of [ZONE] at [minute], with an optional amount. */
    fun prnDose(id: Int, day: Long, minute: Int, units: String? = null, med: String = MED_PRN) = AsNeededDose(uuid(id), med, ScheduleExpander.resolve(DoseSlot("", day, minute), ZONE), ZONE.id, units?.let(::BigDecimal), NOW.toEpochMilli())

    fun prnEntry(id: Int, day: Long, minute: Int, units: String? = null, med: String = MED_PRN) = DoseHistoryEntry.AsNeeded(prnDose(id, day, minute, units, med))
}
