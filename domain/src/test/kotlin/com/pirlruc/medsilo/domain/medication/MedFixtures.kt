package com.pirlruc.medsilo.domain.medication

import java.math.BigDecimal

/** Synthetic ids and builders for the medication tests. */
object MedFixtures {
    const val MED: String = "00000000-0000-4000-8000-000000000001"
    const val SCHED: String = "00000000-0000-4000-8000-0000000000a1"
    const val SCHED2: String = "00000000-0000-4000-8000-0000000000a2"
    const val LOG: String = "00000000-0000-4000-8000-0000000000b1"

    fun medication(): Medication = Medication(MED, "Synthetic tablet", "tablets", archived = false, asNeeded = false)

    fun rule(
        id: String = SCHED,
        times: List<Int> = listOf(480),
        pattern: SchedulePattern = SchedulePattern.Daily,
        start: Long = 0,
        end: Long? = null,
    ): ScheduleRule = ScheduleRule(id, MED, times, pattern, start, end)

    fun schedule(
        id: String = SCHED,
        times: List<Int> = listOf(480),
        pattern: SchedulePattern = SchedulePattern.Daily,
        start: Long = 0,
        end: Long? = null,
        dose: String = "1",
    ): DoseSchedule = DoseSchedule(id, MED, times, pattern, start, end, BigDecimal(dose))

    fun log(
        id: String = LOG,
        loggedAt: Long = 1_000,
        outcome: DoseOutcome = DoseOutcome.TAKEN,
    ): DoseLog = DoseLog(id, MED, DoseSlot(SCHED, 20_000, 480), outcome, loggedAt, "Europe/Lisbon", 1_000)

    fun stock(
        kind: StockEventKind,
        units: String,
        at: Long,
        id: String = "00000000-0000-4000-8000-0000000000c1",
    ): StockEvent = StockEvent(id, MED, kind, BigDecimal(units), at)
}
