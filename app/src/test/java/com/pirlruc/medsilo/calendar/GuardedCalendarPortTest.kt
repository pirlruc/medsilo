package com.pirlruc.medsilo.calendar

import android.database.sqlite.SQLiteException
import com.pirlruc.medsilo.domain.appointment.EventMeta
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The guard in front of the provider: cancellation stops writes, and every failure is a [CalendarPortException]. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = android.app.Application::class)
class GuardedCalendarPortTest {
    private val fake = FakeCalendarPort()
    private val fields = EventFields("Appointment", null, null, 10, 20, false, "UTC", null)
    private val meta = EventMeta(1, 1, "uid", null, 10, 20, false, "UTC")

    @Test
    fun everyCallReachesTheProviderWhileTheContextIsActive() {
        val guarded = GuardedCalendarPort(fake, Job())
        assertTrue(guarded.available())
        assertEquals(2, guarded.ownedCalendars().size)
        val id = checkNotNull(guarded.insert(1, fields, "uid"))
        assertEquals(id, guarded.readOwn(id, "uid")?.meta?.eventId)
        assertEquals(1, guarded.findOwn("uid") { false }.size)
        assertEquals(0, guarded.findBySyncId("s", 1) { false }.size)
        assertEquals(fake.calendars.first().fingerprint, guarded.calendarFingerprint(1))
        assertEquals(1, guarded.updateOwn(id, "uid", fields))
        assertEquals(0, guarded.updateBySyncId("s", 1, fields))
        guarded.setReminder(id, 5)
        assertEquals(0, guarded.deleteBySyncId("s", 1))
        assertEquals(1, guarded.deleteExact(meta.copy(eventId = id, startMs = 10)))
        assertEquals(0, guarded.deleteOwn(id, "uid"))
    }

    @Test
    fun aCancelledContextMakesNoWriteButStillReads() {
        val job = Job()
        val guarded = GuardedCalendarPort(fake, job)
        job.cancel()
        assertThrows(CancellationException::class.java) { guarded.insert(1, fields, "uid") }
        assertThrows(CancellationException::class.java) { guarded.updateOwn(1, "uid", fields) }
        assertThrows(CancellationException::class.java) { guarded.updateBySyncId("s", 1, fields) }
        assertThrows(CancellationException::class.java) { guarded.deleteOwn(1, "uid") }
        assertThrows(CancellationException::class.java) { guarded.deleteExact(meta) }
        assertThrows(CancellationException::class.java) { guarded.deleteBySyncId("s", 1) }
        assertThrows(CancellationException::class.java) { guarded.setReminder(1, 5) }
        assertEquals(0, fake.calls.size)
        assertTrue(guarded.available())
    }

    @Test
    fun theContextCanBeSetForTheNextOperation() {
        val guarded = GuardedCalendarPort(fake)
        val job = Job()
        guarded.context = job
        job.cancel()
        assertThrows(CancellationException::class.java) { guarded.deleteOwn(1, "uid") }
        guarded.context = EmptyCoroutineContext
        assertEquals(0, guarded.deleteOwn(1, "uid"))
    }

    @Test
    fun aPortExceptionPassesAndAnyOtherRuntimeExceptionBecomesFailed() {
        val raw = object : CalendarPort by fake {
            override fun available(): Boolean = throw CalendarPortException(CalendarPortException.Kind.NO_PERMISSION)

            override fun readOwn(eventId: Long, eventUid: String) = throw SQLiteException("disk I/O error")

            override fun calendarFingerprint(calendarId: Long): String? = throw CancellationException("closed")
        }
        val guarded = GuardedCalendarPort(raw)
        assertEquals(CalendarPortException.Kind.NO_PERMISSION, assertThrows(CalendarPortException::class.java) { guarded.available() }.kind)
        assertEquals(CalendarPortException.Kind.FAILED, assertThrows(CalendarPortException::class.java) { guarded.readOwn(1, "u") }.kind)
        assertThrows(CancellationException::class.java) { guarded.calendarFingerprint(1) }
    }

    @Test
    fun theProbesReachTheProviderAndSeeDeletedRows() {
        val guarded = GuardedCalendarPort(fake, Job())
        val id = checkNotNull(guarded.insert(1, fields, "uid"))
        fake.events.single().syncId = "s"
        fake.events.single().deleted = true
        assertTrue(guarded.probeOwn(id, "uid") { true }!!.meta.deleted)
        assertEquals(1, guarded.probeBySyncId("s", 1) { true }.size)
        assertEquals(1, guarded.probeByUid("uid") { true }.size)
    }
}
