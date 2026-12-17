package com.pirlruc.medsilo.calendar

import com.pirlruc.medsilo.domain.appointment.CalendarFingerprint
import com.pirlruc.medsilo.domain.appointment.EventMeta
import com.pirlruc.medsilo.domain.appointment.EventRow

/** One calendar the person could pick. [displayName] is shown only; it is not part of the calendar's identity. */
internal data class CalendarInfo(
    val id: Long,
    val accountType: String,
    val accountName: String,
    val ownerAccount: String,
    val name: String,
    val displayName: String,
) {
    /** The identity that must still hold before an operation by sync id is allowed. */
    val fingerprint: String
        get() = CalendarFingerprint.of(accountType, accountName, ownerAccount, name)

    /** True for the on-phone calendar that never syncs. */
    val onPhoneOnly: Boolean
        get() = accountType == LOCAL

    companion object {
        /** `CalendarContract.ACCOUNT_TYPE_LOCAL`. */
        const val LOCAL: String = "LOCAL"
    }
}

/** What is written to an event. [location] and [description] are null unless the person shared them. */
internal data class EventFields(
    val title: String,
    val location: String?,
    val description: String?,
    val startMs: Long,
    val endMs: Long,
    val allDay: Boolean,
    val timezone: String,
    val reminderMinutes: Int?,
)

/** A provider call that did not run. Only [kind] is ever logged; the message holds nothing about the event. */
internal class CalendarPortException(val kind: Kind) : RuntimeException(kind.name) {
    /** What went wrong. */
    enum class Kind {
        /** The calendar permission is off (`SecurityException`). */
        NO_PERMISSION,

        /** The provider refused the values or the uri (`IllegalArgumentException`). */
        REFUSED,

        /** Any other failure of the provider (a database error, a full disk); nothing about it is kept. */
        FAILED,
    }
}

/**
 * The only door to the calendar provider. Every selection carries the event's hidden id (`uid2445`) or its sync id, so no
 * other app's event is returned to this process. Metadata is read first and text last: a row's text is hashed at once
 * and only when its metadata already matched what the caller needs. Any call may throw [CalendarPortException].
 */
internal interface CalendarPort {
    /** True when the phone has calendar storage. Ask only after the permission was granted. */
    fun available(): Boolean

    /** The visible calendars this phone can fully manage (`CAL_ACCESS_OWNER`): primary, secondary and shared-with-full-rights. */
    fun ownedCalendars(): List<CalendarInfo>

    /** Inserts an event with [eventUid] as `UID_2445`; its provider id, or null when the provider gave none. */
    fun insert(calendarId: Long, fields: EventFields, eventUid: String): Long?

    /** The row `_id = eventId AND uid2445 = eventUid`, text included (the read-back), or null. */
    fun readOwn(eventId: Long, eventUid: String): EventRow?

    /** Every row with `uid2445 = eventUid`; text is read only for a row whose metadata satisfies [wantText]. */
    fun findOwn(eventUid: String, wantText: (EventMeta) -> Boolean): List<EventRow>

    /** Every row with `_sync_id = syncId AND calendar_id = calendarId`. Call only behind the link's own fingerprint. */
    fun findBySyncId(syncId: String, calendarId: Long, wantText: (EventMeta) -> Boolean): List<EventRow>

    /**
     * The probe of the row `_id = eventId AND uid2445 = eventUid`, **deleted rows included** ([EventMeta.deleted] says which).
     * Text is read only for a live row whose metadata satisfies [wantText].
     */
    fun probeOwn(eventId: Long, eventUid: String, wantText: (EventMeta) -> Boolean): EventRow?

    /** Every row with `_sync_id = syncId AND calendar_id = calendarId`, deleted rows included. Call only behind the link's own fingerprint. */
    fun probeBySyncId(syncId: String, calendarId: Long, wantText: (EventMeta) -> Boolean): List<EventRow>

    /** Every row with `uid2445 = eventUid`, deleted rows included: the exact copies a removal must also see gone. */
    fun probeByUid(eventUid: String, wantText: (EventMeta) -> Boolean): List<EventRow>

    /** The fingerprint of calendar [calendarId], or null when it no longer exists. */
    fun calendarFingerprint(calendarId: Long): String?

    /** Updates `_id = eventId AND uid2445 = eventUid`; the number of rows changed. */
    fun updateOwn(eventId: Long, eventUid: String, fields: EventFields): Int

    /** Updates `_sync_id = syncId AND calendar_id = calendarId AND deleted = 0`. Call only behind the link's own fingerprint. */
    fun updateBySyncId(syncId: String, calendarId: Long, fields: EventFields): Int

    /** Deletes `_id = eventId AND uid2445 = eventUid`; the number of rows removed. */
    fun deleteOwn(eventId: Long, eventUid: String): Int

    /**
     * Deletes the row `_id` and hidden id of [meta] only while it still has [meta]'s calendar, times, all-day flag and zone,
     * so a row the person edited after it was judged an exact copy is left. [EventMeta.eventUid] must not be null.
     */
    fun deleteExact(meta: EventMeta): Int

    /** Deletes `_sync_id = syncId AND calendar_id = calendarId AND deleted = 0`. Call only behind the link's own fingerprint. */
    fun deleteBySyncId(syncId: String, calendarId: Long): Int

    /** Replaces the event's reminder rows with one alert [minutes] before the start, or with none for null. */
    fun setReminder(eventId: Long, minutes: Int?)
}

/** Whether the app holds the calendar permissions. */
internal fun interface CalendarPermission {
    /** True when both `READ_CALENDAR` and `WRITE_CALENDAR` are granted. */
    fun granted(): Boolean
}
