package com.pirlruc.medsilo.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Fts4
import androidx.room.FtsOptions
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One appointment of the person whose database this is. The wall time is stored as typed (after a gap, as shifted);
 * the instant is worked out at read time. [startsAtMs] and [endsAtMs] are index and sort hints only: a change in a
 * zone's rules can make them stale, and nothing decides "upcoming" or "past" from them.
 */
@Entity(
    tableName = "appointment",
    indices = [Index("starts_at_ms"), Index(value = ["ics_uid"], unique = true)],
)
data class AppointmentEntity(
    @PrimaryKey val id: String,
    /** The `.ics` UID only; never written to a calendar. Unique, but it is not the key. */
    @ColumnInfo(name = "ics_uid") val icsUid: String,
    @ColumnInfo(name = "start_epoch_day") val startEpochDay: Long,
    /** Wall minute of the day; null means all day. */
    @ColumnInfo(name = "start_minute") val startMinute: Int?,
    /** Null if and only if all day. */
    @ColumnInfo(name = "duration_minutes") val durationMinutes: Int?,
    @ColumnInfo(name = "zone_id") val zoneId: String,
    @ColumnInfo(name = "starts_at_ms") val startsAtMs: Long,
    @ColumnInfo(name = "ends_at_ms") val endsAtMs: Long,
    val reason: String?,
    val provider: String?,
    val place: String?,
    @ColumnInfo(name = "prep_notes") val prepNotes: String?,
    /** `PLANNED` or `CANCELLED`. */
    val status: String,
    /** 1 reason, 2 provider, 4 place, 8 notes. */
    @ColumnInfo(name = "share_mask") val shareMask: Int,
    @ColumnInfo(name = "own_title") val ownTitle: String?,
    @ColumnInfo(name = "reminder_minutes") val reminderMinutes: Int?,
    /** Optimistic concurrency: a save names the revision it loaded. */
    val revision: Int,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/** Full-text index over an appointment's text. External content: Room keeps it in step with `appointment`. */
@Fts4(
    contentEntity = AppointmentEntity::class,
    tokenizer = FtsOptions.TOKENIZER_UNICODE61,
    tokenizerArgs = ["remove_diacritics=1"],
)
@Entity(tableName = "appointment_fts")
data class AppointmentFtsEntity(
    val reason: String?,
    val provider: String?,
    val place: String?,
    @ColumnInfo(name = "prep_notes") val prepNotes: String?,
)

/**
 * This device's calendar copy of one appointment. Written only by the calendar writer; ids are per device. The foreign
 * key has no cascade, so the child row is deleted first.
 */
@Entity(
    tableName = "appointment_event",
    foreignKeys = [
        ForeignKey(entity = AppointmentEntity::class, parentColumns = ["id"], childColumns = ["appointment_id"]),
    ],
)
data class AppointmentEventEntity(
    @PrimaryKey @ColumnInfo(name = "appointment_id") val appointmentId: String,
    /** `HANDED_OFF`, `PENDING_INSERT`, `LINKED`, `PENDING_DELETE` or `GONE`. */
    val state: String,
    /** Random per add, written to the calendar as `UID_2445`, never exported. */
    @ColumnInfo(name = "event_uid") val eventUid: String?,
    /** Earlier event UIDs of this appointment, comma-separated, at most 8. */
    @ColumnInfo(name = "retired_event_uids") val retiredEventUids: String?,
    @ColumnInfo(name = "calendar_id") val calendarId: Long?,
    /** SHA-256 of `account_type | account_name | owner_account | NAME` of the calendar this event lives in. */
    @ColumnInfo(name = "calendar_fingerprint") val calendarFingerprint: String?,
    @ColumnInfo(name = "event_id") val eventId: Long?,
    /** The provider's `_sync_id`, once seen on our own row. */
    @ColumnInfo(name = "sync_id") val syncId: String?,
    @ColumnInfo(name = "written_revision") val writtenRevision: Int?,
    @ColumnInfo(name = "written_start_ms") val writtenStartMs: Long?,
    @ColumnInfo(name = "written_end_ms") val writtenEndMs: Long?,
    @ColumnInfo(name = "written_all_day") val writtenAllDay: Boolean?,
    /** The event's `eventTimezone`: the intended value at `PENDING_INSERT`, the read-back value once linked. */
    @ColumnInfo(name = "written_timezone") val writtenTimezone: String?,
    @ColumnInfo(name = "written_text_hash") val writtenTextHash: String?,
    @ColumnInfo(name = "consented_text_hash") val consentedTextHash: String?,
    /** Bit mask: 1 changed in calendar, 2 zone rules changed, 4 extra copy, 8 access off. Clearing one keeps the others. */
    @ColumnInfo(defaultValue = "0") val notices: Int = 0,
    @ColumnInfo(name = "changed_at") val changedAt: Long,
    /** Deletes issued in the current removal round (at most `CalendarPlan.MAX_TRIES`). */
    @ColumnInfo(name = "delete_tries", defaultValue = "0") val deleteTries: Int = 0,
)

/**
 * The identity of an event whose appointment was deleted before the removal was confirmed. Reconcile keeps probing it.
 * It holds no appointment id and no text, only the hash. [state] is `PENDING_DELETE` or `STILL_IN_CALENDAR`.
 */
@Entity(tableName = "calendar_leftover")
data class CalendarLeftoverEntity(
    @PrimaryKey @ColumnInfo(name = "event_uid") val eventUid: String,
    @ColumnInfo(name = "retired_event_uids") val retiredEventUids: String?,
    @ColumnInfo(name = "event_id") val eventId: Long?,
    @ColumnInfo(name = "sync_id") val syncId: String?,
    @ColumnInfo(name = "calendar_id") val calendarId: Long?,
    @ColumnInfo(name = "calendar_fingerprint") val calendarFingerprint: String?,
    @ColumnInfo(name = "written_start_ms") val writtenStartMs: Long?,
    @ColumnInfo(name = "written_end_ms") val writtenEndMs: Long?,
    @ColumnInfo(name = "written_all_day") val writtenAllDay: Boolean?,
    @ColumnInfo(name = "written_timezone") val writtenTimezone: String?,
    @ColumnInfo(name = "written_text_hash") val writtenTextHash: String?,
    @ColumnInfo(name = "delete_tries", defaultValue = "0") val deleteTries: Int = 0,
    val state: String,
    @ColumnInfo(name = "changed_at") val changedAt: Long,
)

/** The visit record made from an appointment. It cascades both ways; one record has at most one appointment. */
@Entity(
    tableName = "appointment_record",
    foreignKeys = [
        ForeignKey(
            entity = AppointmentEntity::class,
            parentColumns = ["id"],
            childColumns = ["appointment_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = RecordEntity::class,
            parentColumns = ["id"],
            childColumns = ["record_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["record_id"], unique = true)],
)
data class AppointmentRecordEntity(
    @PrimaryKey @ColumnInfo(name = "appointment_id") val appointmentId: String,
    @ColumnInfo(name = "record_id") val recordId: String,
)

/** One row (id = 1): the person's calendar choice. Written only by the calendar writer. */
@Entity(tableName = "calendar_setting")
data class CalendarSettingEntity(
    @PrimaryKey val id: Int = 1,
    @ColumnInfo(name = "direct_enabled", defaultValue = "0") val directEnabled: Boolean = false,
    @ColumnInfo(name = "calendar_id") val calendarId: Long? = null,
    @ColumnInfo(name = "account_type") val accountType: String? = null,
    /** Often an e-mail address; never logged. */
    @ColumnInfo(name = "account_name") val accountName: String? = null,
    @ColumnInfo(name = "owner_account") val ownerAccount: String? = null,
    @ColumnInfo(name = "calendar_name") val calendarName: String? = null,
    /** Shown only; not part of the calendar's identity. */
    @ColumnInfo(name = "calendar_display_name") val calendarDisplayName: String? = null,
)
