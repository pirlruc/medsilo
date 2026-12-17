package com.pirlruc.medsilo.ui.medication

import com.pirlruc.medsilo.data.AsNeededEntry
import com.pirlruc.medsilo.data.AsNeededResult
import com.pirlruc.medsilo.data.DeleteResult
import com.pirlruc.medsilo.data.DoseHistoryEntry
import com.pirlruc.medsilo.data.DoseLogResult
import com.pirlruc.medsilo.data.MedicationSaveResult
import com.pirlruc.medsilo.data.SlotEntry
import com.pirlruc.medsilo.domain.medication.AsNeededDose
import com.pirlruc.medsilo.domain.medication.DoseLog
import com.pirlruc.medsilo.domain.medication.DoseOutcome
import com.pirlruc.medsilo.domain.medication.DoseSchedule
import com.pirlruc.medsilo.domain.medication.DoseSlot
import com.pirlruc.medsilo.domain.medication.Medication
import com.pirlruc.medsilo.domain.medication.MergeDecision
import com.pirlruc.medsilo.domain.medication.RefillEstimate
import com.pirlruc.medsilo.domain.medication.RefillMath
import com.pirlruc.medsilo.domain.medication.ScheduleExpander
import com.pirlruc.medsilo.domain.medication.StockEvent
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map

/** One `logAsNeeded` call as the fake saw it. */
internal data class AsNeededCall(val medicationId: String, val takenAtMs: Long, val units: BigDecimal?, val zone: ZoneId)

/**
 * In-memory [MedicationData] with switches for every outcome the screens handle. Slots and refill estimates come from
 * the real `:domain` expander and refill maths. Synthetic data only.
 */
internal class FakeMedicationData(private val now: () -> Instant = { MedSamples.NOW }) : MedicationData {
    val medications = MutableStateFlow<List<Medication>>(emptyList())
    val schedules = MutableStateFlow<List<DoseSchedule>>(emptyList())
    val stock = MutableStateFlow<List<StockEvent>>(emptyList())
    val logs = MutableStateFlow<List<DoseHistoryEntry>>(emptyList())
    val logCalls = mutableListOf<Pair<DoseSlot, DoseOutcome>>()
    val ended = mutableListOf<Pair<String, Long>>()
    val deleted = mutableListOf<String>()
    val asNeededCalls = mutableListOf<AsNeededCall>()
    val removed = mutableListOf<String>()

    /** Forced results; null runs the in-memory behaviour. */
    var saveResult: MedicationSaveResult? = null
    var deleteResult: DeleteResult? = null
    var logResult: DoseLogResult? = null
    var asNeededResult: AsNeededResult? = null
    var removeResult: DeleteResult? = null
    var failRead: Throwable? = null
    var failWrite: Throwable? = null

    /**
     * Held by every medicine read until completed, so a test can let other reads answer first (as a cold database
     * open does on a device, where the queries finish in any order).
     */
    var medicationsGate: CompletableDeferred<Unit>? = null

    /** Held by a write until completed, so a test can lock the vault while one is in flight. */
    var gate: CompletableDeferred<Unit>? = null
    private val vaultWatchers = mutableListOf<() -> Unit>()

    /** Watchers not yet fired or disposed. */
    val watchers: Int get() = vaultWatchers.size

    /** What a lock does to the real repository: every pending `onVaultClosed` action runs, once. */
    fun closeVault() {
        val pending = vaultWatchers.toList()
        vaultWatchers.clear()
        pending.forEach { it() }
    }

    private fun <T> guardedFlow(source: Flow<T>): Flow<T> = flow {
        failRead?.let { throw it }
        source.collect { emit(it) }
    }

    override fun observeMedications(): Flow<List<Medication>> = guardedFlow(
        flow {
            medicationsGate?.await()
            medications.collect { emit(it) }
        },
    )

    override fun observeSchedules(medicationId: String): Flow<List<DoseSchedule>> = guardedFlow(schedules.map { list -> list.filter { it.medicationId == medicationId } })

    override fun observeStock(medicationId: String): Flow<List<StockEvent>> = guardedFlow(stock.map { list -> list.filter { it.medicationId == medicationId }.sortedBy { it.atMs } })

    override fun observeSlots(day: Long, zone: ZoneId): Flow<List<SlotEntry>> = guardedFlow(
        combine(medications, schedules, logs) { meds, plans, rows ->
            val active = meds.filter { !it.archived && !it.asNeeded }.associateBy { it.id }
            val outcomes = rows.filterIsInstance<DoseHistoryEntry.Planned>().associate { it.log.slot to it.log.outcome }
            plans.flatMap { plan ->
                val med = active[plan.medicationId] ?: return@flatMap emptyList()
                ScheduleExpander.slotsOn(plan.rule(), day).map { slot ->
                    SlotEntry(slot, med.id, med.label, med.doseUnitsText, plan.doseUnits, ScheduleExpander.resolve(slot, zone), outcomes[slot])
                }
            }.sortedWith(compareBy({ it.instantMs }, { it.label }))
        },
    )

    override fun observeRefill(medicationId: String, zone: ZoneId): Flow<RefillEstimate?> = guardedFlow(
        combine(medications, schedules, stock) { meds, plans, events ->
            meds.firstOrNull { it.id == medicationId }?.let { RefillMath.estimate(it, plans, events, now().toEpochMilli(), zone) }
        },
    )

