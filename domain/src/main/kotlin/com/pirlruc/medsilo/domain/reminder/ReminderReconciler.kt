package com.pirlruc.medsilo.domain.reminder

import com.pirlruc.medsilo.domain.medication.DoseSlot
import com.pirlruc.medsilo.domain.medication.ScheduleExpander
import java.time.ZoneId

/** A dose reminder to show now, for the person with [alias]. */
data class DueDose(val alias: String, val slot: DoseSlot, val instantMs: Long)

/**
 * What a reconcile decided. [doses], [snoozed] and [refills] are due now (their instant is not after the evaluation time)
 * and are shown by the caller. [nextMs] is the earliest instant among everything pending, due or not; null when nothing
 * is pending. A caller sets its alarm at the later of [nextMs] and the current time. [nextSlots] are the slots whose
 * instant is [nextMs]; they are the ones to record as armed. [ledger] is the input ledger with the evaluation time updated
 * and stale snoozes removed; it still has to be passed through [ReminderReconciler.markPosted] after posting.
 */
data class ReminderPlan(
    val doses: List<DueDose>,
    val snoozed: List<DueDose>,
    val refills: List<RefillKey>,
    val nextMs: Long?,
    val nextSlots: List<DoseSlot>,
    val clockWentBack: Boolean,
    val ledger: ReminderLedger,
)

/**
 * Decides which reminders are due and when the next alarm is wanted, from the rules, the ledger and the pending queue.
 * Pure: it posts nothing and stores nothing.
 *
 * - A slot is pending when it is not in the fired ledger, not recorded early and not already answered in the queue.
 * - An unarmed slot is due while its instant is within [GRACE_MS] before the evaluation time; after that it is dropped.
 * - A slot in the armed set is shown whenever its alarm arrives, up to [ARMED_WINDOW_MS] after its instant. The grace
 *   applies to unarmed slots only.
 * - A snooze is due at its deadline, with the same window; at most [MAX_SNOOZES] per slot.
 * - A refill reminder is due at its instant and never expires; it is sent once per key.
 * - A last-evaluated time more than [CLOCK_BACK_MS] ahead of now means the clock went back: it is reset, and the fired
 *   ledger prevents a second fire of anything already shown.
 */
object ReminderReconciler {
    /** How long after its time an unarmed reminder may still be shown: 60 minutes. */
    const val GRACE_MS: Long = 60L * 60_000L

    /** How long a snoozed reminder waits: 10 minutes. */
    const val SNOOZE_MS: Long = 10L * 60_000L

    /** Most snoozes of one slot. */
    const val MAX_SNOOZES: Int = 3

    /** How long after its time an armed reminder is still shown: 6 hours. */
    const val ARMED_WINDOW_MS: Long = 6L * 60L * 60_000L

    /** Clock set back by more than this many milliseconds counts as a clock change: 5 minutes. */
    const val CLOCK_BACK_MS: Long = 5L * 60_000L

    private const val FUTURE_SPARE = 16
    private const val KEEP_DAYS = 1L

