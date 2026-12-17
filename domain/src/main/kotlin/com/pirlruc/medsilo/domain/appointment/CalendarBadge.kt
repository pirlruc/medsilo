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

    /** MedSilo removed the event but the calendar put it back. */
    STILL_IN_CALENDAR,
    ;

    companion object {
        /**
         * The badge for [link], or null when there is no link. A `PENDING_INSERT` shows no badge when [currentTextHash]
         * (the hash of the appointment's text now) is not the one consented to: that add waits for the person's
         * confirmation ("Not added: confirm the calendar text"), so the row must not say "In calendar". Without a hash
         * the pending add reads as in the calendar.
         */
        fun of(link: CalendarLink?, currentTextHash: String? = null): CalendarBadge? = when (link?.state) {
            null -> null
            LinkState.PENDING_INSERT -> pendingInsert(link, currentTextHash)
            LinkState.HANDED_OFF -> OPENED_IN_CALENDAR_APP
            LinkState.GONE -> GONE
            LinkState.PENDING_DELETE -> IN_CALENDAR
            LinkState.STILL_IN_CALENDAR -> STILL_IN_CALENDAR
            LinkState.LINKED -> if (Notices.has(link.notices, Notices.CHANGED_IN_CALENDAR)) CHANGED_IN_CALENDAR else IN_CALENDAR
        }

        private fun pendingInsert(link: CalendarLink, currentTextHash: String?): CalendarBadge? =
            if (currentTextHash != null && CalendarPlan.pushDecision(link, currentTextHash) == PushDecision.CONFIRM) null else IN_CALENDAR
    }
}
