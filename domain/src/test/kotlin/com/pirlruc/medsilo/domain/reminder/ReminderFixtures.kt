package com.pirlruc.medsilo.domain.reminder

import com.pirlruc.medsilo.domain.medication.DoseOutcome
import com.pirlruc.medsilo.domain.medication.DoseSlot
import com.pirlruc.medsilo.domain.medication.MedFixtures
import com.pirlruc.medsilo.domain.medication.SchedulePattern
import com.pirlruc.medsilo.domain.medication.ScheduleRule
import java.time.DayOfWeek

/** Synthetic reminder state for tests and fuzz seeds. */
object ReminderFixtures {
    const val ALIAS: String = "0123456789abcdef0123456789abcdef"
    const val PID: String = "lisa"
    const val PID2: String = "joão"
    const val ALIAS2: String = "fedcba9876543210"

    fun uuid(n: Int): String = "00000000-0000-4000-8000-%012x".format(n)

    fun slot(n: Int = 1, day: Long = 20_000, minute: Int = 480): DoseSlot = DoseSlot(uuid(0xa0 + n), day, minute)

    fun rule(n: Int = 1, pattern: SchedulePattern = SchedulePattern.Daily, end: Long? = null, times: List<Int> = listOf(480, 1200)): ScheduleRule = ScheduleRule(uuid(0xa0 + n), MedFixtures.MED, times, pattern, 19_000, end)

    fun rules(): ReminderRules = ReminderRules(
        listOf(
            PersonRules(
                ALIAS,
                PID,
                listOf(
                    rule(1),
                    rule(2, SchedulePattern.Weekdays(setOf(DayOfWeek.MONDAY, DayOfWeek.SUNDAY)), end = 21_000),
                    rule(3, SchedulePattern.EveryNDays(3, 19_001), times = listOf(0)),
                ),
                listOf(RefillInstant(MedFixtures.MED, 1_800_000_000_000)),
                setOf(slot(1, 20_001, 480)),
            ),
            PersonRules(ALIAS2, PID2, emptyList(), emptyList(), emptySet()),
        ),
    )

    fun ledger(): ReminderLedger = ReminderLedger(
        fired = setOf(slot(1), slot(2, 20_001, 0)),
        snoozes = mapOf(slot(1, 20_002, 600) to Snooze(1_800_000_000_000, 2), slot(2, 20_002, 700) to Snooze(null, 3)),
        refillSent = setOf(RefillKey(ALIAS, MedFixtures.MED, 1_800_000_000_000)),
        armed = setOf(slot(3, 20_003, 1200)),
        lastEvaluatedMs = 1_700_000_000_000,
    )

    fun dose(n: Int = 1, outcome: DoseOutcome = DoseOutcome.TAKEN): PendingDose = PendingDose(uuid(0xd0 + n), ALIAS, MedFixtures.MED, MedFixtures.SCHED, 20_000, 480, outcome, 1_700_000_000_000, "Europe/Lisbon", 1_699_999_000_000)
}
