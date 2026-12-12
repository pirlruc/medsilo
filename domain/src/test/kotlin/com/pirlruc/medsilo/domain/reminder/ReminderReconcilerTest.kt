package com.pirlruc.medsilo.domain.reminder

import com.pirlruc.medsilo.domain.medication.DoseSlot
import com.pirlruc.medsilo.domain.medication.MedFixtures
import com.pirlruc.medsilo.domain.medication.ScheduleExpander
import com.pirlruc.medsilo.domain.reminder.ReminderFixtures.ALIAS
import com.pirlruc.medsilo.domain.reminder.ReminderFixtures.PID
import com.pirlruc.medsilo.domain.reminder.ReminderReconciler.ARMED_WINDOW_MS
import com.pirlruc.medsilo.domain.reminder.ReminderReconciler.GRACE_MS
import com.pirlruc.medsilo.domain.reminder.ReminderReconciler.SNOOZE_MS
import java.time.LocalDate
import java.time.ZoneId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReminderReconcilerTest {
    private val zone = ZoneId.of("Europe/Lisbon")
    private val day = LocalDate.of(2027, 1, 12).toEpochDay()
    private val sched = MedFixtures.SCHED
    private val rule = ReminderFixtures.rule(1, times = listOf(480)).copy(id = sched, startDay = day, endDay = day + 1)
    private val slot = DoseSlot(sched, day, 480)
    private val at = ScheduleExpander.resolve(slot, zone)
    private val minute = 60_000L

    private fun rules(
        early: Set<DoseSlot> = emptySet(),
        refills: List<RefillInstant> = emptyList(),
    ): ReminderRules = ReminderRules(listOf(PersonRules(ALIAS, PID, listOf(rule), refills, early)))

    private fun plan(
        now: Long,
        ledger: ReminderLedger = ReminderLedger(),
        rules: ReminderRules = rules(),
        queue: PendingQueue = PendingQueue(),
    ): ReminderPlan = ReminderReconciler.plan(rules, ledger, queue, now, zone)

    @Test
    fun beforeTheSlotNothingIsDueAndTheAlarmIsWantedAtTheSlot() {
        val p = plan(at - 5 * minute)
        assertEquals(emptyList<DueDose>(), p.doses)
        assertEquals(at, p.nextMs)
        assertEquals(listOf(slot), p.nextSlots)
        assertFalse(p.clockWentBack)
    }

    @Test
    fun anUnarmedSlotIsDueInsideTheGraceAndDroppedAfterIt() {
        assertEquals(listOf(DueDose(ALIAS, slot, at)), plan(at).doses)
        assertEquals(1, plan(at + GRACE_MS - 1).doses.size)
        assertEquals(0, plan(at + GRACE_MS).doses.size)
        // After the drop the next pending slot is tomorrow's.
        assertEquals(ScheduleExpander.resolve(DoseSlot(sched, day + 1, 480), zone), plan(at + 2 * GRACE_MS).nextMs)
    }

    @Test
    fun anArmedSlotIsShownUpToSixHoursAfterItsAlarm() {
        val armed = ReminderLedger(armed = setOf(slot))
        assertEquals(1, plan(at + 3 * GRACE_MS, armed).doses.size)
        assertEquals(1, plan(at + ARMED_WINDOW_MS - 1, armed).doses.size)
        assertEquals(0, plan(at + ARMED_WINDOW_MS, armed).doses.size)
        assertEquals(0, plan(at + 3 * GRACE_MS, ReminderLedger(armed = setOf(slot.copy(minute = 481)))).doses.size)
    }

    @Test
    fun firedEarlyAndQueuedSlotsAreNotPending() {
        val fired = ReminderLedger(fired = setOf(slot))
        assertEquals(0, plan(at, fired).doses.size)
        assertEquals(0, plan(at, ReminderLedger(armed = setOf(slot), fired = setOf(slot))).doses.size)
        assertEquals(0, plan(at, rules = rules(early = setOf(slot))).doses.size)
        val queued = PendingQueue(listOf(ReminderFixtures.dose(1).copy(scheduleId = sched, epochDay = day, minute = 480)))
        assertEquals(0, plan(at, queue = queued).doses.size)
        assertTrue(plan(at, rules = rules(early = setOf(slot))).nextMs!! > at)
    }

    @Test
    fun postingRecordsTheFiredLedgerSoNothingFiresTwice() {
        val first = plan(at)
        val ledger = ReminderReconciler.markPosted(first.ledger, first)
        assertEquals(setOf(slot), ledger.fired)
        val second = plan(at + minute, ledger)
        assertEquals(emptyList<DueDose>(), second.doses)
        assertTrue(second.nextMs!! > at)
    }

    @Test
    fun snoozeWaitsTenMinutesAndAllowsThreePerSlot() {
        var ledger = ReminderReconciler.markPosted(plan(at).ledger, plan(at))
        val times = mutableListOf<Long>()
        var now = at
        repeat(3) {
            ledger = ReminderReconciler.snooze(ledger, slot, now)!!
            assertEquals(Snooze(now + SNOOZE_MS, it + 1), ledger.snoozes[slot])
            val waiting = plan(now + SNOOZE_MS - 1, ledger)
            assertEquals(now + SNOOZE_MS, waiting.nextMs)
            assertEquals(emptyList<DueDose>(), waiting.snoozed)
            now += SNOOZE_MS
            val due = plan(now, ledger)
            assertEquals(listOf(DueDose(ALIAS, slot, now)), due.snoozed)
            times += now
            ledger = ReminderReconciler.markPosted(due.ledger, due)
            assertNull(ledger.snoozes[slot]!!.untilMs)
            assertEquals(emptyList<DueDose>(), plan(now + 1, ledger).snoozed)
        }
        assertNull(ReminderReconciler.snooze(ledger, slot, now))
        assertEquals(3, times.size)
    }

    @Test
    fun aSnoozeIsDroppedWhenTheSlotIsAnsweredOrTooOld() {
        val snoozed = ReminderLedger(fired = setOf(slot), snoozes = mapOf(slot to Snooze(at + SNOOZE_MS, 1)))
        assertEquals(1, plan(at + SNOOZE_MS, snoozed).snoozed.size)
        assertEquals(0, plan(at + SNOOZE_MS, snoozed, rules(early = setOf(slot))).snoozed.size)
        val stale = plan(at + SNOOZE_MS + ARMED_WINDOW_MS + 1, snoozed)
        assertEquals(emptyList<DueDose>(), stale.snoozed)
        assertTrue(stale.ledger.snoozes.isEmpty())
        val fullSnoozes = ReminderLedger(snoozes = (1..ReminderLimits.MAX_SNOOZES).associate { DoseSlot(sched, it.toLong(), 0) to Snooze(1, 1) })
        assertNull(ReminderReconciler.snooze(fullSnoozes, slot, 0))
        assertTrue(ReminderReconciler.snooze(fullSnoozes, DoseSlot(sched, 1, 0), 0) != null)
    }

    @Test
    fun refillRemindersAreDueOnceAndNeverExpire() {
        val refill = RefillInstant(MedFixtures.MED, at + 10 * minute)
        val r = rules(refills = listOf(refill))
        val key = RefillKey(ALIAS, MedFixtures.MED, refill.instantMs)
        assertEquals(emptyList<RefillKey>(), plan(at, rules = r).refills)
        assertEquals(listOf(key), plan(at + 10 * minute, rules = r).refills)
        val weeks = plan(at + 20L * 86_400_000L, rules = r)
        assertEquals(listOf(key), weeks.refills)
        val sent = ReminderReconciler.markPosted(weeks.ledger, weeks)
        assertEquals(setOf(key), sent.refillSent)
        assertEquals(emptyList<RefillKey>(), plan(at + 21L * 86_400_000L, sent, r).refills)
        // A new baseline gives a new instant, which is not sent yet.
        val moved = rules(refills = listOf(RefillInstant(MedFixtures.MED, refill.instantMs + 1)))
        assertEquals(1, plan(at + 21L * 86_400_000L, sent, moved).refills.size)
    }

    @Test
    fun nextIsTheEarliestOfSlotsSnoozesAndRefills() {
        val ledger = ReminderLedger(fired = setOf(slot), snoozes = mapOf(slot to Snooze(at + 30 * minute, 1)))
        val refill = RefillInstant(MedFixtures.MED, at + 20 * minute)
        val p = plan(at + 5 * minute, ledger, rules(refills = listOf(refill)))
        assertEquals(at + 20 * minute, p.nextMs)
        assertEquals(emptyList<DoseSlot>(), p.nextSlots)
        val sentRefill = ledger.copy(refillSent = setOf(RefillKey(ALIAS, MedFixtures.MED, refill.instantMs)))
        assertEquals(at + 30 * minute, plan(at + 5 * minute, sentRefill, rules(refills = listOf(refill))).nextMs)
        val done = ReminderRules(listOf(PersonRules(ALIAS, PID, emptyList(), emptyList(), emptySet())))
        assertNull(plan(at, rules = done).nextMs)
        assertNull(ReminderReconciler.plan(ReminderRules(emptyList()), ReminderLedger(), PendingQueue(), at, zone).nextMs)
    }

    @Test
    fun aClockSetBackIsResetAndFiredSlotsDoNotFireAgain() {
        val fired = ReminderLedger(fired = setOf(slot), lastEvaluatedMs = at + 3 * 3_600_000L)
        val p = plan(at + minute, fired)
        assertTrue(p.clockWentBack)
        assertEquals(at + minute, p.ledger.lastEvaluatedMs)
        assertEquals(emptyList<DueDose>(), p.doses)
        val nearly = plan(at + minute, ReminderLedger(lastEvaluatedMs = at + minute + ReminderReconciler.CLOCK_BACK_MS))
        assertFalse(nearly.clockWentBack)
        val unfired = plan(at + minute, ReminderLedger(lastEvaluatedMs = at + 3 * 3_600_000L))
        assertTrue(unfired.clockWentBack)
        assertEquals(1, unfired.doses.size)
    }

    @Test
    fun aZoneChangeDoesNotFireAnAlreadyShownSlotAgain() {
        val shown = ReminderLedger(fired = setOf(slot))
        val newYork = ZoneId.of("America/New_York")
        val west = ReminderReconciler.plan(rules(), shown, PendingQueue(), at + 5 * 3_600_000L, newYork)
        assertEquals(emptyList<DueDose>(), west.doses)
        val fresh = ReminderReconciler.plan(rules(), ReminderLedger(), PendingQueue(), at + 5 * 3_600_000L + minute, newYork)
        assertEquals(1, fresh.doses.size)
    }

    @Test
    fun armingRecordsTheNextSlotAndForgetsFiredOnes() {
        val p = plan(at - minute)
        val armed = ReminderReconciler.markArmed(p.ledger, p)
        assertEquals(setOf(slot), armed.armed)
        val shown = plan(at, armed)
        val after = ReminderReconciler.markPosted(shown.ledger, shown)
        assertEquals(emptySet<DoseSlot>(), after.armed)
        val again = ReminderReconciler.markArmed(after, plan(at + minute, after))
        assertEquals(setOf(DoseSlot(sched, day + 1, 480)), again.armed)
        val full = ReminderLedger(armed = (1..ReminderLimits.MAX_ARMED).map { DoseSlot(sched, 5_000L + it, 0) }.toSet())
        assertEquals(ReminderLimits.MAX_ARMED, ReminderReconciler.markArmed(full, p).armed.size)
        assertTrue(slot in ReminderReconciler.markArmed(full, p).armed)
    }

    @Test
    fun pruneKeepsTwoLocalDays() {
        val old = DoseSlot(sched, day - 2, 480)
        val yesterday = DoseSlot(sched, day - 1, 480)
        val ledger = ReminderLedger(
            fired = setOf(old, yesterday, slot),
            armed = setOf(old, slot),
            snoozes = mapOf(old to Snooze(1, 1), yesterday to Snooze(1, 1)),
        )
        val pruned = ReminderReconciler.prune(ledger, day)
        assertEquals(setOf(yesterday, slot), pruned.fired)
        assertEquals(setOf(slot), pruned.armed)
        assertEquals(setOf(yesterday), pruned.snoozes.keys)
    }

    @Test
    fun refillKeysAreCappedWhenMarkingPosted() {
        val sent = (1..ReminderLimits.MAX_REFILL_SENT).map { RefillKey(ALIAS, MedFixtures.MED, it.toLong()) }.toSet()
        val r = rules(refills = listOf(RefillInstant(MedFixtures.MED, 0)))
        val p = plan(at, ReminderLedger(refillSent = sent), r)
        val marked = ReminderReconciler.markPosted(p.ledger, p)
        assertEquals(ReminderLimits.MAX_REFILL_SENT, marked.refillSent.size)
        assertFalse(RefillKey(ALIAS, MedFixtures.MED, 0) in marked.refillSent && RefillKey(ALIAS, MedFixtures.MED, 1) in marked.refillSent)
    }
}
