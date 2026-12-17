package com.pirlruc.medsilo.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

private const val BY_START = " ORDER BY a.starts_at_ms, a.id"

/**
 * No `@Upsert` and no REPLACE on `appointment`: `ics_uid` has a unique index that is not the key, so an upsert of a
 * new id that hit it would update zero rows and be lost without an error. [saveIfRevision] inserts a new row with
 * ABORT (a duplicate throws) and updates an existing one. Nothing here deletes; `AppointmentDeletion` does.
 */
@Dao
abstract class AppointmentDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    abstract suspend fun insert(row: AppointmentEntity)

    @Update
    abstract suspend fun update(row: AppointmentEntity): Int

    @Query("SELECT * FROM appointment WHERE id = :id")
    abstract suspend fun find(id: String): AppointmentEntity?

    @Query("SELECT * FROM appointment a WHERE a.id = :id")
    abstract fun observe(id: String): Flow<AppointmentEntity?>

    /** Every appointment, by the sort hint. The caller buckets them by their resolved instants. */
    @Query("SELECT a.* FROM appointment a$BY_START")
    abstract fun observeAll(): Flow<List<AppointmentEntity>>

    @Query(
        "SELECT a.* FROM appointment a WHERE a.rowid IN (SELECT rowid FROM appointment_fts WHERE appointment_fts MATCH :match)$BY_START",
    )
    abstract fun observeMatching(match: String): Flow<List<AppointmentEntity>>

    /**
     * Writes [row] if the stored revision is [expected]: [expected] null inserts a new row (it must not exist), a number
     * updates the row whose revision is that number. False when the stored revision differs or the row is gone.
     * A duplicate `ics_uid` or id on insert throws.
     */
    @Transaction
    open suspend fun saveIfRevision(row: AppointmentEntity, expected: Int?): Boolean {
        if (expected == null) {
            insert(row)
            return true
        }
        val stored = find(row.id) ?: return false
        if (stored.revision != expected) return false
        return update(row) > 0
    }
}

/**
 * Written only by the calendar writer. No `@Upsert` and no REPLACE: a row is inserted once (a duplicate throws), and every
 * later change is a compare-and-set on the state the writer last saw.
 */
@Dao
abstract class AppointmentEventDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    abstract suspend fun insert(row: AppointmentEventEntity)

    @Update
    abstract suspend fun update(row: AppointmentEventEntity): Int

    @Query("SELECT * FROM appointment_event WHERE appointment_id = :appointmentId")
    abstract suspend fun find(appointmentId: String): AppointmentEventEntity?

    @Query("SELECT * FROM appointment_event WHERE appointment_id = :appointmentId")
    abstract fun observe(appointmentId: String): Flow<AppointmentEventEntity?>

    /** Every link of this person, for the list's badges and the reconcile when the list opens. */
    @Query("SELECT * FROM appointment_event")
    abstract fun observeAll(): Flow<List<AppointmentEventEntity>>

    /** Moves the state from [from] to [to]; 0 when the row is gone or its state is no longer [from]. */
    @Query("UPDATE appointment_event SET state = :to, changed_at = :changedAt WHERE appointment_id = :appointmentId AND state = :from")
    abstract suspend fun transition(appointmentId: String, from: String, to: String, changedAt: Long): Int

    /** Sets the notice mask of a row that is still in [state]; 0 when it is not. */
    @Query(
        "UPDATE appointment_event SET notices = :notices, changed_at = :changedAt WHERE appointment_id = :appointmentId AND state = :state",
    )
    abstract suspend fun setNotices(appointmentId: String, state: String, notices: Int, changedAt: Long): Int

    /** Sets the bits in [set] and clears the bits in [clear] of a row that is still in [state]; no other bit changes. */
    @Query(
        "UPDATE appointment_event SET notices = (notices | :set) & ~:clear WHERE appointment_id = :appointmentId AND state = :state",
    )
    abstract suspend fun changeNotices(appointmentId: String, state: String, set: Int, clear: Int): Int

    /** Moves the state from [from] to [to] and sets `delete_tries`; 0 when the row is gone or not in [from]. */
    @Query(
        "UPDATE appointment_event SET state = :to, delete_tries = :tries, changed_at = :changedAt " +
            "WHERE appointment_id = :appointmentId AND state = :from",
    )
    abstract suspend fun beginDelete(appointmentId: String, from: String, to: String, tries: Int, changedAt: Long): Int

    /** Counts one more delete: only while the row is `PENDING_DELETE` with exactly [expected] tries. */
    @Query(
        "UPDATE appointment_event SET delete_tries = :expected + 1, changed_at = :changedAt " +
            "WHERE appointment_id = :appointmentId AND state = 'PENDING_DELETE' AND delete_tries = :expected",
    )
    abstract suspend fun commitTry(appointmentId: String, expected: Int, changedAt: Long): Int

    /** Records the provider's sync id when it differs from the stored one; any state. */
    @Query(
        "UPDATE appointment_event SET sync_id = :syncId WHERE appointment_id = :appointmentId AND (sync_id IS NULL OR sync_id != :syncId)",
    )
    abstract suspend fun recordSyncId(appointmentId: String, syncId: String): Int

    /** `PENDING_DELETE` to `STILL_IN_CALENDAR`, with [CHANGED_FLAG] set when [changed]; false when the row moved on. */
    @Transaction
    open suspend fun stick(appointmentId: String, changed: Boolean, changedAt: Long): Boolean {
        val moved = transition(appointmentId, "PENDING_DELETE", "STILL_IN_CALENDAR", changedAt) > 0
        if (moved && changed) changeNotices(appointmentId, "STILL_IN_CALENDAR", set = CHANGED_FLAG, clear = 0)
        return moved
    }

    /** Deletes the row when it is still in [state]; 0 when it is not. The appointment is not touched. */
    @Query("DELETE FROM appointment_event WHERE appointment_id = :appointmentId AND state = :state")
    abstract suspend fun deleteIf(appointmentId: String, state: String): Int

    /** Replaces the row only while its stored state is [expected]; false when the row is gone or has moved on. */
    @Transaction
    open suspend fun replaceIf(expected: String, row: AppointmentEventEntity): Boolean {
        val stored = find(row.appointmentId) ?: return false
        if (stored.state != expected) return false
        return update(row) > 0
    }
}

