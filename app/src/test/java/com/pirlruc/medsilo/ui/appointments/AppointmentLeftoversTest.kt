package com.pirlruc.medsilo.ui.appointments

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** The leftover banner's pure parts: when each event starts, and the reducer. Synthetic data only. */
class AppointmentLeftoversTest {
    private val utc = ZoneId.of("UTC")

    /** 2026-12-20 23:30 UTC: already the 21st in Tokyo, still the 20th in Lisbon. */
    private val lateEvening = Instant.parse("2026-12-20T23:30:00Z").toEpochMilli()

    private fun leftover(startMs: Long? = lateEvening, allDay: Boolean = false, timezone: String? = "Europe/Lisbon", key: String = "uid-1") = LeftoverView(key, 42, startMs, allDay, timezone, stillThere = true)

    @Test
    fun aTimedEventStartsInItsOwnZoneOrTheFallbackWhenItsZoneIsUnknown() {
        assertEquals(LeftoverWhen(LocalDate.of(2026, 12, 20), 23 * 60 + 30), LeftoverTimes.of(leftover(), utc))
        assertEquals(LeftoverWhen(LocalDate.of(2026, 12, 21), 8 * 60 + 30), LeftoverTimes.of(leftover(timezone = "Asia/Tokyo"), utc))
        assertEquals(
            LeftoverWhen(LocalDate.of(2026, 12, 21), 8 * 60 + 30),
            LeftoverTimes.of(leftover(timezone = "Not/AZone"), ZoneId.of("Asia/Tokyo")),
        )
        assertEquals(LeftoverWhen(LocalDate.of(2026, 12, 20), 23 * 60 + 30), LeftoverTimes.of(leftover(timezone = null), utc))
    }

    @Test
    fun anAllDayEventIsOnItsUtcDayWithNoTimeAndAnUnknownStartHasNoDate() {
        val midnight = Instant.parse("2026-12-20T00:00:00Z").toEpochMilli()
        assertEquals(LeftoverWhen(LocalDate.of(2026, 12, 20), null), LeftoverTimes.of(leftover(midnight, allDay = true, timezone = "UTC"), ZoneId.of("Pacific/Honolulu")))
        assertNull(LeftoverTimes.of(leftover(startMs = null), utc))
    }

    @Test
    fun theBannerStartsOneThingAtATimeAndSaysWhenNoAppCouldShowTheEvent() {
        val loaded = LeftoverReducer.loaded(LeftoverBanner(), listOf(leftover()))
        assertTrue(loaded.idle)
        val opening = LeftoverReducer.event(loaded.copy(note = CalendarNote(CalendarNote.Kind.FAILED)), LeftoverEvent.Open(42))
        assertEquals(42L, opening.launch)
        assertNull(opening.note)
        assertFalse(opening.idle)
        assertSame(opening, LeftoverReducer.event(opening, LeftoverEvent.Open(7)))
        assertSame(opening, LeftoverReducer.event(opening, LeftoverEvent.TryAgain("uid-1")))
        assertEquals(loaded, LeftoverReducer.event(opening, LeftoverEvent.Launched(true)))
        assertEquals(
            CalendarNote(CalendarNote.Kind.DELETE_IN_CALENDAR_APP),
            LeftoverReducer.event(opening, LeftoverEvent.Launched(false)).note,
        )
        val trying = LeftoverReducer.event(loaded, LeftoverEvent.TryAgain("uid-1"))
        assertEquals("uid-1", trying.working)
        assertSame(trying, LeftoverReducer.event(trying, LeftoverEvent.Open(42)))
        val done = LeftoverReducer.triedAgain(trying, CalendarOutcome.Removed(0, 0, stillThere = 1))
        assertTrue(done.idle)
        assertEquals(CalendarNote(CalendarNote.Kind.CAME_BACK), done.note)
        assertNull(LeftoverReducer.event(done, LeftoverEvent.DismissNote).note)
        assertNull(LeftoverReducer.triedAgain(trying, CalendarOutcome.Removed(0, 0)).note)
        assertEquals(CalendarNote(CalendarNote.Kind.FAILED), LeftoverReducer.triedAgain(trying, null).note)
    }
}
