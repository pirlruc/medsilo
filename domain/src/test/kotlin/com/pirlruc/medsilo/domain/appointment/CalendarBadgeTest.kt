package com.pirlruc.medsilo.domain.appointment

import com.pirlruc.medsilo.domain.appointment.CalendarFixtures.link
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class CalendarBadgeTest {
    @Test
    fun eachLinkStateReadsAsItsBadge() {
        assertNull(CalendarBadge.of(null))
        assertEquals(CalendarBadge.OPENED_IN_CALENDAR_APP, CalendarBadge.of(link(state = LinkState.HANDED_OFF)))
        assertEquals(CalendarBadge.GONE, CalendarBadge.of(link(state = LinkState.GONE, notices = Notices.CHANGED_IN_CALENDAR)))
        assertEquals(CalendarBadge.IN_CALENDAR, CalendarBadge.of(link(state = LinkState.PENDING_INSERT)))
        assertEquals(CalendarBadge.IN_CALENDAR, CalendarBadge.of(link(state = LinkState.PENDING_DELETE)))
        assertEquals(CalendarBadge.STILL_IN_CALENDAR, CalendarBadge.of(link(state = LinkState.STILL_IN_CALENDAR)))
        assertEquals(CalendarBadge.IN_CALENDAR, CalendarBadge.of(link(state = LinkState.LINKED, notices = Notices.EXTRA_COPY)))
        val changed = Notices.CHANGED_IN_CALENDAR or Notices.ZONE_RULES_CHANGED
        assertEquals(CalendarBadge.CHANGED_IN_CALENDAR, CalendarBadge.of(link(state = LinkState.LINKED, notices = changed)))
    }

    @Test
    fun aPendingAddWaitsForConfirmationWhenTheTextChangedSoItIsNotInCalendar() {
        val pending = link(state = LinkState.PENDING_INSERT, consented = "consented")
        assertNull(CalendarBadge.of(pending, "other"))
        assertEquals(CalendarBadge.IN_CALENDAR, CalendarBadge.of(pending, "consented"))
        assertEquals(CalendarBadge.IN_CALENDAR, CalendarBadge.of(pending))
        assertEquals(CalendarBadge.IN_CALENDAR, CalendarBadge.of(link(state = LinkState.PENDING_DELETE, consented = "consented"), "other"))
    }
}
