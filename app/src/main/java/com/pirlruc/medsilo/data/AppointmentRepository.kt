package com.pirlruc.medsilo.data

import com.pirlruc.medsilo.data.local.AppointmentEntity
import com.pirlruc.medsilo.data.local.AppointmentMapper
import com.pirlruc.medsilo.data.local.MedsiloDatabase
import com.pirlruc.medsilo.domain.appointment.Appointment
import com.pirlruc.medsilo.domain.appointment.AppointmentBuckets
import com.pirlruc.medsilo.domain.appointment.AppointmentDraft
import com.pirlruc.medsilo.domain.appointment.AppointmentIssue
import com.pirlruc.medsilo.domain.appointment.AppointmentStatus
import com.pirlruc.medsilo.domain.appointment.AppointmentTimes
import com.pirlruc.medsilo.domain.appointment.AppointmentValidator
import com.pirlruc.medsilo.domain.record.FtsQuery
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Outcome of an appointment write. */
sealed interface AppointmentSaveResult {
    /** Written; [revision] is the stored revision the next save must name. */
    data class Saved(val id: String, val revision: Int) : AppointmentSaveResult

    /** The draft broke at least one rule; nothing was written. */
    data class Invalid(val issues: Set<AppointmentIssue>) : AppointmentSaveResult

    /** The appointment does not exist (it was deleted meanwhile) or its row is one this build cannot read. */
    data object NotFound : AppointmentSaveResult

    /** The stored revision is not the one the caller loaded: it changed elsewhere. Nothing was written. */
    data object Changed : AppointmentSaveResult

    /** A lock, eviction or person switch ended the write; nothing was written. */
    data object Locked : AppointmentSaveResult
}

/**
 * Appointments of the person whose database is open. Writes are vault children like the other repositories': a lock or
 * person switch ends them as [AppointmentSaveResult.Locked] with nothing written. A caller holds the repository of
 * its own session. Reads are cold flows that query again on every change.
 *
 * `starts_at_ms` only orders the rows. Which bucket an appointment is in is decided from its wall time at read time,
 * so a rules change in a zone never leaves one in the wrong bucket. Nothing here touches `appointment_event`.
 */
class AppointmentRepository internal constructor(
    private val database: MedsiloDatabase,
    private val vault: Vault,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    private val appointments = database.appointmentDao()
    private val links = database.appointmentRecordDao()
    private val deletion = database.appointmentDeletion()

    /** Every appointment that matches [text] (all when it has no searchable word), by start. Rows this build cannot read are left out. */
    fun observeList(text: String = ""): Flow<List<Appointment>> {
        val match = FtsQuery.build(text)
        val rows = if (match == null) appointments.observeAll() else appointments.observeMatching(match)
        return rows.map { list -> list.mapNotNull(AppointmentMapper::toDomain) }
    }

    /** [observeList] split into upcoming and past at the moment of each emission, in [deviceZone]. */
    fun observeBuckets(text: String = "", deviceZone: ZoneId = ZoneId.systemDefault()): Flow<AppointmentBuckets> =
        observeList(text).map { AppointmentBuckets.split(it, Instant.ofEpochMilli(nowMs()), deviceZone) }

    /** One appointment, or null while it does not exist (also after it is deleted). */
    fun observe(id: String): Flow<Appointment?> = appointments.observe(id).map { it?.let(AppointmentMapper::toDomain) }

    /** The id of the record made from [appointmentId], or null. */
    fun observeRecordOf(appointmentId: String): Flow<String?> = links.observeRecordOf(appointmentId)

    /** The id of the appointment [recordId] was made from, or null. */
    fun observeAppointmentOf(recordId: String): Flow<String?> = links.observeAppointmentOf(recordId)

    /** The ids of the appointments that have a visit record. */
    fun observeLinkedIds(): Flow<Set<String>> = links.observeLinkedAppointments().map { it.toSet() }

    /** See [Vault.onVaultClosed]. */
    fun onVaultClosed(action: () -> Unit): DisposableHandle = vault.onVaultClosed(action)

    /**
     * Creates an appointment at revision 1. A time inside a spring-forward gap is stored as the shifted wall time, so the
     * list and a calendar agree.
     */
    suspend fun create(draft: AppointmentDraft): AppointmentSaveResult {
        val clean = AppointmentValidator.clean(draft)
        val issues = AppointmentValidator.check(clean)
        if (issues.isNotEmpty()) return AppointmentSaveResult.Invalid(issues)
        val now = nowMs()
        val row = rowOf(newId(), newId(), AppointmentStatus.PLANNED, clean, FIRST_REVISION, now, now)
        return database.committed(vault, AppointmentSaveResult.Locked) {
            appointments.saveIfRevision(row, null)
            AppointmentSaveResult.Saved(row.id, row.revision)
        }
    }

    /**
     * Edits [id], which the caller loaded at [expectedRevision]. The `.ics` UID, the status and the creation time are
     * kept. [AppointmentSaveResult.Changed] means someone saved first and nothing was written.
     */
    suspend fun update(id: String, expectedRevision: Int, draft: AppointmentDraft): AppointmentSaveResult {
        val clean = AppointmentValidator.clean(draft)
        val issues = AppointmentValidator.check(clean)
        if (issues.isNotEmpty()) return AppointmentSaveResult.Invalid(issues)
        return rewrite(id, expectedRevision) { stored, status ->
            rowOf(id, stored.icsUid, status, clean, expectedRevision + 1, stored.createdAt, nowMs())
        }
    }

    /** Marks [id] cancelled and raises its revision. The row stays. */
    suspend fun cancel(id: String, expectedRevision: Int): AppointmentSaveResult = rewrite(id, expectedRevision) { stored, _ ->
        stored.copy(status = AppointmentStatus.CANCELLED.code, revision = expectedRevision + 1, updatedAt = nowMs())
    }

    /**
     * Deletes [id] and, through the cascade, its link to a record; the record stays. False when there was no such
     * appointment. It deletes a calendar copy's row first. Once the calendar writer exists, the screens go through it so
     * the event is removed too.
     */
    suspend fun delete(id: String): Boolean = database.committed(vault, false, transaction = false) { deletion.delete(id) }

    private suspend fun rewrite(
        id: String,
        expectedRevision: Int,
        build: (AppointmentEntity, AppointmentStatus) -> AppointmentEntity,
    ): AppointmentSaveResult = database.committed(vault, AppointmentSaveResult.Locked) {
        val stored = appointments.find(id)
        val status = stored?.let { AppointmentStatus.fromCode(it.status) }
        if (stored == null || status == null) {
            AppointmentSaveResult.NotFound
        } else {
            val row = build(stored, status)
            if (appointments.saveIfRevision(row, expectedRevision)) {
                AppointmentSaveResult.Saved(row.id, row.revision)
            } else {
                AppointmentSaveResult.Changed
            }
        }
    }

    private fun rowOf(
        id: String,
        icsUid: String,
        status: AppointmentStatus,
        draft: AppointmentDraft,
        revision: Int,
        createdAt: Long,
        updatedAt: Long,
    ): AppointmentEntity = AppointmentMapper.toEntity(
        Appointment(
            id = id,
            icsUid = icsUid,
            time = AppointmentTimes.resolve(draft.time).wall,
            reason = draft.reason,
            provider = draft.provider,
            place = draft.place,
            prepNotes = draft.prepNotes,
            status = status,
            share = draft.share,
            reminder = draft.reminder,
            revision = revision,
            createdAt = createdAt,
            updatedAt = updatedAt,
        ),
    )

    private companion object {
        const val FIRST_REVISION = 1
    }
}
