package com.pirlruc.medsilo.domain.appointment

import java.security.MessageDigest

/**
 * The words [EventText] needs in the person's language. They are injected so `:domain` holds no UI strings.
 * [title] is the default event title ("Appointment"); [providerPrefix] starts the provider line ("With:"); one space follows it.
 */
data class EventLabels(val title: String, val providerPrefix: String)

/**
 * What an appointment puts into a calendar event or an `.ics` file, and nothing else. It is built from the
 * appointment's fields, its [EventShare] and its own title. No function here takes a person's name, so one can never
 * leave through this path. By default only [title] is set, and it is the label alone.
 *
 * Times are not part of it: they never need consent, so [hash] never covers them. [reminderSet] is part of the
 * consent because a reminder makes the title appear on the lock screen.
 */
data class EventText(val title: String, val location: String?, val description: String?, val reminderSet: Boolean) {
    /**
     * The exact lines that leave, in the order the person should read them: the title, then the location, then each
     * line of the description. This is what the warning shows.
     */
    fun lines(): List<String> = listOf(title) + listOfNotNull(location) + description.orEmpty().lines().filter { it.isNotEmpty() }

    /**
     * A SHA-256 (lowercase hex) of the title, location and description, and whether a reminder is set. A null and an
     * empty field hash alike. It is stable across runs and changes with any of them; it never covers a time.
     */
    fun hash(): String {
        val canonical = buildString {
            append(HASH_VERSION).append('\n')
            listOf(title, location.orEmpty(), description.orEmpty()).forEach { append(it.length).append(':').append(it).append('\n') }
            append(if (reminderSet) "reminder=1" else "reminder=0")
        }
        return MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    /** The [EventHash] of the three text fields as a calendar provider holds them: what a read-back is compared with. */
    fun eventHash(): String = EventHash.of(title, location, description)

    companion object {
        private const val HASH_VERSION = "medsilo-event-text-v1"

        /** The text of [appointment] under its own share settings and reminder. */
        fun of(appointment: Appointment, labels: EventLabels): EventText = build(
            appointment.share,
            appointment.reason,
            appointment.provider,
            appointment.place,
            appointment.prepNotes,
            appointment.reminder,
            labels,
        )

        /**
         * The same text from loose fields, for a form that is not saved yet. The own title wins as the event title; a
         * shared reason then moves to the first line of the description, so an opt-in is never dropped silently.
         */
        fun build(
            share: EventShare,
            reason: String?,
            provider: String?,
            place: String?,
            notes: String?,
            reminder: ReminderChoice,
            labels: EventLabels,
        ): EventText {
            val own = share.ownTitle.clean()
            val sharedReason = reason.clean().takeIf { share.reason }
            val description = listOfNotNull(
                sharedReason.takeIf { own != null },
                provider.clean().takeIf { share.provider }?.let { "${labels.providerPrefix} $it" },
                notes.clean().takeIf { share.notes },
            ).joinToString("\n").ifEmpty { null }
            return EventText(
                title = own ?: sharedReason ?: labels.title,
                location = place.clean().takeIf { share.place },
                description = description,
                reminderSet = reminder != ReminderChoice.NONE,
            )
        }

        private fun String?.clean(): String? = this?.trim()?.ifEmpty { null }
    }
}
