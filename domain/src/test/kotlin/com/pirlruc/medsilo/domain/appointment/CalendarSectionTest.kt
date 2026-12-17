package com.pirlruc.medsilo.domain.appointment

import com.pirlruc.medsilo.domain.appointment.CalendarFixtures.link
import com.pirlruc.medsilo.domain.appointment.CalendarSection.Kind
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CalendarSectionTest {
    private fun kind(link: CalendarLink?, gate: DirectGate = DirectGate.OPEN, revision: Int = 1, hash: String = "consent") = CalendarSection.of(link, gate, revision, hash)

    @Test
    fun withoutALinkTheSectionOffersAddOrExplainsWhyNot() {
        assertEquals(Kind.NOT_ADDED, kind(null).kind)
        assertEquals(Kind.DIRECT_OFF, kind(null, DirectGate.DIRECT_OFF).kind)
        assertEquals(Kind.ACCESS_OFF, kind(null, DirectGate.ACCESS_OFF).kind)
        assertEquals(Kind.NO_PROVIDER, kind(null, DirectGate.NO_PROVIDER).kind)
        assertEquals(Kind.CHOOSE_CALENDAR, kind(null, DirectGate.NO_CALENDAR).kind)
        assertEquals(Kind.CHOOSE_CALENDAR, kind(null, DirectGate.CALENDAR_CHANGED).kind)
    }

    @Test
    fun aHandedOffOrGoneLinkKeepsShowingItselfWhateverTheGate() {
        val handed = kind(link(state = LinkState.HANDED_OFF).copy(changedAt = 42), DirectGate.ACCESS_OFF)
        assertEquals(Kind.OPENED_IN_CALENDAR_APP, handed.kind)
        assertEquals(42L, handed.openedAtMs)
        assertEquals(Kind.GONE, kind(link(state = LinkState.GONE, notices = Notices.EXTRA_COPY), DirectGate.DIRECT_OFF).kind)
    }

    @Test
    fun aStuckLinkOffersOpenInCalendarWhateverTheGateAndRetryOnlyWhenOpen() {
        val stuck = link(state = LinkState.STILL_IN_CALENDAR, eventId = 77, notices = Notices.CHANGED_IN_CALENDAR)
        val open = kind(stuck)
        assertEquals(Kind.STILL_IN_CALENDAR, open.kind)
        assertEquals(77L, open.eventId)
        assertTrue(open.canRetry)
        assertTrue(open.holdsEvent)
        assertEquals(Notices.CHANGED_IN_CALENDAR, open.notices)
        val closed = kind(stuck, DirectGate.ACCESS_OFF)
        assertEquals(Kind.STILL_IN_CALENDAR, closed.kind)
        assertFalse(closed.canRetry)
        assertEquals(77L, closed.eventId)
    }

    @Test
    fun aManagedLinkShowsItsStateWhileOpenAndTheGateWhenClosed() {
        assertEquals(Kind.PENDING, kind(link(state = LinkState.PENDING_INSERT, consented = "consent")).kind)
        assertEquals(Kind.CONFIRM_TEXT, kind(link(state = LinkState.PENDING_INSERT, consented = "old")).kind)
        assertEquals(Kind.PENDING, kind(link(state = LinkState.PENDING_DELETE)).kind)
        // The detail says "Removing from your calendar" only for a pending removal, never for a pending add.
        assertTrue(kind(link(state = LinkState.PENDING_DELETE)).removing)
        assertFalse(kind(link(state = LinkState.PENDING_INSERT, consented = "consent")).removing)
        assertEquals(Kind.ACCESS_OFF, kind(link(), DirectGate.ACCESS_OFF).kind)
        assertEquals(Notices.CHANGED_IN_CALENDAR, kind(link(notices = Notices.CHANGED_IN_CALENDAR), DirectGate.ACCESS_OFF).notices)
    }

    @Test
    fun aClosedGateSaysWhetherMedSiloStillHoldsAnEvent() {
        assertTrue(kind(link(), DirectGate.DIRECT_OFF).holdsEvent)
        assertTrue(kind(link(state = LinkState.PENDING_INSERT), DirectGate.NO_PROVIDER).holdsEvent)
        assertFalse(kind(null, DirectGate.DIRECT_OFF).holdsEvent)
        assertFalse(kind(link(state = LinkState.HANDED_OFF), DirectGate.DIRECT_OFF).holdsEvent)
        assertFalse(kind(link(state = LinkState.GONE), DirectGate.ACCESS_OFF).holdsEvent)
        assertFalse(kind(link()).holdsEvent)
    }

    @Test
    fun aLinkedSectionCarriesEveryNoticeAndSaysWhenAnUpdateWaitsForConfirmation() {
        val all = Notices.CHANGED_IN_CALENDAR or Notices.EXTRA_COPY
        val linked = kind(link(notices = all, revision = 1), revision = 1)
        assertEquals(Kind.LINKED, linked.kind)
        assertEquals(all, linked.notices)
        assertFalse(linked.updateWaiting)
        assertFalse(kind(link(revision = 1), revision = 2, hash = "consent").updateWaiting)
        assertTrue(kind(link(revision = 1), revision = 2, hash = "changed").updateWaiting)
    }
}
