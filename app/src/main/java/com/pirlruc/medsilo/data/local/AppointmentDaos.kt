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

/** Written only by the calendar writer. No `@Upsert` and no REPLACE: a state moves by compare-and-set. */
@Dao
interface AppointmentEventDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(row: AppointmentEventEntity)

    @Query("SELECT * FROM appointment_event WHERE appointment_id = :appointmentId")
    suspend fun find(appointmentId: String): AppointmentEventEntity?

    @Query("SELECT * FROM appointment_event WHERE appointment_id = :appointmentId")
    fun observe(appointmentId: String): Flow<AppointmentEventEntity?>

    /** Moves the state from [from] to [to]; 0 when the row is gone or its state is no longer [from]. */
    @Query("UPDATE appointment_event SET state = :to, changed_at = :changedAt WHERE appointment_id = :appointmentId AND state = :from")
    suspend fun transition(appointmentId: String, from: String, to: String, changedAt: Long): Int

    /** Sets the notice mask of a row that is still in [state]; 0 when it is not. */
    @Query(
        "UPDATE appointment_event SET notices = :notices, changed_at = :changedAt WHERE appointment_id = :appointmentId AND state = :state",
    )
    suspend fun setNotices(appointmentId: String, state: String, notices: Int, changedAt: Long): Int
}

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
 * Deletes an appointment: the calendar copy's row first (its foreign key has no cascade), then the appointment, whose
 * link to a record cascades. Everything else keeps its own rows. One transaction.
 */
@Dao
abstract class AppointmentDeletion {
    @Query("DELETE FROM appointment_event WHERE appointment_id = :id")
    abstract suspend fun deleteEvent(id: String): Int

    @Query("DELETE FROM appointment WHERE id = :id")
    abstract suspend fun deleteAppointment(id: String): Int

    @Transaction
    open suspend fun delete(id: String): Boolean {
        deleteEvent(id)
        return deleteAppointment(id) > 0
    }
}
