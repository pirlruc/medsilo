package com.pirlruc.medsilo.domain.appointment

/** What the detail screen's calendar section shows. The screen maps each [Kind] to its text; the notices come as a mask. */
data class CalendarSection(
    val kind: Kind,
    /** The `notices` bits of a managed event, for [Kind.LINKED] and the closed-gate kinds that still own an event. */
    val notices: Int = 0,
    /** When the calendar app was opened with the event, for [Kind.OPENED_IN_CALENDAR_APP]. */
    val openedAtMs: Long? = null,
    /** The shared text changed since it was consented to: "Update calendar" shows the warning; until then "Calendar not updated". */
    val updateWaiting: Boolean = false,
    /** For a closed gate: MedSilo may still hold an event of its own here, so the screen offers no second copy. */
    val holdsEvent: Boolean = false,
    /** For [Kind.STILL_IN_CALENDAR]: the provider's `_id`, for the "Open in calendar" view intent. Null when never read. */
    val eventId: Long? = null,
    /** For [Kind.STILL_IN_CALENDAR]: true when "Try again" can run now (the gate is open). */
    val canRetry: Boolean = false,
    /** For [Kind.PENDING]: true when the pending change is a removal (`PENDING_DELETE`), false for an add. */
    val removing: Boolean = false,
) {
    /** The states of the section. */
    enum class Kind {
        /** No calendar copy yet. */
        NOT_ADDED,

        /** Hand-off: "Opened in your calendar app on <date>". */
        OPENED_IN_CALENDAR_APP,

        /** The insert or removal is being finished. */
        PENDING,

        /** "Not added: confirm the calendar text". */
        CONFIRM_TEXT,

        /** MedSilo keeps this event up to date. */
        LINKED,

        /** "Removed from your calendar", with "Add again". */
        GONE,

        /** MedSilo removed the event twice and the calendar put it back: "Open in calendar" and "Try again". */
        STILL_IN_CALENDAR,

        /** Calendar updates are on but Android's calendar permission is off. */
        ACCESS_OFF,

        /** This person's calendar updates are off; hand-off is available. */
        DIRECT_OFF,

        /** The phone has no calendar storage. */
        NO_PROVIDER,

        /** The chosen calendar is gone or changed: "Choose a calendar again". */
        CHOOSE_CALENDAR,
    }

    companion object {
        /**
         * The section for an appointment at [revision] whose text now hashes to [currentTextHash], with [link] (or null),
         * and the [gate] now. A closed gate shows its own reason, except that a link which is not managed (hand-off, gone)
         * keeps showing itself. [DirectGate.NO_CALENDAR] reads as "choose a calendar".
         */
        fun of(link: CalendarLink?, gate: DirectGate, revision: Int, currentTextHash: String): CalendarSection {
            if (link == null) return CalendarSection(if (gate == DirectGate.OPEN) Kind.NOT_ADDED else gateKind(gate))
            return when (link.state) {
                LinkState.HANDED_OFF -> CalendarSection(Kind.OPENED_IN_CALENDAR_APP, openedAtMs = link.changedAt)
                LinkState.GONE -> CalendarSection(Kind.GONE, link.notices)
                LinkState.STILL_IN_CALENDAR -> CalendarSection(
                    Kind.STILL_IN_CALENDAR,
                    link.notices,
                    holdsEvent = true,
                    eventId = link.eventId,
                    canRetry = gate == DirectGate.OPEN,
                )
                else -> if (gate ==
                    DirectGate.OPEN
                ) {
                    open(link, revision, currentTextHash)
                } else {
                    CalendarSection(gateKind(gate), link.notices, holdsEvent = true)
                }
            }
        }

        private fun open(link: CalendarLink, revision: Int, currentTextHash: String): CalendarSection = when (link.state) {
            LinkState.PENDING_INSERT ->
                CalendarSection(
                    if (CalendarPlan.pushDecision(link, currentTextHash) ==
                        PushDecision.CONFIRM
                    ) {
                        Kind.CONFIRM_TEXT
                    } else {
                        Kind.PENDING
                    },
                )
            LinkState.PENDING_DELETE -> CalendarSection(Kind.PENDING, link.notices, removing = true)
            else -> CalendarSection(
                Kind.LINKED,
                link.notices,
                updateWaiting = link.writtenRevision != revision &&
                    CalendarPlan.pushDecision(
                        link,
                        currentTextHash,
                    ) == PushDecision.CONFIRM,
            )
        }

        private fun gateKind(gate: DirectGate): Kind = when (gate) {
            DirectGate.OPEN, DirectGate.DIRECT_OFF -> Kind.DIRECT_OFF
            DirectGate.ACCESS_OFF -> Kind.ACCESS_OFF
            DirectGate.NO_PROVIDER -> Kind.NO_PROVIDER
            DirectGate.NO_CALENDAR, DirectGate.CALENDAR_CHANGED -> Kind.CHOOSE_CALENDAR
        }
    }
}
