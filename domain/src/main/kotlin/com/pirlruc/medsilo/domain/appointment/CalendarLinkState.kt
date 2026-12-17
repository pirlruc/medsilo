package com.pirlruc.medsilo.domain.appointment

import java.security.MessageDigest

/** Where one appointment's calendar copy stands on this device. [code] is the stored value; never rename one. */
enum class LinkState(val code: String) {
    /** The calendar app was opened with the event; MedSilo cannot see whether it was saved. */
    HANDED_OFF("HANDED_OFF"),

    /** The intended event is recorded and the provider insert may or may not have happened. */
    PENDING_INSERT("PENDING_INSERT"),

    /** MedSilo wrote the event and holds its provider id. */
    LINKED("LINKED"),

    /** A removal was recorded and must be finished. */
    PENDING_DELETE("PENDING_DELETE"),

    /** MedSilo cannot find the event any more (not "removed": it may still be there under another id). */
    GONE("GONE"),

    /** MedSilo deleted the event twice and the calendar put it back. No more writes; the person can try again. */
    STILL_IN_CALENDAR("STILL_IN_CALENDAR"),
    ;

    /** True when MedSilo may have an event of its own in the provider for this link. */
    val managesEvent: Boolean
        get() = this == PENDING_INSERT || this == LINKED || this == PENDING_DELETE || this == STILL_IN_CALENDAR

    companion object {
        /** The state stored as [code], or null for a code this build does not know. */
        fun fromCode(code: String): LinkState? = entries.firstOrNull { it.code == code }
    }
}

/** The bits of `appointment_event.notices`. They are changed one at a time, so clearing one never hides another. */
object Notices {
    /** The event in the calendar differs from what MedSilo wrote. It is shown, never copied in. */
    const val CHANGED_IN_CALENDAR: Int = 1

    /** A change in the time zone's rules moved the start. */
    const val ZONE_RULES_CHANGED: Int = 2

    /** Another event with MedSilo's hidden id that is not an exact copy was left alone. */
    const val EXTRA_COPY: Int = 4

    /** Calendar updates are on for this person but the calendar permission is off. */
    const val ACCESS_OFF: Int = 8
    private const val ALL: Int = CHANGED_IN_CALENDAR or ZONE_RULES_CHANGED or EXTRA_COPY or ACCESS_OFF

    /** [mask] with [bit] set. */
    fun with(mask: Int, bit: Int): Int = mask or bit

    /** [mask] with [bit] cleared; every other bit stays. */
    fun without(mask: Int, bit: Int): Int = mask and bit.inv()

    /** True when [bit] is set in [mask]. */
    fun has(mask: Int, bit: Int): Boolean = mask and bit != 0

    /** [mask] with [bit] set or cleared as [on] says. */
    fun put(mask: Int, bit: Int, on: Boolean): Int = if (on) with(mask, bit) else without(mask, bit)

    /** True when [mask] holds only bits this build knows. */
    fun known(mask: Int): Boolean = mask and ALL.inv() == 0
}

/**
 * What MedSilo wrote (or, at `PENDING_INSERT`, intends to write) for one event. Every deletion and every adoption of a
 * provider row compares with these values, so a row that differs in anything is left alone. [timezone] is the event's
 * own `eventTimezone` (UTC for all-day); [textHash] is an [EventHash].
 */
data class WrittenValues(
    val calendarId: Long,
    val startMs: Long,
    val endMs: Long,
    val allDay: Boolean,
    val timezone: String,
    val textHash: String,
)

/** The domain view of one `appointment_event` row. */
data class CalendarLink(
    val appointmentId: String,
    val state: LinkState,
    /** The random id written to the event as `UID_2445`; never exported. */
    val eventUid: String?,
    /** Earlier [eventUid]s of this appointment, newest last. */
    val retiredUids: List<String>,
    val calendarId: Long?,
    val fingerprint: String?,
    val eventId: Long?,
    val syncId: String?,
    val writtenRevision: Int?,
    /** Null when any part is missing, in which case no copy is ever treated as exact. */
    val written: WrittenValues?,
    val consentedTextHash: String?,
    val notices: Int,
    val changedAt: Long,
    /** Deletes issued in the current removal round (`delete_tries`); see [CalendarPlan.MAX_TRIES]. */
    val deleteTries: Int = 0,
) {
    /** The current UID, then the retired ones. */
    val allUids: List<String>
        get() = listOfNotNull(eventUid) + retiredUids.filter { it != eventUid }

    /** True when [uid] is this appointment's current or a retired event UID. */
    fun carries(uid: String?): Boolean = uid != null && uid in allUids
}

/** How the provider reports a calendar, and the identity that must still hold before a sync-id operation is allowed. */
object CalendarFingerprint {
    /** SHA-256 (lowercase hex) of `account_type|account_name|owner_account|NAME`; a null part counts as empty. */
    fun of(accountType: String?, accountName: String?, ownerAccount: String?, name: String?): String {
        val text = listOf(accountType, accountName, ownerAccount, name).joinToString("|") { it.orEmpty() }
        return sha256(text)
    }
}

/** The hash of the three text fields of an event as the provider holds them. A null and an empty field are equal. */
object EventHash {
    private const val VERSION = "medsilo-event-hash-v1"

    /** SHA-256 (lowercase hex) of [title], [location] and [description]. It is never stored together with the text. */
    fun of(title: String?, location: String?, description: String?): String {
        val canonical = buildString {
            append(VERSION).append('\n')
            listOf(title, location, description).forEach { part ->
                val text = part.orEmpty()
                append(text.length).append(':').append(text).append('\n')
            }
        }
        return sha256(canonical)
    }
}

internal fun sha256(text: String): String =
    MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
