package com.pirlruc.medsilo.domain.appointment

/** Synthetic links and provider rows for the calendar planner tests. */
internal object CalendarFixtures {
    const val CALENDAR = 1L
    const val OTHER_CALENDAR = 2L
    const val UID = "uid-current"
    const val OLD_UID = "uid-old"
    const val START = 1_800_000_000_000L
    const val END = START + 1_800_000L
    const val ZONE = "Europe/Lisbon"
    const val TEXT = "text-hash-written"

    val written = WrittenValues(CALENDAR, START, END, false, ZONE, TEXT)

    fun link(
        state: LinkState = LinkState.LINKED,
        written: WrittenValues? = this.written,
        eventId: Long? = 10,
        syncId: String? = null,
        consented: String? = "consent",
        revision: Int? = 1,
        notices: Int = 0,
    ) = CalendarLink(
        appointmentId = "a1",
        state = state,
        eventUid = UID,
        retiredUids = listOf(OLD_UID),
        calendarId = written?.calendarId ?: CALENDAR,
        fingerprint = "print",
        eventId = eventId,
        syncId = syncId,
        writtenRevision = revision,
        written = written,
        consentedTextHash = consented,
        notices = notices,
        changedAt = 0,
    )

    fun meta(
        id: Long,
        uid: String? = UID,
        calendar: Long = CALENDAR,
        start: Long = START,
        end: Long = END,
        allDay: Boolean = false,
        zone: String? = ZONE,
        sync: String? = null,
    ) = EventMeta(id, calendar, uid, sync, start, end, allDay, zone)

    fun row(id: Long, text: String? = TEXT, uid: String? = UID, calendar: Long = CALENDAR, start: Long = START, end: Long = END, zone: String? = ZONE) = EventRow(meta(id, uid, calendar, start, end, zone = zone), text)
}
