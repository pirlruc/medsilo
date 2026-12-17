package com.pirlruc.medsilo.data

import com.pirlruc.medsilo.data.local.DoseLogEntity
import com.pirlruc.medsilo.data.local.MedicationMapper
import com.pirlruc.medsilo.data.local.MedsiloDatabase
import com.pirlruc.medsilo.domain.medication.AsNeededDose
import com.pirlruc.medsilo.domain.medication.DoseLog
import com.pirlruc.medsilo.domain.medication.DoseOutcome
import com.pirlruc.medsilo.domain.medication.DoseSchedule
import com.pirlruc.medsilo.domain.medication.DoseSlot
import com.pirlruc.medsilo.domain.medication.Medication
import com.pirlruc.medsilo.domain.medication.MedicationIssue
import com.pirlruc.medsilo.domain.medication.MedicationValidator
import com.pirlruc.medsilo.domain.medication.MergeDecision
import com.pirlruc.medsilo.domain.medication.RefillEstimate
import com.pirlruc.medsilo.domain.medication.RefillMath
import com.pirlruc.medsilo.domain.medication.ScheduleExpander
import com.pirlruc.medsilo.domain.medication.StockEvent
import com.pirlruc.medsilo.domain.reminder.PendingDose
import com.pirlruc.medsilo.domain.reminder.PersonRules
import com.pirlruc.medsilo.domain.reminder.RefillInstant
import com.pirlruc.medsilo.domain.reminder.ReminderLimits
import com.pirlruc.medsilo.domain.reminder.ReminderReconciler
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/**
 * Medicines, schedules, dose logs and stock of the person whose database is open. Writes run as children of the
 * session's [Vault] like [ReadingRepository]'s: a lock, eviction or person switch ends them as `Locked` with nothing
 * written. A caller holds the repository of its own session and never looks one up at save time.
 *
 * Foreign keys are enforced on writes (see the handoff), so an orphan insert throws; every parent check and every
 * child delete is still written out here, child first, so a bad entry is dropped and counted instead of thrown.
 * Dose log rows are written only by [DoseLogWriter]. No store, key or notification call runs inside a transaction.
 */
