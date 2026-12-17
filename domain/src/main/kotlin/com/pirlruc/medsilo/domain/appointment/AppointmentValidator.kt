package com.pirlruc.medsilo.domain.appointment

import java.text.Normalizer
import java.time.DateTimeException
import java.time.LocalDate
import java.time.ZoneId

/** What the person entered. [AppointmentValidator.clean] makes it storable. */
data class AppointmentDraft(
    val time: AppointmentTime,
    val reason: String? = null,
    val provider: String? = null,
    val place: String? = null,
    val prepNotes: String? = null,
    val share: EventShare = EventShare(),
    val reminder: ReminderChoice = ReminderChoice.NONE,
)

/** One reason a draft cannot be stored. The UI maps each to a message. */
enum class AppointmentIssue {
    REASON_INVALID,
    PROVIDER_INVALID,
    PLACE_INVALID,
    NOTES_INVALID,
    OWN_TITLE_INVALID,
    DATE_OUT_OF_RANGE,
    MINUTE_OUT_OF_RANGE,
    DURATION_OUT_OF_RANGE,
    ZONE_INVALID,
}

/** Normalization and limits of one appointment's text and time. Pure. */
object AppointmentValidator {
    const val MAX_REASON: Int = 200
    const val MAX_PROVIDER: Int = 120
    const val MAX_PLACE: Int = 200
    const val MAX_NOTES: Int = 2000
    const val MAX_OWN_TITLE: Int = 120
    const val MIN_DURATION: Int = 5
    const val MAX_DURATION: Int = 1440
    const val MINUTES_PER_DAY: Int = 1440
    val MIN_DATE: LocalDate = LocalDate.of(1900, 1, 1)
    val MAX_DATE: LocalDate = LocalDate.of(2100, 12, 31)

    private val regions: Set<String> = ZoneId.getAvailableZoneIds()

    /** The region zone stored as [id] (`Europe/Lisbon`), or null for an offset, a made-up id or anything else. */
    fun parseZone(id: String): ZoneId? = if (id in regions) zoneOrNull(id) else null

    private fun zoneOrNull(id: String): ZoneId? = try {
        ZoneId.of(id)
    } catch (_: DateTimeException) {
        null
    }

    /** [draft] with text in NFC and trimmed, and blank optional text null. Every text keeps its newlines out except the notes. */
    fun clean(draft: AppointmentDraft): AppointmentDraft = draft.copy(
        reason = optional(draft.reason),
        provider = optional(draft.provider),
        place = optional(draft.place),
        prepNotes = optional(draft.prepNotes)?.replace("\r\n", "\n"),
        share = draft.share.copy(ownTitle = optional(draft.share.ownTitle)),
    )

    /** Issues of an already [clean]ed draft; empty means it can be stored. */
    fun check(draft: AppointmentDraft): Set<AppointmentIssue> = buildSet {
        if (!validText(draft.reason, MAX_REASON, false)) add(AppointmentIssue.REASON_INVALID)
        if (!validText(draft.provider, MAX_PROVIDER, false)) add(AppointmentIssue.PROVIDER_INVALID)
        if (!validText(draft.place, MAX_PLACE, false)) add(AppointmentIssue.PLACE_INVALID)
        if (!validText(draft.prepNotes, MAX_NOTES, true)) add(AppointmentIssue.NOTES_INVALID)
        if (!validText(draft.share.ownTitle, MAX_OWN_TITLE, false)) add(AppointmentIssue.OWN_TITLE_INVALID)
        addAll(checkTime(draft.time))
    }

    private fun checkTime(time: AppointmentTime): Set<AppointmentIssue> = buildSet {
        if (time.date < MIN_DATE || time.date > MAX_DATE) add(AppointmentIssue.DATE_OUT_OF_RANGE)
        if (time.zone.id !in regions) add(AppointmentIssue.ZONE_INVALID)
        if (time is AppointmentTime.Timed) {
            if (time.minuteOfDay !in 0 until MINUTES_PER_DAY) add(AppointmentIssue.MINUTE_OUT_OF_RANGE)
            if (time.durationMinutes !in MIN_DURATION..MAX_DURATION) add(AppointmentIssue.DURATION_OUT_OF_RANGE)
        }
    }

    /** Null is fine (no text). Otherwise 1..[max] characters with no control character, except a newline when [multiline]. */
    private fun validText(value: String?, max: Int, multiline: Boolean): Boolean = value == null ||
        (value.length <= max && value.none { it.isISOControl() && !(multiline && it == '\n') })

    private fun optional(value: String?): String? =
        value?.let { Normalizer.normalize(it, Normalizer.Form.NFC).trim() }?.takeIf { it.isNotEmpty() }
}