/** The bit of `notices` that says the event differs in the calendar (`Notices.CHANGED_IN_CALENDAR`). */
private const val CHANGED_FLAG = 1

@Dao
interface AppointmentRecordDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(row: AppointmentRecordEntity)

    @Query("SELECT record_id FROM appointment_record WHERE appointment_id = :appointmentId")
    fun observeRecordOf(appointmentId: String): Flow<String?>

    @Query("SELECT appointment_id FROM appointment_record WHERE record_id = :recordId")
    fun observeAppointmentOf(recordId: String): Flow<String?>

    /** The ids of every appointment that has a record. */
    @Query("SELECT appointment_id FROM appointment_record")
    fun observeLinkedAppointments(): Flow<List<String>>

    @Query("SELECT COUNT(*) FROM appointment_record WHERE appointment_id = :appointmentId OR record_id = :recordId")
    suspend fun countFor(appointmentId: String, recordId: String): Int
}

/** One row, id 1. `@Upsert` is safe: the primary key is the only conflict target. */
@Dao
interface CalendarSettingDao {
    @Upsert
    suspend fun upsert(row: CalendarSettingEntity)

    @Query("SELECT * FROM calendar_setting WHERE id = 1")
    suspend fun get(): CalendarSettingEntity?

    @Query("SELECT * FROM calendar_setting WHERE id = 1")
    fun observe(): Flow<CalendarSettingEntity?>
}

/**
 * Written only by the calendar writer. Events whose appointment was deleted before their removal was confirmed.
 * Compare-and-set like [AppointmentEventDao].
 */
@Dao
abstract class CalendarLeftoverDao {
    @Query("SELECT * FROM calendar_leftover ORDER BY changed_at, event_uid")
    abstract suspend fun all(): List<CalendarLeftoverEntity>

    @Query("SELECT * FROM calendar_leftover ORDER BY changed_at, event_uid")
    abstract fun observeAll(): Flow<List<CalendarLeftoverEntity>>

    @Query("SELECT * FROM calendar_leftover WHERE event_uid = :eventUid")
    abstract suspend fun find(eventUid: String): CalendarLeftoverEntity?

    @Query(
        "UPDATE calendar_leftover SET state = :to, delete_tries = :tries, changed_at = :changedAt WHERE event_uid = :eventUid AND state = :from",
    )
    abstract suspend fun move(eventUid: String, from: String, to: String, tries: Int, changedAt: Long): Int

    @Query(
        "UPDATE calendar_leftover SET delete_tries = :expected + 1, changed_at = :changedAt " +
            "WHERE event_uid = :eventUid AND state = 'PENDING_DELETE' AND delete_tries = :expected",
    )
    abstract suspend fun commitTry(eventUid: String, expected: Int, changedAt: Long): Int

    @Query("UPDATE calendar_leftover SET sync_id = :syncId WHERE event_uid = :eventUid AND (sync_id IS NULL OR sync_id != :syncId)")
    abstract suspend fun recordSyncId(eventUid: String, syncId: String): Int

    /** Deletes the row when it is still in [state]. */
    @Query("DELETE FROM calendar_leftover WHERE event_uid = :eventUid AND state = :state")
    abstract suspend fun deleteIf(eventUid: String, state: String): Int
}

/**
 * Deletes an appointment: the calendar copy's row first (its foreign key has no cascade), then the appointment, whose
 * link to a record cascades. Everything else keeps its own rows. One transaction. [deleteKeeping] first moves the event's
 * identity to `calendar_leftover`, so a removal that is not confirmed is still tracked.
 */
@Dao
abstract class AppointmentDeletion {
    @Query("DELETE FROM appointment_event WHERE appointment_id = :id")
    abstract suspend fun deleteEvent(id: String): Int

    @Query("DELETE FROM appointment WHERE id = :id")
    abstract suspend fun deleteAppointment(id: String): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    abstract suspend fun insertLeftover(row: CalendarLeftoverEntity)

    /** [delete] after inserting [leftover], in one transaction. */
    @Transaction
    open suspend fun deleteKeeping(id: String, leftover: CalendarLeftoverEntity): Boolean {
        insertLeftover(leftover)
        return delete(id)
    }

    @Transaction
    open suspend fun delete(id: String): Boolean {
        deleteEvent(id)
        return deleteAppointment(id) > 0
    }
}