class MedicationRepository internal constructor(
    private val database: MedsiloDatabase,
    private val vault: Vault,
    private val now: () -> Instant = Instant::now,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val onChanged: suspend (MedicationRepository) -> Unit = {},
) {
    private val medications = database.medicationDao()
    private val schedules = database.doseScheduleDao()
    private val logs = database.doseLogDao()
    private val stock = database.stockEventDao()
    private val writer = DoseLogWriter(database, logs)

    /** Active medicines first, then archived ones, by label. */
    fun observeMedications(): Flow<List<Medication>> = medications.observeAll().map { rows -> rows.mapNotNull(MedicationMapper::toDomain) }

    /** The schedules of [medicationId], in the order they were added. */
    fun observeSchedules(medicationId: String): Flow<List<DoseSchedule>> = schedules.observeAll().map { rows ->
        rows.filter { it.medicationId == medicationId }.mapNotNull(MedicationMapper::toDomain)
    }

    /** The stock events of [medicationId], oldest first. */
    fun observeStock(medicationId: String): Flow<List<StockEvent>> = stock.observeFor(medicationId).map { rows ->
        rows.mapNotNull(MedicationMapper::toDomain)
    }

    /**
     * Every planned dose of active scheduled medicines on local days [fromDay]..[toDay] (at most [MAX_RANGE_DAYS] days)
     * in [zone], from the domain expander, with the recorded outcome of each. Today's slots are `fromDay == toDay`.
     */
    fun observeSlots(fromDay: Long, toDay: Long, zone: ZoneId): Flow<List<SlotEntry>> {
        val last = minOf(toDay, fromDay + MAX_RANGE_DAYS - 1)
        return combine(medications.observeAll(), schedules.observeAll(), logs.observeBetween(fromDay, last)) { meds, plans, rows ->
            val outcomes = rows.mapNotNull(MedicationMapper::toDomain).associate { it.slot to it.outcome }
            slotEntries(
                meds.mapNotNull(MedicationMapper::toDomain),
                plans.mapNotNull(MedicationMapper::toDomain),
                outcomes,
                fromDay..last,
                zone,
            )
        }
    }

    private fun slotEntries(
        meds: List<Medication>,
        plans: List<DoseSchedule>,
        outcomes: Map<DoseSlot, DoseOutcome>,
        days: LongRange,
        zone: ZoneId,
    ): List<SlotEntry> {
        val active = meds.filter { !it.archived && !it.asNeeded }.associateBy { it.id }
        return plans.flatMap { plan ->
            val med = active[plan.medicationId]
            days.flatMap { ScheduleExpander.slotsOn(plan.rule(), it) }.mapNotNull { slot ->
                med?.let {
                    SlotEntry(slot, it.id, it.label, it.doseUnitsText, plan.doseUnits, ScheduleExpander.resolve(slot, zone), outcomes[slot])
                }
            }
        }.sortedWith(compareBy({ it.instantMs }, { it.label }, { it.slot.scheduleId }))
    }

    /**
     * The recorded outcomes of [medicationId], newest first (planned doses by their slot, as-needed doses by the local
     * time taken), at most [MAX_HISTORY].
     */
    fun observeHistory(medicationId: String): Flow<List<DoseHistoryEntry>> =
        logs.observeForMedication(medicationId, MAX_HISTORY).map { rows -> rows.mapNotNull(::historyEntry) }

    private fun historyEntry(row: DoseLogEntity): DoseHistoryEntry? = if (row.scheduleId == null) {
        MedicationMapper.toAsNeeded(row)?.let { DoseHistoryEntry.AsNeeded(it) }
    } else {
        MedicationMapper.toDomain(row)?.let { DoseHistoryEntry.Planned(it, row.source == MedicationMapper.SOURCE_NOTIFICATION) }
    }

    /**
     * Every active as-needed medicine with the doses logged on local day [day], newest first. The day is the local day
     * the person saw when logging, so no zone is needed to read it.
     */
    fun observeAsNeededDay(day: Long): Flow<List<AsNeededEntry>> =
        combine(medications.observeAll(), logs.observeBetween(day, day)) { meds, rows ->
            val doses = rows.mapNotNull(MedicationMapper::toAsNeeded).groupBy { it.medicationId }
            meds.mapNotNull(MedicationMapper::toDomain).filter { it.asNeeded && !it.archived }.map { med ->
                val mine = doses[med.id].orEmpty().sortedWith(compareByDescending<AsNeededDose> { it.takenAtMs }.thenBy { it.id })
                AsNeededEntry(med.id, med.label, med.doseUnitsText, mine)
            }
        }

    /** The refill estimate of [medicationId] now, or null while that medicine does not exist. */
    fun observeRefill(medicationId: String, zone: ZoneId): Flow<RefillEstimate?> =
        combine(medications.observeAll(), schedules.observeAll(), stock.observeFor(medicationId)) { meds, plans, events ->
            meds.firstOrNull { it.id == medicationId }?.let(MedicationMapper::toDomain)?.let { med ->
                RefillMath.estimate(
                    med,
                    plans.mapNotNull(MedicationMapper::toDomain),
                    events.mapNotNull(MedicationMapper::toDomain),
                    now().toEpochMilli(),
                    zone,
                )
            }
        }

    /** Creates or edits a medicine; the creation time of an existing one is kept. */
    suspend fun saveMedication(medication: Medication): MedicationSaveResult {
        val issues = MedicationValidator.check(medication)
        if (issues.isNotEmpty()) return MedicationSaveResult.Invalid(issues)
        return announcing(MedicationSaveResult.Locked, ::saved) {
            val created = medications.byId(medication.id)?.createdAt ?: now().toEpochMilli()
            medications.upsert(MedicationMapper.toEntity(medication, created))
            MedicationSaveResult.Saved
        }
    }

    /** Creates a schedule or corrects one in place. A schedule keeps its medicine and its place in the order. */
    suspend fun saveSchedule(schedule: DoseSchedule): MedicationSaveResult {
        val issues = MedicationValidator.check(schedule)
        if (issues.isNotEmpty()) return MedicationSaveResult.Invalid(issues)
        return announcing(MedicationSaveResult.Locked, ::saved) {
            val existing = schedules.byId(schedule.id)
            val parentOk =
                medications.byId(schedule.medicationId) != null && (existing == null || existing.medicationId == schedule.medicationId)
            if (parentOk) {
                val order = existing?.sortOrder ?: ((schedules.maxSortOrder(schedule.medicationId) ?: -1) + 1)
                schedules.upsert(MedicationMapper.toEntity(schedule, order))
                MedicationSaveResult.Saved
            } else {
                MedicationSaveResult.NotFound
            }
        }
    }

    /** "Removes" a schedule: it stops on [endDay] (inclusive). The row and the doses logged against it stay. */
    suspend fun endSchedule(id: String, endDay: Long): MedicationSaveResult = announcing(MedicationSaveResult.Locked, ::saved) {
        val row = schedules.byId(id)
        when {
            row == null -> MedicationSaveResult.NotFound
            endDay < row.startEpochDay -> MedicationSaveResult.Invalid(setOf(MedicationIssue.DATE_RANGE_INVALID))
            else -> {
                schedules.setEndDay(id, endDay)
                MedicationSaveResult.Saved
            }
        }
    }

    /** Adds or edits a stock event of an existing medicine. */
    suspend fun saveStockEvent(event: StockEvent): MedicationSaveResult {
        val issues = MedicationValidator.check(event)
        if (issues.isNotEmpty()) return MedicationSaveResult.Invalid(issues)
        return announcing(MedicationSaveResult.Locked, ::saved) {
            if (medications.byId(event.medicationId) == null) {
                MedicationSaveResult.NotFound
            } else {
                stock.upsert(MedicationMapper.toEntity(event))
                MedicationSaveResult.Saved
            }
        }
    }

    /** Deletes one stock event. */
    suspend fun deleteStockEvent(id: String): DeleteResult = announcing(DeleteResult.Locked, ::deleted) {
        if (stock.delete(id) > 0) DeleteResult.Deleted else DeleteResult.NotFound
    }

    /**
     * Deletes a medicine and everything that hangs off it in one transaction: its dose log, stock events and
     * schedules first, then the medicine (children first, so the enforced keys never see an orphan).
     */
    suspend fun deleteMedication(id: String): DeleteResult = announcing(DeleteResult.Locked, ::deleted) {
        logs.deleteForMedication(id)
        stock.deleteForMedication(id)
        schedules.deleteForMedication(id)
        if (medications.delete(id) > 0) DeleteResult.Deleted else DeleteResult.NotFound
    }

    /**
     * Records [outcome] for [slot] taken in the app, at the current time. A later call for the same slot replaces the
     * earlier outcome (Skip, then Taken, ends as Taken). [DoseLogResult.NotFound] when the slot is not one of the schedule.
     */
    suspend fun logDose(slot: DoseSlot, outcome: DoseOutcome, zone: ZoneId): DoseLogResult = announcing(DoseLogResult.Locked, ::logged) {
        val medicationId = schedules.byId(slot.scheduleId)?.medicationId
        val log = medicationId?.let {
            DoseLog(newId(), it, slot, outcome, now().toEpochMilli(), zone.id, ScheduleExpander.resolve(slot, zone))
        }
        val decision = log?.let { mergeChecked(it, MedicationMapper.SOURCE_APP) }
        decision?.let { DoseLogResult.Logged(it) } ?: DoseLogResult.NotFound
    }

    /**
     * Records a dose of the as-needed medicine [medicationId], taken at [takenAtMs] in [zone], with [units] when the
     * person entered an amount. Nothing is deducted from the stock and no reminder is published. [AsNeededResult.NotFound]
     * when the medicine is missing, archived or not an as-needed one.
     */
    suspend fun logAsNeeded(medicationId: String, takenAtMs: Long, units: BigDecimal?, zone: ZoneId): AsNeededResult {
        val nowMs = now().toEpochMilli()
        val dose = AsNeededDose(newId(), medicationId, takenAtMs, zone.id, units, nowMs)
        val issues = MedicationValidator.check(dose, nowMs)
        if (issues.isNotEmpty()) return AsNeededResult.Invalid(issues)
        return committed(AsNeededResult.Locked) {
            val med = medications.byId(medicationId)?.let(MedicationMapper::toDomain)
            if (med == null || med.archived || !med.asNeeded) {
                AsNeededResult.NotFound
            } else {
                writer.insertAsNeeded(MedicationMapper.toEntity(dose))
                AsNeededResult.Logged(dose.id)
            }
        }
    }

    /** Removes the as-needed dose [id]. A row of a planned dose is never removed here: it answers `NotFound`. */
    suspend fun removeAsNeeded(id: String): DeleteResult = committed(DeleteResult.Locked) {
        if (writer.deleteAsNeeded(id)) DeleteResult.Deleted else DeleteResult.NotFound
    }

    /**
     * Applies the queued notification outcomes [entries] of this person (the caller selects them by the person's
     * alias). An entry whose medicine, schedule or slot does not exist is dropped. The zone and instant come from the
     * entry, the dose text from the schedule row. Replaying the same entries changes nothing. The caller removes
     * [DrainResult.Drained.settled] from the queue, exactly those and no others.
     */
    suspend fun drainPending(entries: List<PendingDose>): DrainResult = committed(DrainResult.Locked) {
        val applied = mutableSetOf<String>()
        val dropped = mutableSetOf<String>()
        for (entry in entries) {
            val log = DoseLog(entry.id, entry.medicationId, entry.slot(), entry.outcome, entry.loggedAtMs, entry.zoneId, entry.schedUtcMs)
            val target = if (mergeChecked(log, MedicationMapper.SOURCE_NOTIFICATION) != null) applied else dropped
            target += entry.id
        }
        DrainResult.Drained(applied, dropped)
    }

    /** Merges [log] when its medicine and schedule exist, the schedule includes the slot and the row is valid; null otherwise. */
    private suspend fun mergeChecked(log: DoseLog, source: String): MergeDecision? {
        val plan = schedules.byId(log.slot.scheduleId)?.let(MedicationMapper::toDomain)
        val ok = plan != null &&
            plan.medicationId == log.medicationId &&
            medications.byId(log.medicationId) != null &&
            ScheduleExpander.slotsOn(plan.rule(), log.slot.epochDay).any { it.minute == log.slot.minute } &&
            MedicationValidator.check(log).isEmpty()
        return if (ok) writer.merge(MedicationMapper.toEntity(log, source, plan.doseUnits.toPlainString())) else null
    }

    /**
     * The person's entry for `rem.rules.v1`: dose-free schedule rules, refill instants and the slots logged in the app
     * whose instant is after now minus the reminder grace. [alias] is the person's random reminder alias and [personId]
     * the registry id, both supplied by the caller. Archived and as-needed medicines, and medicines whose reminders are
     * switched off, contribute nothing. Null when the vault closed.
     */
    suspend fun rulesFor(alias: String, personId: String, zone: ZoneId): PersonRules? = committed<PersonRules?>(null) {
        val nowMs = now().toEpochMilli()
        val meds = medications.all().mapNotNull(MedicationMapper::toDomain).filter { !it.archived && !it.asNeeded && it.remindersEnabled }
        val ids = meds.map { it.id }.toSet()
        val plans = schedules.all().mapNotNull(MedicationMapper::toDomain).filter { it.medicationId in ids }
        val events = stock.all().mapNotNull(MedicationMapper::toDomain)
        val early = logs.appLoggedAfter(nowMs - ReminderReconciler.GRACE_MS).mapNotNull(MedicationMapper::toDomain)
        val today = ScheduleExpander.localDay(nowMs, zone)
        PersonRules(
            alias,
            personId,
            plans.filter { (it.endDay ?: Long.MAX_VALUE) >= today - 1 }.map { it.rule() }.take(ReminderLimits.MAX_SCHEDULES),
            refills(meds, plans, events, nowMs, zone),
            early.map { it.slot }.take(ReminderLimits.MAX_EARLY).toSet(),
        )
    }

    private fun refills(
        meds: List<Medication>,
        plans: List<DoseSchedule>,
        events: List<StockEvent>,
        nowMs: Long,
        zone: ZoneId,
    ): List<RefillInstant> = meds.mapNotNull { med ->
        (RefillMath.estimate(med, plans, events, nowMs, zone) as? RefillEstimate.Lasts)?.let {
            RefillInstant(med.id, RefillMath.refillInstantMs(it, zone))
        }
    }.take(ReminderLimits.MAX_REFILLS)

    /** See [Vault.inVaultCancellable]. */
    suspend fun <T> inVaultCancellable(block: suspend () -> T): T = vault.inVaultCancellable(block)

    /** See [Vault.onVaultClosed]. */
    fun onVaultClosed(action: () -> Unit): DisposableHandle = vault.onVaultClosed(action)

    private suspend fun <T> committed(locked: T, block: suspend () -> T): T = database.committed(vault, locked, block = block)

    /**
     * [committed], then, when [changes] says the write changed schedules, stock, archive state or logs, hands the
     * repository to [onChanged] (the reminder publish). That runs as a vault child, so the caller's cancellation does not
     * abandon it, and its failure never fails the write: the next open publishes again.
     */
    private suspend fun <T> announcing(locked: T, changes: (T) -> Boolean, block: suspend () -> T): T {
        val result = committed(locked, block)
        if (changes(result)) publishChange()
        return result
    }

    private suspend fun publishChange(): Boolean = try {
        vault.inVault { onChanged(this) }
        true
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        false
    }

    private fun saved(result: MedicationSaveResult): Boolean = result == MedicationSaveResult.Saved

    private fun deleted(result: DeleteResult): Boolean = result == DeleteResult.Deleted

    private fun logged(result: DoseLogResult): Boolean = result is DoseLogResult.Logged

    /** Limits of [observeSlots] and [observeHistory]. */
    companion object {
        /** Most local days one [observeSlots] call expands. */
        const val MAX_RANGE_DAYS: Long = 400

        /** Most rows one [observeHistory] call returns. */
        const val MAX_HISTORY: Int = 500
    }
}