    /** The plan for [rules] and [ledger] at [nowMs] in [zone]; slots answered in [queue] are not pending. */
    fun plan(rules: ReminderRules, ledger: ReminderLedger, queue: PendingQueue, nowMs: Long, zone: ZoneId): ReminderPlan {
        val owner = rules.persons.flatMap { p -> p.schedules.map { it.id to p.alias } }.toMap()
        val answered = rules.persons.flatMap { it.early }.toSet() + queue.items.map { it.slot() }
        val blocked = ledger.fired + answered
        val all = rules.persons.flatMap { it.schedules }
        val fresh = ledger.copy(
            lastEvaluatedMs = nowMs,
            snoozes = ledger.snoozes.filterValues { it.untilMs == null || nowMs - it.untilMs <= ARMED_WINDOW_MS },
        )
        val recent = ScheduleExpander.fires(all, nowMs - ARMED_WINDOW_MS, nowMs, zone)
            .filter { it.slot !in blocked && (it.instantMs > nowMs - GRACE_MS || it.slot in ledger.armed) }
        val future = ScheduleExpander.nextFires(all, nowMs, zone, FUTURE_SPARE + blocked.size).filter { it.slot !in blocked }
        val waiting = fresh.snoozes.mapNotNull { (slot, s) -> s.untilMs?.takeIf { slot !in answered }?.let { it to slot } }
        val unsent = rules.persons.flatMap { p -> p.refills.map { RefillKey(p.alias, it.medicationId, it.instantMs) } }
            .filter { it !in ledger.refillSent }
        val pending = (recent + future).map { it.instantMs to it.slot } + waiting
        val next = (pending.map { it.first } + unsent.map { it.instantMs }).minOrNull()
        return ReminderPlan(
            doses = recent.mapNotNull { due(it.slot, it.instantMs, owner) },
            snoozed = waiting.filter { it.first <= nowMs }.sortedBy { it.first }.mapNotNull { due(it.second, it.first, owner) },
            refills = unsent.filter { it.instantMs <= nowMs }.sortedBy { it.instantMs },
            nextMs = next,
            nextSlots = pending.filter { it.first == next }.map { it.second }.distinct(),
            clockWentBack = ledger.lastEvaluatedMs > nowMs + CLOCK_BACK_MS,
            ledger = fresh,
        )
    }

    /** [ledger] after the reminders in [plan] were shown: they are recorded as fired, sent or no longer waiting. */
    fun markPosted(ledger: ReminderLedger, plan: ReminderPlan): ReminderLedger {
        val shown = plan.doses.map { it.slot }.toSet()
        val snoozes = ledger.snoozes.mapValues { (slot, s) -> if (plan.snoozed.any { it.slot == slot }) s.copy(untilMs = null) else s }
        val sent = (ledger.refillSent + plan.refills).sortedBy { it.instantMs }.takeLast(ReminderLimits.MAX_REFILL_SENT).toSet()
        return ledger.copy(fired = ledger.fired + shown, snoozes = snoozes, refillSent = sent, armed = ledger.armed - shown)
    }

    /** [ledger] with the slots of [plan]'s next alarm added to the armed set, and fired slots removed from it. */
    fun markArmed(ledger: ReminderLedger, plan: ReminderPlan): ReminderLedger {
        val armed = (
            ledger.armed - ledger.fired + plan.nextSlots.filter {
                it !in ledger.fired
            }
            ).toList().takeLast(ReminderLimits.MAX_ARMED)
        return ledger.copy(armed = armed.toSet())
    }

    /** [ledger] with one more snooze for [slot], or null when it has used all [MAX_SNOOZES]. */
    fun snooze(ledger: ReminderLedger, slot: DoseSlot, nowMs: Long): ReminderLedger? {
        val used = ledger.snoozes[slot]?.count ?: 0
        if (used >= MAX_SNOOZES || ledger.snoozes.size >= ReminderLimits.MAX_SNOOZES && slot !in ledger.snoozes) return null
        return ledger.copy(snoozes = ledger.snoozes + (slot to Snooze(nowMs + SNOOZE_MS, used + 1)))
    }

    /** [ledger] keeping only fired ids, armed slots and snoozes from the local day before [todayEpochDay] onward (two local days). */
    fun prune(ledger: ReminderLedger, todayEpochDay: Long): ReminderLedger {
        val from = todayEpochDay - KEEP_DAYS
        return ledger.copy(
            fired = ledger.fired.filter { it.epochDay >= from }.toSet(),
            armed = ledger.armed.filter { it.epochDay >= from }.toSet(),
            snoozes = ledger.snoozes.filterKeys { it.epochDay >= from },
        )
    }

    private fun due(slot: DoseSlot, instantMs: Long, owner: Map<String, String>): DueDose? =
        owner[slot.scheduleId]?.let { DueDose(it, slot, instantMs) }
}
