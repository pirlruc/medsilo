package com.pirlruc.medsilo.calendar

import android.app.Application
import com.pirlruc.medsilo.data.local.CalendarSettingEntity
import com.pirlruc.medsilo.domain.appointment.CalendarSection
import com.pirlruc.medsilo.domain.appointment.DirectGate
import com.pirlruc.medsilo.domain.appointment.EventShare
import com.pirlruc.medsilo.domain.appointment.LinkState
import com.pirlruc.medsilo.domain.appointment.Notices
import com.pirlruc.medsilo.domain.appointment.ReminderChoice
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The writer's main flows over a real in-memory Room database and a fake provider. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class CalendarWriterTest {
    private lateinit var rig: WriterRig

    @Before
    fun open() {
        rig = WriterRig()
    }

    @After
    fun close() = rig.close()

    @Test
    fun anAddCommitsThePendingLinkThenInsertsThenLinksFromTheReadBack(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        val seen = mutableListOf<String?>()
        rig.atPoint = { point -> seen += "$point:${rig.link(id)?.state}" }
        assertEquals(CalendarResult.Done, rig.add(id))
        assertEquals(listOf("AFTER_PENDING:PENDING_INSERT", "AFTER_INSERT:PENDING_INSERT", "AFTER_COMMIT:LINKED"), seen)
        val link = rig.link(id)!!
        val event = rig.port.events.single()
        assertEquals(LinkState.LINKED.code, link.state)
        assertEquals(event.id, link.eventId)
        assertEquals("uid-0", link.eventUid)
        assertEquals(event.uid, link.eventUid)
        assertEquals(1L, link.calendarId)
        assertEquals(rig.port.calendars.first().fingerprint, link.calendarFingerprint)
        assertEquals(1, link.writtenRevision)
        assertEquals(event.start, link.writtenStartMs)
        assertEquals(event.end, link.writtenEndMs)
        assertEquals("Europe/Lisbon", link.writtenTimezone)
        assertEquals(false, link.writtenAllDay)
        assertEquals(rig.hashOf(id), link.consentedTextHash)
        assertEquals("Appointment", event.title)
        assertNull(event.location)
        assertNull(event.description)
        assertNull(event.reminder)
        assertEquals(0, rig.port.count("setReminder"))
    }

    @Test
    fun theEventHoldsOnlyTheSharedTextAndAnAllDayEventIsUtc(): Unit = runBlocking {
        rig.enable()
        val id = rig.create(rig.draft(rig.allDay(), EventShare(place = true, notes = true), ReminderChoice.ONE_HOUR))
        assertEquals(CalendarResult.Done, rig.add(id))
        val event = rig.port.events.single()
        assertEquals("Appointment", event.title)
        assertEquals("Room 2", event.location)
        assertEquals("Bring nothing", event.description)
        assertEquals(60, event.reminder)
        assertTrue(event.allDay)
        assertEquals("UTC", event.zone)
        assertEquals("UTC", rig.link(id)!!.writtenTimezone)
        assertEquals(true, rig.link(id)!!.writtenAllDay)
    }

    @Test
    fun anAddWithAnotherHashWritesNothing(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        assertEquals(CalendarResult.NeedsConfirmation, rig.writer.add(id, "stale"))
        assertEquals(0, rig.port.count("insert"))
        assertNull(rig.link(id))
        assertEquals(CalendarResult.NotFound, rig.writer.add("missing", "x"))
    }

    @Test
    fun aCancelledAppointmentIsNotAdded(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        rig.repo.cancel(id, 1)
        assertEquals(CalendarResult.NotFound, rig.writer.add(id, rig.hashOf(id)))
    }

    @Test
    fun noProviderCallIsMadeWhileTheGateIsClosed(): Unit = runBlocking {
        val id = rig.create()
        assertEquals(CalendarResult.NotReady(DirectGate.DIRECT_OFF), rig.add(id))
        rig.writer.setDirectEnabled(true)
        rig.granted = false
        assertEquals(CalendarResult.NotReady(DirectGate.ACCESS_OFF), rig.add(id))
        rig.granted = true
        rig.port.present = false
        assertEquals(CalendarResult.NotReady(DirectGate.NO_PROVIDER), rig.add(id))
        rig.port.present = true
        assertEquals(CalendarResult.NotReady(DirectGate.NO_CALENDAR), rig.add(id))
        assertEquals(listOf("available", "available"), rig.port.calls)
        rig.writer.chooseCalendar(rig.port.calendars.first())
        rig.port.calendars[0] = rig.port.calendars[0].copy(name = "renamed")
        assertEquals(CalendarResult.NotReady(DirectGate.CALENDAR_CHANGED), rig.add(id))
        assertEquals(0, rig.port.count("insert"))
    }

    @Test
    fun turningTheSettingOffMakesEveryOperationAZeroCallNoOp(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        rig.add(id)
        rig.port.calls.clear()
        rig.writer.setDirectEnabled(false)
        assertEquals(CalendarResult.NotReady(DirectGate.DIRECT_OFF), rig.writer.reconcile(id))
        assertEquals(CalendarResult.NotReady(DirectGate.DIRECT_OFF), rig.add(id))
        rig.retime(id, 700)
        assertEquals(CalendarResult.NotReady(DirectGate.DIRECT_OFF), rig.writer.onSaved(id))
        assertEquals(CalendarResult.NotReady(DirectGate.DIRECT_OFF), rig.writer.remove(id))
        assertEquals(CalendarResult.NotReady(DirectGate.DIRECT_OFF), rig.writer.confirmUpdate(id, rig.hashOf(id)))
        assertEquals(emptyList<String>(), rig.port.calls)
        assertEquals(1, rig.port.events.size)
    }

    @Test
    fun theSettingIsPerPersonAndCombinesWithThePermission(): Unit = runBlocking {
        assertFalse(rig.writer.observeDirectMode().first())
        rig.writer.setDirectEnabled(true)
        assertTrue(rig.writer.observeDirectMode().first())
        rig.granted = false
        assertFalse(rig.writer.observeDirectMode().first())
        assertEquals(true, rig.writer.observeSetting().first()?.directEnabled)
    }

    @Test
    fun aCalendarMustBeOneTheAccountOwns(): Unit = runBlocking {
        rig.writer.setDirectEnabled(true)
        assertEquals(CalendarResult.NotFound, rig.writer.chooseCalendar(FakeCalendarPort.synthetic(99)))
        assertNull(rig.database.calendarSettingDao().get()?.calendarId)
        assertEquals(CalendarResult.Done, rig.writer.chooseCalendar(rig.port.calendars[1]))
        val setting = rig.database.calendarSettingDao().get()!!
        assertEquals(2L, setting.calendarId)
        assertEquals("synthetic2", setting.accountName)
        assertEquals("Synthetic 2", setting.calendarDisplayName)
        assertEquals(rig.port.calendars, rig.writer.ownedCalendars())
        rig.port.failWith = CalendarPortException.Kind.NO_PERMISSION
        assertEquals(emptyList<CalendarInfo>(), rig.writer.ownedCalendars())
        assertEquals(CalendarResult.Failed(CalendarPortException.Kind.NO_PERMISSION), rig.writer.chooseCalendar(rig.port.calendars[0]))
    }

    @Test
    fun aTimeOnlyChangeIsPushedWithoutAWarning(): Unit = runBlocking {
        rig.enable()
        val id = rig.create(rig.draft(share = EventShare(ownTitle = "Own title")))
        rig.add(id)
        val before = rig.link(id)!!
        rig.retime(id, 700)
        assertEquals(CalendarResult.Done, rig.writer.onSaved(id))
        val event = rig.port.events.single()
        val after = rig.link(id)!!
        assertEquals("Own title", event.title)
        assertEquals(event.start, after.writtenStartMs)
        assertNotEquals(before.writtenStartMs, after.writtenStartMs)
        assertEquals(2, after.writtenRevision)
        assertEquals(before.consentedTextHash, after.consentedTextHash)
        assertEquals(1, rig.port.count("updateOwn"))
        assertEquals(CalendarResult.Done, rig.writer.onSaved("none"))
    }

    @Test
    fun aTextChangeWaitsForConfirmationAndOnlyTheAcceptedTextIsPushed(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        rig.add(id)
        rig.reshare(id, EventShare(ownTitle = "New title"))
        assertEquals(CalendarResult.NeedsConfirmation, rig.writer.onSaved(id))
        assertEquals("Appointment", rig.port.events.single().title)
        assertEquals(0, rig.port.count("updateOwn"))
        assertEquals(CalendarResult.NeedsConfirmation, rig.writer.confirmUpdate(id, "an old hash"))
        assertEquals("Appointment", rig.port.events.single().title)
        assertEquals(CalendarResult.Done, rig.writer.confirmUpdate(id, rig.hashOf(id)))
        assertEquals("New title", rig.port.events.single().title)
        assertEquals(rig.hashOf(id), rig.link(id)!!.consentedTextHash)
        assertEquals(CalendarResult.NotFound, rig.writer.confirmUpdate("none", "x"))
    }

    @Test
    fun addingAReminderIsATextChangeAndSwitchingBetweenReminderLengthsIsNot(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        rig.add(id)
        rig.reshare(id, EventShare(), ReminderChoice.ONE_HOUR)
        assertEquals(CalendarResult.NeedsConfirmation, rig.writer.onSaved(id))
        assertEquals(CalendarResult.Done, rig.writer.confirmUpdate(id, rig.hashOf(id)))
        assertEquals(60, rig.port.events.single().reminder)
        rig.reshare(id, EventShare(), ReminderChoice.ONE_DAY)
        assertEquals(CalendarResult.Done, rig.writer.onSaved(id))
        assertEquals(1_440, rig.port.events.single().reminder)
    }

    @Test
    fun aChangeMadeInTheCalendarAppIsShownNeverCopiedAndOverwrittenByTheNextConsentedPush(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        rig.add(id)
        val event = rig.port.events.single()
        event.title = "Edited in the calendar app"
        assertEquals(CalendarResult.Done, rig.writer.reconcile(id))
        assertTrue(Notices.has(rig.link(id)!!.notices, Notices.CHANGED_IN_CALENDAR))
        assertEquals("Edited in the calendar app", event.title)
        assertEquals(rig.hashOf(id), rig.link(id)!!.consentedTextHash)
        assertEquals("Appointment", rig.repo.observe(id).first()!!.let { com.pirlruc.medsilo.domain.appointment.EventText.of(it, rig.labels).title })
        rig.retime(id, 700)
        assertEquals(CalendarResult.Done, rig.writer.onSaved(id))
        assertEquals("Appointment", event.title)
        assertFalse(Notices.has(rig.link(id)!!.notices, Notices.CHANGED_IN_CALENDAR))
    }

    @Test
    fun aMovedStartAfterATzdataChangeSetsTheZoneRulesNotice(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        rig.add(id)
        val stored = rig.link(id)!!
        rig.database.appointmentEventDao().update(stored.copy(writtenStartMs = stored.writtenStartMs!! - 3_600_000))
        rig.port.events.single().start -= 3_600_000
        assertEquals(CalendarResult.Done, rig.writer.reconcile(id))
        val flagged = rig.link(id)!!
        assertTrue(Notices.has(flagged.notices, Notices.ZONE_RULES_CHANGED))
        assertFalse(Notices.has(flagged.notices, Notices.CHANGED_IN_CALENDAR))
        // A time-only push needs no warning and clears the notice.
        assertEquals(CalendarResult.Done, rig.writer.confirmUpdate(id, rig.hashOf(id)))
        assertFalse(Notices.has(rig.link(id)!!.notices, Notices.ZONE_RULES_CHANGED))
    }

    @Test
    fun anEventDeletedInTheCalendarBecomesGoneAndAddAgainUsesANewHiddenId(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        rig.add(id)
        rig.port.events.clear()
        assertEquals(CalendarResult.Done, rig.writer.reconcile(id))
        assertEquals(LinkState.GONE, rig.state(id))
        assertEquals(CalendarResult.Done, rig.add(id))
        val link = rig.link(id)!!
        assertEquals(LinkState.LINKED.code, link.state)
        assertNotEquals("uid-0", link.eventUid)
        assertEquals("uid-0", link.retiredEventUids)
        assertEquals(1, rig.port.events.size)
    }

    @Test
    fun aRefusedInsertPutsTheRowBackAsItWas(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        rig.port.failInsert = true
        assertEquals(CalendarResult.Failed(CalendarPortException.Kind.REFUSED), rig.add(id))
        assertNull(rig.link(id))
        rig.port.failInsert = false
        rig.port.insertReturnsNull = true
        assertEquals(CalendarResult.Failed(CalendarPortException.Kind.REFUSED), rig.add(id))
        assertNull(rig.link(id))
        rig.port.insertReturnsNull = false
        rig.markHandedOff(id)
        rig.port.failInsert = true
        assertEquals(CalendarResult.Failed(CalendarPortException.Kind.REFUSED), rig.add(id))
        assertEquals(LinkState.HANDED_OFF, rig.state(id))
    }

    private suspend fun WriterRig.markHandedOff(id: String) {
        writer.markHandedOff(id, hashOf(id))
    }

    @Test
    fun aHandOffIsRecordedAndAddAgainReplacesIt(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        assertEquals(CalendarResult.Done, rig.writer.markHandedOff(id, rig.hashOf(id)))
        val handed = rig.link(id)!!
        assertEquals(LinkState.HANDED_OFF.code, handed.state)
        assertNull(handed.eventUid)
        assertEquals(CalendarResult.Done, rig.writer.markHandedOff(id, rig.hashOf(id)))
        assertEquals(CalendarResult.Done, rig.add(id))
        assertEquals(LinkState.LINKED, rig.state(id))
        assertEquals(CalendarResult.Busy, rig.writer.markHandedOff(id, rig.hashOf(id)))
        assertEquals(CalendarResult.NotFound, rig.writer.markHandedOff("missing", "h"))
    }

    @Test
    fun theDetailSectionFollowsTheLinkTheSettingAndThePermission(): Unit = runBlocking {
        val id = rig.create()
        assertEquals(CalendarSection.Kind.DIRECT_OFF, rig.writer.observeSection(id).first()!!.kind)
        rig.enable()
        assertEquals(CalendarSection.Kind.NOT_ADDED, rig.writer.observeSection(id).first()!!.kind)
        rig.add(id)
        assertEquals(CalendarSection.Kind.LINKED, rig.writer.observeSection(id).first()!!.kind)
        rig.reshare(id, EventShare(ownTitle = "New"))
        assertTrue(rig.writer.observeSection(id).first()!!.updateWaiting)
        rig.granted = false
        assertEquals(CalendarSection.Kind.ACCESS_OFF, rig.writer.observeSection(id).first()!!.kind)
        assertNull(rig.writer.observeSection("missing").first())
    }

    @Test
    fun theAccessOffNoticeIsSetAndClearedWithoutTouchingTheOtherNotices(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        rig.add(id)
        rig.port.events.single().title = "Edited in the calendar app"
        rig.port.copyOf(rig.port.events.single()) { it.description = "edited copy" }
        rig.writer.reconcile(id)
        assertEquals(Notices.CHANGED_IN_CALENDAR or Notices.EXTRA_COPY, rig.link(id)!!.notices)
        rig.granted = false
        assertEquals(CalendarResult.NotReady(DirectGate.ACCESS_OFF), rig.writer.reconcile(id))
        val off = rig.link(id)!!.notices
        assertEquals(Notices.CHANGED_IN_CALENDAR or Notices.EXTRA_COPY or Notices.ACCESS_OFF, off)
        assertEquals(CalendarResult.NotReady(DirectGate.ACCESS_OFF), rig.writer.reconcile(id))
        assertEquals(off, rig.link(id)!!.notices)
        rig.granted = true
        rig.writer.reconcile(id)
        assertEquals(Notices.CHANGED_IN_CALENDAR or Notices.EXTRA_COPY, rig.link(id)!!.notices)
    }

    @Test
    fun aVaultThatWasClosedGivesLockedAndWritesNothing(): Unit = runBlocking {
        rig.enable()
        val id = rig.create()
        val own = kotlinx.coroutines.SupervisorJob()
        val closed = rig.newWriter(com.pirlruc.medsilo.data.Vault(kotlinx.coroutines.CoroutineScope(own + kotlinx.coroutines.Dispatchers.IO)))
        own.cancel()
        assertEquals(CalendarResult.Locked, closed.add(id, rig.hashOf(id)))
        assertEquals(CalendarResult.Locked, closed.reconcile(id))
        assertEquals(0, rig.port.count("insert"))
        assertNull(rig.link(id))
    }

    @Test
    fun theSettingRowKeepsItsOtherFieldsWhenTheSwitchChanges(): Unit = runBlocking {
        rig.enable()
        rig.writer.setDirectEnabled(false)
        val off: CalendarSettingEntity = rig.database.calendarSettingDao().get()!!
        assertFalse(off.directEnabled)
        assertEquals(1L, off.calendarId)
        rig.writer.setDirectEnabled(true)
        assertNotNull(rig.database.calendarSettingDao().get()!!.accountName)
    }
}
