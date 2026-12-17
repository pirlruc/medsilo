package com.pirlruc.medsilo.calendar

import android.app.Application
import android.content.ContentValues
import android.provider.CalendarContract
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.domain.appointment.EventHash
import com.pirlruc.medsilo.domain.appointment.EventMeta
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The adapter against a provider that really evaluates selections. Synthetic data only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ContentResolverCalendarTest {
    private lateinit var provider: FakeCalendarProvider
    private lateinit var calendar: ContentResolverCalendar

    private val fields = EventFields("Appointment", null, null, 1_000, 2_000, false, "Europe/Lisbon", null)
    private val all = { _: EventMeta -> true }
    private val none = { _: EventMeta -> false }

    @Before
    fun register() {
        val application = ApplicationProvider.getApplicationContext<Application>()
        provider = Robolectric.setupContentProvider(FakeCalendarProvider::class.java, CalendarContract.AUTHORITY)
        provider.calendar(1)
        calendar = ContentResolverCalendar(application.contentResolver)
    }

    @Test
    fun anInsertWritesOnlyTheAllowedColumnsAndTheHiddenId() {
        val id = calendar.insert(1, fields.copy(reminderMinutes = 60), "uid-1")!!
        val (table, values) = provider.inserts.single()
        assertEquals("Events", table)
        assertEquals(
            setOf("title", "eventLocation", "description", "dtstart", "dtend", "eventTimezone", "allDay", "accessLevel", "availability", "hasAlarm", "calendar_id", "uid2445"),
            values.keySet(),
        )
        assertEquals("uid-1", values.getAsString("uid2445"))
        assertEquals(1L, values.getAsLong("calendar_id"))
        assertEquals(2, values.getAsInteger("accessLevel"))
        assertEquals(0, values.getAsInteger("availability"))
        assertEquals(1, values.getAsInteger("hasAlarm"))
        assertEquals(0, values.getAsInteger("allDay"))
        assertNull(values.get("eventLocation"))
        assertNull(values.get("description"))
        assertFalse(values.keySet().any { it.startsWith("customApp") || it.startsWith("sync_data") })
        assertEquals("uid-1", provider.column(id, "uid2445"))
    }

    @Test
    fun anAllDayEventAndSharedTextAreWrittenAsGiven() {
        val id = calendar.insert(1, fields.copy(location = "Room 2", description = "Notes", allDay = true, timezone = "UTC"), "uid-2")!!
        val values = provider.inserts.single().second
        assertEquals(1, values.getAsInteger("allDay"))
        assertEquals("UTC", values.getAsString("eventTimezone"))
        assertEquals(0, values.getAsInteger("hasAlarm"))
        assertEquals("Room 2", provider.column(id, "eventLocation"))
    }

    @Test
    fun everyEventQuerySelectsByHiddenIdOrSyncIdAndUsesAnAllowedProjection() {
        provider.event(1, uid = "uid-1", sync = "s1")
        provider.event(2, uid = "other", sync = "s2")
        calendar.readOwn(1, "uid-1")
        calendar.findOwn("uid-1", all)
        calendar.findBySyncId("s1", 1, all)
        val events = provider.queries.filter { it.table == "Events" }
        assertTrue(events.isNotEmpty())
        events.forEach { query ->
            assertTrue(query.selection.orEmpty(), query.selection.orEmpty().contains("uid2445 = ?") || query.selection.orEmpty().contains("_sync_id = ?"))
            val projection = query.projection
            assertTrue(projection.toList() == ContentResolverCalendar.META.toList() || projection.toList() == ContentResolverCalendar.TEXT.toList())
        }
        assertEquals(ContentResolverCalendar.META.toList(), events.first().projection)
    }

    @Test
    fun theTwoProjectionsAreFixedAndNeverMix() {
        assertEquals(
            listOf("_id", "calendar_id", "uid2445", "_sync_id", "deleted", "dtstart", "dtend", "allDay", "eventTimezone"),
            ContentResolverCalendar.META.toList(),
        )
        assertEquals(listOf("_id", "title", "eventLocation", "description"), ContentResolverCalendar.TEXT.toList())
        assertTrue(ContentResolverCalendar.META.intersect(ContentResolverCalendar.TEXT.toSet()) == setOf("_id"))
    }

    @Test
    fun textIsReadOnlyForARowWhoseMetadataAlreadyMatched() {
        provider.event(1, uid = "uid-1")
        provider.event(2, uid = "uid-1", title = "other")
        val rows = calendar.findOwn("uid-1") { it.eventId == 2L }
        assertEquals(listOf(null, EventHash.of("other", null, null)), rows.map { it.textHash })
        val textQueries = provider.queries.filter { it.projection == ContentResolverCalendar.TEXT.toList() }
        assertEquals(1, textQueries.size)
        assertTrue(textQueries.single().args.contains("2"))
        provider.queries.clear()
        assertEquals(listOf<String?>(null, null), calendar.findOwn("uid-1", none).map { it.textHash })
        assertEquals(0, provider.queries.count { it.projection == ContentResolverCalendar.TEXT.toList() })
    }

    @Test
    fun aRowIsReadOnlyWithItsIdAndItsHiddenIdAndNeverWhenDeleted() {
        provider.event(1, uid = "uid-1", title = "T", location = "L", description = "D")
        provider.event(2, uid = "uid-2", deleted = 1)
        val row = calendar.readOwn(1, "uid-1")!!
        assertEquals(EventHash.of("T", "L", "D"), row.textHash)
        assertEquals(EventMeta(1, 1, "uid-1", null, 1_000, 2_000, false, "UTC"), row.meta)
        assertNull(calendar.readOwn(1, "uid-2"))
        assertNull(calendar.readOwn(3, "uid-1"))
        assertNull(calendar.readOwn(2, "uid-2"))
        assertEquals(emptyList<Long>(), calendar.findOwn("uid-2", all).map { it.meta.eventId })
        assertEquals(listOf(1L), calendar.findOwn("uid-1", all).map { it.meta.eventId })
    }

    @Test
    fun anOtherAppsRowWithoutOurIdIsNeverReturned() {
        provider.event(1, uid = null, title = "private of another app")
        provider.event(2, uid = "someone-else", title = "private of another app")
        assertEquals(emptyList<Long>(), calendar.findOwn("uid-1", all).map { it.meta.eventId })
        assertNull(calendar.readOwn(1, "uid-1"))
        assertEquals(emptyList<Long>(), calendar.findBySyncId("nothing", 1, all).map { it.meta.eventId })
        assertEquals(0, provider.queries.flatMap { it.projection }.count { it == "title" })
    }

    @Test
    fun anUpdateAndADeleteNeedBothTheIdAndTheHiddenId() {
        provider.event(1, uid = "uid-1")
        provider.event(2, uid = "uid-2")
        assertEquals(0, calendar.updateOwn(1, "uid-2", fields))
        assertEquals(0, calendar.deleteOwn(2, "uid-1"))
        assertEquals(1, calendar.updateOwn(1, "uid-1", fields.copy(title = "New", location = "Here", allDay = true)))
        assertEquals("New", provider.column(1, "title"))
        assertEquals("Here", provider.column(1, "eventLocation"))
        assertEquals("t", provider.column(2, "title"))
        val values = provider.updates.last().second
        assertFalse(values.keySet().contains("uid2445") || values.keySet().contains("calendar_id"))
        assertEquals(1, calendar.deleteOwn(1, "uid-1"))
        assertEquals(listOf(2L), provider.eventIds())
        assertEquals(0, calendar.deleteOwn(1, "uid-1"))
    }

    @Test
    fun theSyncIdOperationsSelectBySyncIdAndCalendarAndNothingElse() {
        provider.calendar(2, account = "second")
        provider.event(1, calendar = 1, uid = "u1", sync = "s1")
        provider.event(2, calendar = 2, uid = "u2", sync = "s1")
        provider.event(3, calendar = 1, uid = "u3", sync = "s3", deleted = 1)
        assertEquals(1, calendar.updateBySyncId("s1", 1, fields.copy(title = "New")))
        assertEquals("New", provider.column(1, "title"))
        assertEquals("t", provider.column(2, "title"))
        assertEquals(0, calendar.updateBySyncId("s3", 1, fields))
        assertEquals(1, calendar.deleteBySyncId("s1", 1))
        assertEquals(listOf(2L, 3L), provider.eventIds())
        assertEquals(listOf(1), provider.updates.map { 1 }.take(1))
        assertEquals("_sync_id = ? AND calendar_id = ? AND deleted = 0", provider.deletes.single().second)
        assertEquals("_sync_id = ? AND calendar_id = ? AND deleted = 0", provider.updates.first().third)
        assertEquals(listOf(2L), calendar.findBySyncId("s1", 2, all).map { it.meta.eventId })
    }

    @Test
    fun aFingerprintIsTheCalendarsIdentityAndMissingForAGoneCalendar() {
        provider.calendar(5, type = "com.google", account = "a@x.test", owner = "a@x.test", name = "n")
        assertEquals(CalendarInfo(5, "com.google", "a@x.test", "a@x.test", "n", "").fingerprint, calendar.calendarFingerprint(5))
        assertNull(calendar.calendarFingerprint(404))
        assertEquals(ContentResolverCalendar.FINGERPRINT_PROJECTION.toList(), provider.queries.last().projection)
    }

    @Test
    fun everyVisibleCalendarWithFullAccessIsListedWhoeverOwnsIt() {
        provider.calendar(2, type = "com.google", account = "a@x.test", name = "mine")
        provider.calendar(3, type = "com.google", account = "a@x.test", owner = "x@group.calendar.google.com", name = "MedSilo test")
        provider.calendar(4, access = 500, owner = "y@group.calendar.google.com", name = "reader")
        provider.calendar(5, name = "hidden", visible = 0)
        val listed = calendar.ownedCalendars()
        assertEquals(listOf(1L, 2L, 3L), listed.map { it.id })
        assertEquals("x@group.calendar.google.com", listed.last().ownerAccount)
        assertEquals("Display name", listed.first().displayName)
        assertTrue(listed.first().onPhoneOnly)
        assertFalse(listed.last().onPhoneOnly)
        assertEquals(ContentResolverCalendar.CALENDAR_PROJECTION.toList(), provider.queries.last().projection)
    }

    @Test
    fun aReminderIsReplacedOrRemoved() {
        provider.event(1, uid = "u")
        provider.reminder(1, 15)
        calendar.setReminder(1, 60)
        assertEquals(listOf(60), provider.reminders(1))
        calendar.setReminder(1, null)
        assertEquals(emptyList<Int>(), provider.reminders(1))
    }

    @Test
    fun aRevokedGrantAndARefusalMapToTheirKinds() {
        provider.denied = true
        listOf<() -> Any?>(
            { calendar.ownedCalendars() },
            { calendar.readOwn(1, "u") },
            { calendar.findOwn("u", all) },
            { calendar.insert(1, fields, "u") },
            { calendar.setReminder(1, 5) },
        ).forEach {
            assertEquals(CalendarPortException.Kind.NO_PERMISSION, assertThrows(CalendarPortException::class.java) { it().let { } }.kind)
        }
        provider.denied = false
        provider.refuse = true
        assertEquals(CalendarPortException.Kind.REFUSED, assertThrows(CalendarPortException::class.java) { calendar.deleteOwn(1, "u") }.kind)
        assertEquals("REFUSED", CalendarPortException(CalendarPortException.Kind.REFUSED).message)
    }

    @Test
    fun theProviderIsAvailableWhenItIsRegistered() {
        assertTrue(calendar.available())
    }

    @Test
    fun aValuesObjectNeverCarriesAnAppMarker() {
        calendar.insert(1, fields, "uid-1")
        val keys: Set<String> = provider.inserts.single().second.keySet()
        assertFalse(keys.contains(CalendarContract.Events.CUSTOM_APP_PACKAGE))
        assertFalse(keys.contains(CalendarContract.Events.CUSTOM_APP_URI))
        assertEquals(0, ContentValues().size())
    }

    @Test
    fun anyOtherProviderExceptionMapsToFailedAndKeepsNoMessage() {
        provider.failWith = android.database.sqlite.SQLiteException("disk I/O error with title Secret")
        val failed = assertThrows(CalendarPortException::class.java) { calendar.deleteOwn(1, "u") }
        assertEquals(CalendarPortException.Kind.FAILED, failed.kind)
        assertEquals("FAILED", failed.message)
        provider.failWith = IllegalStateException("closed")
        assertEquals(CalendarPortException.Kind.FAILED, assertThrows(CalendarPortException::class.java) { calendar.readOwn(1, "u") }.kind)
    }

    @Test
    fun anExactDeleteNeedsTheIdTheHiddenIdTheCalendarTheTimesTheDayFlagAndTheZone() {
        val meta = EventMeta(1, 1, "uid-1", null, 1_000, 2_000, false, "UTC")
        provider.event(1, uid = "uid-1")
        listOf(
            meta.copy(eventId = 2),
            meta.copy(eventUid = "uid-2"),
            meta.copy(calendarId = 2),
            meta.copy(startMs = 1_001),
            meta.copy(endMs = 2_001),
            meta.copy(allDay = true),
            meta.copy(timezone = "Europe/Lisbon"),
            meta.copy(timezone = null),
        ).forEach {
            assertEquals(0, calendar.deleteExact(it))
            assertEquals(listOf(1L), provider.eventIds())
        }
        assertEquals(1, calendar.deleteExact(meta))
        assertEquals(emptyList<Long>(), provider.eventIds())
    }

    @Test
    fun anExactDeleteOfARowWithoutAZoneUsesIsNull() {
        provider.event(1, uid = "uid-1", zone = null)
        val meta = EventMeta(1, 1, "uid-1", null, 1_000, 2_000, false, null)
        assertEquals(0, calendar.deleteExact(meta.copy(timezone = "UTC")))
        assertEquals(1, calendar.deleteExact(meta))
        assertEquals(emptyList<Long>(), provider.eventIds())
        assertTrue(provider.deletes.last().second!!.contains("IS NULL"))
    }

    @Test
    fun theProbeSeesDeletedRowsByIdBySyncIdAndByHiddenIdAndReadsNoTextOfThem() {
        provider.event(1, uid = "u", sync = "s", deleted = 1, title = "secret")
        provider.event(2, uid = "u", sync = null, deleted = 0)
        provider.event(3, uid = "other", sync = "s", deleted = 0, calendar = 2)
        provider.event(4, uid = null, sync = null)
        val byId = checkNotNull(calendar.probeOwn(1, "u", all))
        assertTrue(byId.meta.deleted)
        assertNull(byId.textHash)
        assertEquals("s", byId.meta.syncId)
        assertNull(calendar.probeOwn(1, "wrong", all))
        assertEquals(listOf(1L), calendar.probeBySyncId("s", 1, all).map { it.meta.eventId })
        val copies = calendar.probeByUid("u", all)
        assertEquals(listOf(1L, 2L), copies.map { it.meta.eventId })
        assertEquals(listOf(true, false), copies.map { it.meta.deleted })
        assertNull(copies[0].textHash)
        assertEquals(EventHash.of("t", null, null), copies[1].textHash)
        assertNull(calendar.probeByUid("u", none)[1].textHash)
        assertTrue(provider.queries.none { it.projection.contains("title") && it.selection.orEmpty().contains("deleted") })
    }
}
