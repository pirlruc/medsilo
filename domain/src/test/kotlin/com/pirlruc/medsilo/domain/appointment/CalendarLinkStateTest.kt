package com.pirlruc.medsilo.domain.appointment

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CalendarLinkStateTest {
    @Test
    fun codesAreStableAndOnlyFourStatesManageAnEvent() {
        assertEquals(listOf("HANDED_OFF", "PENDING_INSERT", "LINKED", "PENDING_DELETE", "GONE", "STILL_IN_CALENDAR"), LinkState.entries.map { it.code })
        LinkState.entries.forEach { assertEquals(it, LinkState.fromCode(it.code)) }
        assertNull(LinkState.fromCode("OTHER"))
        assertEquals(
            setOf(LinkState.PENDING_INSERT, LinkState.LINKED, LinkState.PENDING_DELETE, LinkState.STILL_IN_CALENDAR),
            LinkState.entries.filter { it.managesEvent }.toSet(),
        )
    }

    @Test
    fun clearingOneNoticeKeepsTheOthers() {
        val all = Notices.CHANGED_IN_CALENDAR or Notices.ZONE_RULES_CHANGED or Notices.EXTRA_COPY or Notices.ACCESS_OFF
        val without = Notices.without(all, Notices.EXTRA_COPY)
        assertFalse(Notices.has(without, Notices.EXTRA_COPY))
        assertTrue(Notices.has(without, Notices.CHANGED_IN_CALENDAR) && Notices.has(without, Notices.ZONE_RULES_CHANGED) && Notices.has(without, Notices.ACCESS_OFF))
        assertEquals(all, Notices.with(without, Notices.EXTRA_COPY))
        assertEquals(0, Notices.put(Notices.ACCESS_OFF, Notices.ACCESS_OFF, false))
        assertEquals(Notices.ACCESS_OFF, Notices.put(0, Notices.ACCESS_OFF, true))
        assertTrue(Notices.known(all))
        assertFalse(Notices.known(16))
    }

    @Test
    fun aLinkCarriesItsCurrentAndRetiredIdsOnly() {
        val link = CalendarFixtures.link()
        assertEquals(listOf(CalendarFixtures.UID, CalendarFixtures.OLD_UID), link.allUids)
        assertTrue(link.carries(CalendarFixtures.UID))
        assertTrue(link.carries(CalendarFixtures.OLD_UID))
        assertFalse(link.carries("someone-else"))
        assertFalse(link.carries(null))
        assertEquals(listOf(CalendarFixtures.UID), link.copy(retiredUids = listOf(CalendarFixtures.UID)).allUids)
        assertEquals(listOf(CalendarFixtures.OLD_UID), link.copy(eventUid = null).allUids)
    }

    @Test
    fun theFingerprintCoversEveryPartAndTheHashTreatsNullAsEmpty() {
        val base = CalendarFingerprint.of("com.google", "a@x.test", "a@x.test", "cal")
        assertEquals(64, base.length)
        assertEquals(base, CalendarFingerprint.of("com.google", "a@x.test", "a@x.test", "cal"))
        listOf(
            CalendarFingerprint.of("LOCAL", "a@x.test", "a@x.test", "cal"),
            CalendarFingerprint.of("com.google", "b@x.test", "a@x.test", "cal"),
            CalendarFingerprint.of("com.google", "a@x.test", "b@x.test", "cal"),
            CalendarFingerprint.of("com.google", "a@x.test", "a@x.test", "other"),
        ).forEach { assertNotEquals(base, it) }
        assertEquals(CalendarFingerprint.of("t", "n", "o", null), CalendarFingerprint.of("t", "n", "o", ""))
        assertEquals(EventHash.of("t", null, null), EventHash.of("t", "", ""))
        assertNotEquals(EventHash.of("t", "x", null), EventHash.of("t", null, "x"))
        assertNotEquals(EventHash.of("ab", "c", null), EventHash.of("a", "bc", null))
    }

    @Test
    fun theEventTextHashOfTheReadBackIgnoresTheReminder() {
        val text = EventText("Title", "Place", "Notes", reminderSet = true)
        assertEquals(EventHash.of("Title", "Place", "Notes"), text.eventHash())
        assertEquals(text.eventHash(), text.copy(reminderSet = false).eventHash())
        assertNotEquals(text.hash(), text.copy(reminderSet = false).hash())
    }
}
