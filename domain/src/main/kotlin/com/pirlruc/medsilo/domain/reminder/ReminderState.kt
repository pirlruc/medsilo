package com.pirlruc.medsilo.domain.reminder

import com.pirlruc.medsilo.domain.medication.DoseOutcome
import com.pirlruc.medsilo.domain.medication.DoseSlot
import com.pirlruc.medsilo.domain.medication.ScheduleRule

/**
 * The state a receiver may read while the app is locked. These types are the only input of the codecs, and none of
 * them has a field for a label, unit text, dose amount or note, so such text cannot be encoded by construction.
 * Person references are random [Alias] values, never names or name-derived ids.
 */
object ReminderLimits {
    /** Most people in the rules. */
    const val MAX_PERSONS: Int = 16

    /** Most schedule rules per person. */
    const val MAX_SCHEDULES: Int = 64

    /** Most refill instants per person. */
    const val MAX_REFILLS: Int = 64

    /** Most early slots per person. */
    const val MAX_EARLY: Int = 256

    /** Most fired slot ids in the ledger. */
    const val MAX_FIRED: Int = 1024

    /** Most snoozed slots in the ledger. */
    const val MAX_SNOOZES: Int = 64

    /** Most sent refill keys in the ledger. */
    const val MAX_REFILL_SENT: Int = 256

    /** Most armed slots in the ledger. */
    const val MAX_ARMED: Int = 64

    /** Most outcomes in the pending queue. A full queue refuses appends. */
    const val MAX_QUEUE: Int = 256

    /** Longest accepted encoded text, in characters. */
    const val MAX_CHARS: Int = 1_048_576

    /** Largest local epoch day any codec accepts (year 7400). */
    const val MAX_DAY: Long = 2_000_000L

    /** Largest instant any codec accepts, in epoch milliseconds (year 9999). */
    const val MAX_MS: Long = 253_402_300_799_999L
}

/** A refill reminder instant for one medicine of one person. */
data class RefillInstant(val medicationId: String, val instantMs: Long)

/**
 * The reminder rules of one person. [alias] is the random reference used in notifications and links; [personId] is the
 * registry id (name-derived, see R1 in data-handling.md), kept only so a receiver can ask the keyring whether that
 * person still exists and so a delete can find the entry. [early] are slots the person already recorded early, so no
 * reminder is due.
 */
data class PersonRules(
    val alias: String,
    val personId: String,
    val schedules: List<ScheduleRule>,
    val refills: List<RefillInstant>,
    val early: Set<DoseSlot>,
)

/** Everything `rem.rules.v1` holds. */
data class ReminderRules(val persons: List<PersonRules>)

/** A snoozed slot. [untilMs] is null once the snoozed reminder has been shown; [count] is the snoozes used so far. */
data class Snooze(val untilMs: Long?, val count: Int)

/** A refill reminder already sent: one per person, medicine and baseline-derived instant. */
data class RefillKey(val alias: String, val medicationId: String, val instantMs: Long)

/**
 * Everything `rem.ledger.v1` holds. [fired] replaces a single last-fired timestamp; [armed] are slots with an alarm
 * set, which are still shown when their alarm arrives after the planned time.
 */
data class ReminderLedger(
    val fired: Set<DoseSlot> = emptySet(),
    val snoozes: Map<DoseSlot, Snooze> = emptyMap(),
    val refillSent: Set<RefillKey> = emptySet(),
    val armed: Set<DoseSlot> = emptySet(),
    val lastEvaluatedMs: Long = 0L,
)

/** One Taken or Skipped outcome recorded while the app was locked. [personId] is the person's [Alias]. */
data class PendingDose(
    val id: String,
    val personId: String,
    val medicationId: String,
    val scheduleId: String,
    val epochDay: Long,
    val minute: Int,
    val outcome: DoseOutcome,
    val loggedAtMs: Long,
    val zoneId: String,
    val schedUtcMs: Long,
) {
    /** The slot this outcome is for. */
    fun slot(): DoseSlot = DoseSlot(scheduleId, epochDay, minute)
}

/** Everything `rem.queue.v1` holds, oldest first. */
data class PendingQueue(val items: List<PendingDose> = emptyList())

/** The result of decoding persisted text. Decoding never throws. */
sealed interface CodecResult<out T> {
    /** [value] was read; [skipped] counts lines that were dropped. Missing text reads as an empty value. */
    data class Ok<T>(val value: T, val skipped: Int) : CodecResult<T>

    /** The text has no known header or is too large; callers treat it as lost state, not as empty. */
    data object Unreadable : CodecResult<Nothing>
}

/** The random 128-bit hex reference to a person used in reminder state and links. */
object Alias {
    /** Longest alias, in hex characters. */
    const val MAX_LENGTH: Int = 32

    private const val BYTES = 16
    private val SHAPE = Regex("[0-9a-f]{1,$MAX_LENGTH}")

    /** Longest registry person id the rules hold. */
    const val MAX_PERSON_ID: Int = 16

    /** True when [text] is a registry person id: 1 to 16 letters or digits. */
    fun personIdValid(text: String): Boolean = text.length in 1..MAX_PERSON_ID && text.all { it.isLetterOrDigit() }

    /** True when [text] is 1 to 32 lower-case hex characters. */
    fun isValid(text: String): Boolean = SHAPE.matches(text)

    /** The alias for 16 random [bytes] (from a secure random source), or null when the size is not 16. */
    fun fromRandom(bytes: ByteArray): String? =
        if (bytes.size == BYTES) bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) } else null
}
