package com.pirlruc.medsilo.data

import androidx.room.withTransaction
import com.pirlruc.medsilo.data.local.DoseLogDao
import com.pirlruc.medsilo.data.local.DoseLogEntity
import com.pirlruc.medsilo.data.local.MedsiloDatabase
import com.pirlruc.medsilo.domain.medication.DoseLogMerge
import com.pirlruc.medsilo.domain.medication.LogVersion
import com.pirlruc.medsilo.domain.medication.MergeDecision

/**
 * The one writer of `dose_log`, used by in-app logging, the queue drain and as-needed doses. It selects the row of the slot, asks
 * [DoseLogMerge] (last writer by `(loggedAtMs, id)`) and then inserts, updates by the stored row's id, or does
 * nothing. `@Upsert` is not used: it updates by primary key only, so a second outcome with a new id would be lost.
 * Any order and any replay of the same writes ends with the same row.
 */
internal class DoseLogWriter(private val database: MedsiloDatabase, private val dao: DoseLogDao) {
    /** Applies [row] and says what happened. Runs in its own transaction, or joins the caller's. */
    suspend fun merge(row: DoseLogEntity): MergeDecision = database.withTransaction {
        val existing = dao.bySlot(row.medicationId, row.scheduleId, row.schedEpochDay, row.schedMinute)
        val decision = DoseLogMerge.decide(existing?.let { LogVersion(it.loggedAtMs, it.id) }, LogVersion(row.loggedAtMs, row.id))
        when (decision) {
            MergeDecision.INSERT -> dao.insert(row)
            MergeDecision.REPLACE -> replace(checkNotNull(existing).id, row)
            MergeDecision.IGNORE -> Unit
        }
        decision
    }

    /** Inserts one as-needed [row] (no schedule). Each one is its own entry: there is nothing to merge with. */
    suspend fun insertAsNeeded(row: DoseLogEntity) {
        require(row.scheduleId == null) { "an as-needed row has no schedule" }
        dao.insert(row)
    }

    /** Removes the as-needed row [id]; true when one was removed. A scheduled outcome is never removed here. */
    suspend fun deleteAsNeeded(id: String): Boolean = dao.deleteAsNeeded(id) > 0

    private suspend fun replace(existingId: String, row: DoseLogEntity) {
        dao.replace(existingId, row.id, row.outcome, row.loggedAtMs, row.source, row.unitsText, row.schedUtcMs, row.zoneId)
    }
}
