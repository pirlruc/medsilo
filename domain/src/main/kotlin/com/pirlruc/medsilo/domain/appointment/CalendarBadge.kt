package com.pirlruc.medsilo.domain.appointment

/** The calendar badge of a row in the appointment list, read from the stored link alone (no provider call). */
enum class CalendarBadge {
    /** MedSilo wrote the event, or is finishing writing or removing it. */
    IN_CALENDAR,

    /** The calendar app was opened with the event; MedSilo cannot see whether it was saved. */
    OPENED_IN_CALENDAR_APP,

    /** The event is no longer in the calendar. */
    GONE,

    /** The event differs in the calendar from what MedSilo wrote. Shown, never copied in. */
    CHANGED_IN_CALENDAR,
    ;

    companion object {
        /** The badge for [link], or null when there is no link. */
        fun of(link: CalendarLink?): CalendarBadge? = when (link?.state) {
            null -> null
            LinkState.HANDED_OFF -> OPENED_IN_CALENDAR_APP
            LinkState.GONE -> GONE
            LinkState.PENDING_INSERT, LinkState.PENDING_DELETE -> IN_CALENDAR
            LinkState.LINKED -> if (Notices.has(link.notices, Notices.CHANGED_IN_CALENDAR)) CHANGED_IN_CALENDAR else IN_CALENDAR
        }
    }
}