    override fun observeHistory(medicationId: String): Flow<List<DoseHistoryEntry>> = guardedFlow(
        logs.map { rows ->
            rows.filter { medicationOf(it) == medicationId }.sortedWith(compareByDescending<DoseHistoryEntry> { dayOf(it) }.thenByDescending { minuteOf(it) })
        },
    )

    override fun observeAsNeededDay(day: Long): Flow<List<AsNeededEntry>> = guardedFlow(
        combine(medications, logs) { meds, rows ->
            val doses = rows.filterIsInstance<DoseHistoryEntry.AsNeeded>().map { it.dose }.filter { it.localDay() == day }
            meds.filter { it.asNeeded && !it.archived }.map { med ->
                AsNeededEntry(med.id, med.label, med.doseUnitsText, doses.filter { it.medicationId == med.id }.sortedByDescending { it.takenAtMs })
            }
        },
    )

    private fun medicationOf(entry: DoseHistoryEntry) = when (entry) {
        is DoseHistoryEntry.Planned -> entry.log.medicationId
        is DoseHistoryEntry.AsNeeded -> entry.dose.medicationId
    }

    private fun dayOf(entry: DoseHistoryEntry) = when (entry) {
        is DoseHistoryEntry.Planned -> entry.log.slot.epochDay
        is DoseHistoryEntry.AsNeeded -> entry.dose.localDay()
    }

    private fun minuteOf(entry: DoseHistoryEntry) = when (entry) {
        is DoseHistoryEntry.Planned -> entry.log.slot.minute
        is DoseHistoryEntry.AsNeeded -> entry.dose.localMinute()
    }

    private suspend fun write() {
        gate?.await()
        failWrite?.let { throw it }
    }

    override suspend fun saveMedication(medication: Medication): MedicationSaveResult {
        write()
        saveResult?.let { return it }
        medications.value = (medications.value.filterNot { it.id == medication.id } + medication).sortedWith(compareBy({ it.archived }, { it.label }))
        return MedicationSaveResult.Saved
    }

    override suspend fun saveSchedule(schedule: DoseSchedule): MedicationSaveResult {
        write()
        saveResult?.let { return it }
        val index = schedules.value.indexOfFirst { it.id == schedule.id }
        schedules.value = if (index < 0) schedules.value + schedule else schedules.value.toMutableList().also { it[index] = schedule }
        return MedicationSaveResult.Saved
    }

    override suspend fun endSchedule(id: String, endDay: Long): MedicationSaveResult {
        write()
        ended += id to endDay
        saveResult?.let { return it }
        schedules.value = schedules.value.map { if (it.id == id) it.copy(endDay = endDay) else it }
        return MedicationSaveResult.Saved
    }

    override suspend fun saveStockEvent(event: StockEvent): MedicationSaveResult {
        write()
        saveResult?.let { return it }
        stock.value = stock.value + event
        return MedicationSaveResult.Saved
    }

    override suspend fun deleteMedication(id: String): DeleteResult {
        write()
        deleted += id
        deleteResult?.let { return it }
        medications.value = medications.value.filterNot { it.id == id }
        return DeleteResult.Deleted
    }

    override suspend fun logDose(slot: DoseSlot, outcome: DoseOutcome, zone: ZoneId): DoseLogResult {
        write()
        logCalls += slot to outcome
        logResult?.let { return it }
        val plan = schedules.value.first { it.id == slot.scheduleId }
        val id = "00000000-0000-4000-8000-%012x".format(0xd00 + logCalls.size)
        val log = DoseLog(id, plan.medicationId, slot, outcome, now().toEpochMilli(), zone.id, ScheduleExpander.resolve(slot, zone))
        logs.value = logs.value.filterNot { it is DoseHistoryEntry.Planned && it.log.slot == slot } + DoseHistoryEntry.Planned(log, fromReminder = false)
        return DoseLogResult.Logged(MergeDecision.INSERT)
    }

    override suspend fun logAsNeeded(medicationId: String, takenAtMs: Long, units: BigDecimal?, zone: ZoneId): AsNeededResult {
        write()
        asNeededCalls += AsNeededCall(medicationId, takenAtMs, units, zone)
        asNeededResult?.let { return it }
        val id = "00000000-0000-4000-8000-%012x".format(0xe00 + asNeededCalls.size)
        logs.value = logs.value + DoseHistoryEntry.AsNeeded(AsNeededDose(id, medicationId, takenAtMs, zone.id, units, now().toEpochMilli()))
        return AsNeededResult.Logged(id)
    }

    override suspend fun removeAsNeeded(id: String): DeleteResult {
        write()
        removed += id
        removeResult?.let { return it }
        logs.value = logs.value.filterNot { it is DoseHistoryEntry.AsNeeded && it.id == id }
        return DeleteResult.Deleted
    }

    override fun onVaultClosed(action: () -> Unit): DisposableHandle {
        var done = false
        val once = {
            if (!done) {
                done = true
                action()
            }
        }
        vaultWatchers += once
        return DisposableHandle {
            vaultWatchers.remove(once)
            once()
        }
    }
}
