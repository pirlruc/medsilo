package com.pirlruc.medsilo.calendar

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.CalendarContract
import android.provider.CalendarContract.Events
import com.pirlruc.medsilo.domain.appointment.Appointment
import com.pirlruc.medsilo.domain.appointment.AppointmentStatus
import com.pirlruc.medsilo.domain.appointment.AppointmentTime
import com.pirlruc.medsilo.domain.appointment.AppointmentTimes
import com.pirlruc.medsilo.domain.appointment.EventShare
import com.pirlruc.medsilo.domain.appointment.EventText
import com.pirlruc.medsilo.domain.appointment.ReminderChoice
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The hand-off intent carries the accepted text and never an identity of ours. Synthetic data only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class CalendarIntentsTest {
    private val zone = ZoneId.of("Europe/Lisbon")

    private fun appointment(time: AppointmentTime) = Appointment(
        id = "a", icsUid = "ics", time = time, reason = "Check", provider = null, place = null, prepNotes = null,
        status = AppointmentStatus.PLANNED, share = EventShare(), reminder = ReminderChoice.NONE, revision = 1,
        createdAt = 0, updatedAt = 0,
    )

    @Test
    fun theViewIntentCarriesTheEventIdAndNothingElse() {
        val intent = CalendarIntents.view(42)
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals("content://com.android.calendar/events/42", intent.data.toString())
        assertNull(intent.extras)
    }

    @Test
    fun aTimedEventCarriesTheTextTheTimesAndPrivateBusy() {
        val time = AppointmentTime.Timed(LocalDate.of(2026, 5, 4), 600, 30, zone)
        val intent = CalendarIntents.insert(appointment(time), EventText("Appointment", "Room 2", "Bring nothing", false))
        val resolved = AppointmentTimes.resolve(time)
        assertEquals(Intent.ACTION_INSERT, intent.action)
        assertEquals(Events.CONTENT_URI, intent.data)
        assertEquals("Appointment", intent.getStringExtra(Events.TITLE))
        assertEquals("Room 2", intent.getStringExtra(Events.EVENT_LOCATION))
        assertEquals("Bring nothing", intent.getStringExtra(Events.DESCRIPTION))
        assertEquals(resolved.startUtcMs, intent.getLongExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, -1))
        assertEquals(resolved.endUtcMs, intent.getLongExtra(CalendarContract.EXTRA_EVENT_END_TIME, -1))
        assertFalse(intent.getBooleanExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, true))
        assertEquals("Europe/Lisbon", intent.getStringExtra(Events.EVENT_TIMEZONE))
        assertEquals(Events.ACCESS_PRIVATE, intent.getIntExtra(Events.ACCESS_LEVEL, -1))
        assertEquals(Events.AVAILABILITY_BUSY, intent.getIntExtra(Events.AVAILABILITY, -1))
    }

    @Test
    fun anAllDayEventIsInUtcAndTextThatIsNotSharedIsNotSent() {
        val time = AppointmentTime.AllDay(LocalDate.of(2026, 5, 5), zone)
        val intent = CalendarIntents.insert(appointment(time), EventText("Appointment", null, null, false))
        assertTrue(intent.getBooleanExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, false))
        assertEquals("UTC", intent.getStringExtra(Events.EVENT_TIMEZONE))
        assertFalse(intent.hasExtra(Events.EVENT_LOCATION))
        assertFalse(intent.hasExtra(Events.DESCRIPTION))
    }

    @Test
    fun noHiddenIdOrAppMarkerIsEverSet() {
        val time = AppointmentTime.AllDay(LocalDate.of(2026, 5, 5), zone)
        val intent = CalendarIntents.insert(appointment(time), EventText("Appointment", "L", "D", true))
        val keys = intent.extras!!.keySet()
        assertFalse(keys.any { it.contains("uid", ignoreCase = true) || it.contains("custom", ignoreCase = true) || it.contains("reminder", ignoreCase = true) })
        assertFalse(keys.contains(Events.HAS_ALARM))
        assertNull(intent.getStringExtra(Events.UID_2445))
    }

    @Test
    fun sendMarksExternalUiAndReportsNoApp() {
        val states = mutableListOf<Boolean>()
        var launched = 0
        var none = 0
        val intent = Intent(Intent.ACTION_INSERT)
        CalendarIntents.send(intent, { states += it }, { launched++ }, { none++ })
        assertEquals(1, launched)
        assertEquals(0, none)
        assertEquals(listOf(true), states)
        CalendarIntents.send(intent, { states += it }, { throw ActivityNotFoundException() }, { none++ })
        assertEquals(1, none)
        assertEquals(listOf(true, true, false), states)
    }
}
