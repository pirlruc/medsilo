package com.pirlruc.medsilo.ui.medication

import com.pirlruc.medsilo.data.AsNeededEntry
import com.pirlruc.medsilo.data.AsNeededResult
import com.pirlruc.medsilo.data.DeleteResult
import com.pirlruc.medsilo.data.DoseHistoryEntry
import com.pirlruc.medsilo.data.DoseLogResult
import com.pirlruc.medsilo.data.MedicationRepository
import com.pirlruc.medsilo.data.MedicationSaveResult
import com.pirlruc.medsilo.data.SlotEntry
import com.pirlruc.medsilo.domain.medication.DoseOutcome
import com.pirlruc.medsilo.domain.medication.DoseSchedule
import com.pirlruc.medsilo.domain.medication.DoseSlot
import com.pirlruc.medsilo.domain.medication.Medication
import com.pirlruc.medsilo.domain.medication.RefillEstimate
import com.pirlruc.medsilo.domain.medication.StockEvent
import java.math.BigDecimal
import java.time.ZoneId
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.flow.Flow

/**
 * What the medication screens read and write. [RepositoryMedication] is the production one; tests pass fakes. A view
 * model keeps the instance of its own session and never resolves another at save time.
 */
interface MedicationData {
    /** Active medicines first, then archived ones, by label. */
    fun observeMedications(): Flow<List<Medication>>

    fun observeSchedules(medicationId: String): Flow<List<DoseSchedule>>

    /** Stock events of one medicine, oldest first. */
    fun observeStock(medicationId: String): Flow<List<StockEvent>>

    /** The planned doses of local day [day] in [zone], with what was recorded for each. */
    fun observeSlots(day: Long, zone: ZoneId): Flow<List<SlotEntry>>

    /** The refill estimate of one medicine; null while it does not exist. */
    fun observeRefill(medicationId: String, zone: ZoneId): Flow<RefillEstimate?>

    /** Recorded outcomes of one medicine, newest planned dose first. */
    fun observeHistory(medicationId: String): Flow<List<DoseHistoryEntry>>

    /** Active as-needed medicines with the doses logged on local day [day], newest first. */
    fun observeAsNeededDay(day: Long): Flow<List<AsNeededEntry>>

    suspend fun saveMedication(medication: Medication): MedicationSaveResult

    suspend fun saveSchedule(schedule: DoseSchedule): MedicationSaveResult

    /** Ends a schedule on [endDay] (inclusive); there is no hard delete of a schedule. */
    suspend fun endSchedule(id: String, endDay: Long): MedicationSaveResult

    suspend fun saveStockEvent(event: StockEvent): MedicationSaveResult

    /** Deletes a medicine with its schedules, dose log and stock events. */
    suspend fun deleteMedication(id: String): DeleteResult

    /** Records [outcome] for [slot]; a later call for the same slot replaces it (last writer wins). */
    suspend fun logDose(slot: DoseSlot, outcome: DoseOutcome, zone: ZoneId): DoseLogResult

    /** Records a dose of an as-needed medicine; it changes no stock and no reminder. */
    suspend fun logAsNeeded(medicationId: String, takenAtMs: Long, units: BigDecimal?, zone: ZoneId): AsNeededResult

    /** Removes one as-needed dose; a planned dose's outcome is never removed. */
    suspend fun removeAsNeeded(id: String): DeleteResult

    /** Runs [action] once, off the main thread, when the vault closes or the handle is disposed. It must not block. */
    fun onVaultClosed(action: () -> Unit): DisposableHandle
}

/** Forwards every call to one person's [MedicationRepository]. */
class RepositoryMedication(private val repository: MedicationRepository) : MedicationData {
    override fun observeMedications(): Flow<List<Medication>> = repository.observeMedications()

    override fun observeSchedules(medicationId: String): Flow<List<DoseSchedule>> = repository.observeSchedules(medicationId)

    override fun observeStock(medicationId: String): Flow<List<StockEvent>> = repository.observeStock(medicationId)

    override fun observeSlots(day: Long, zone: ZoneId): Flow<List<SlotEntry>> = repository.observeSlots(day, day, zone)

    override fun observeRefill(medicationId: String, zone: ZoneId): Flow<RefillEstimate?> = repository.observeRefill(medicationId, zone)

    override fun observeHistory(medicationId: String): Flow<List<DoseHistoryEntry>> = repository.observeHistory(medicationId)

    override fun observeAsNeededDay(day: Long): Flow<List<AsNeededEntry>> = repository.observeAsNeededDay(day)

    override suspend fun saveMedication(medication: Medication): MedicationSaveResult = repository.saveMedication(medication)

    override suspend fun saveSchedule(schedule: DoseSchedule): MedicationSaveResult = repository.saveSchedule(schedule)

    override suspend fun endSchedule(id: String, endDay: Long): MedicationSaveResult = repository.endSchedule(id, endDay)

    override suspend fun saveStockEvent(event: StockEvent): MedicationSaveResult = repository.saveStockEvent(event)

    override suspend fun deleteMedication(id: String): DeleteResult = repository.deleteMedication(id)

    override suspend fun logDose(slot: DoseSlot, outcome: DoseOutcome, zone: ZoneId): DoseLogResult =
        repository.logDose(slot, outcome, zone)

    override suspend fun logAsNeeded(medicationId: String, takenAtMs: Long, units: BigDecimal?, zone: ZoneId): AsNeededResult =
        repository.logAsNeeded(medicationId, takenAtMs, units, zone)

    override suspend fun removeAsNeeded(id: String): DeleteResult = repository.removeAsNeeded(id)

    override fun onVaultClosed(action: () -> Unit): DisposableHandle = repository.onVaultClosed(action)
}
