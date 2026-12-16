package com.pirlruc.medsilo.data

import android.app.Application
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.data.files.AttachmentStore
import com.pirlruc.medsilo.data.files.DecryptedPdf
import com.pirlruc.medsilo.data.files.FileFixtures
import com.pirlruc.medsilo.data.local.AppointmentEntity
import com.pirlruc.medsilo.data.local.AppointmentEventEntity
import com.pirlruc.medsilo.data.local.AppointmentRecordEntity
import com.pirlruc.medsilo.data.local.CalendarSettingEntity
import com.pirlruc.medsilo.data.local.MedsiloDatabase
import com.pirlruc.medsilo.domain.appointment.AppointmentDraft
import com.pirlruc.medsilo.domain.appointment.AppointmentIssue
import com.pirlruc.medsilo.domain.appointment.AppointmentStatus
import com.pirlruc.medsilo.domain.appointment.AppointmentTime
import com.pirlruc.medsilo.domain.appointment.EventShare
import com.pirlruc.medsilo.domain.appointment.ReminderChoice
import com.pirlruc.medsilo.domain.appointment.VisitRecord
import com.pirlruc.medsilo.domain.record.RecordDraft
import com.pirlruc.medsilo.domain.record.RecordIssue
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The appointment data layer on a real Room database. Synthetic data only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class AppointmentRepositoryTest {
    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var database: MedsiloDatabase
    private lateinit var repo: AppointmentRepository
    private lateinit var records: RecordRepository
    private val job = SupervisorJob()
    private var clock = 1_000L
    private var next = 0
    private val lisbon = ZoneId.of("Europe/Lisbon")

    @Before
    fun open() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        database = Room.inMemoryDatabaseBuilder(context, MedsiloDatabase::class.java).allowMainThreadQueries().build()
        val vault = Vault(CoroutineScope(job + Dispatchers.IO))
        repo = AppointmentRepository(database, vault, nowMs = { clock }, newId = { "id-${next++}" })
        val dirs = FileFixtures.dirs(folder.root)
        val store = AttachmentStore(dirs, { FileFixtures.key }, heifAllowed = true)
        records = RecordRepository(database, store, DecryptedPdf(dirs.view), "default", vault, nowMs = { clock++ }, newId = { "rec-${next++}" })
    }

    @After
    fun close() {
        job.cancel()
        database.close()
    }

    private fun timed(day: LocalDate = LocalDate.of(2026, 5, 4), minute: Int = 600) = AppointmentTime.Timed(day, minute, 30, lisbon)

    private fun draft(time: AppointmentTime = timed(), reason: String? = "Synthetic check-up") = AppointmentDraft(time, reason = reason, provider = "Clinic A")

    private fun created(d: AppointmentDraft = draft()) = (runBlocking { repo.create(d) } as AppointmentSaveResult.Saved).id

    private fun row(id: String, icsUid: String = "uid-$id", revision: Int = 1) = AppointmentEntity(
        id, icsUid, 20_000, 600, 30, "Europe/Lisbon", 1, 2, "r", null, null, null, "PLANNED", 0, null, null, revision, 1, 1,
    )

    @Test
    fun aCreatedAppointmentReadsBackWithItsFieldsAndRevisionOne(): Unit = runBlocking {
        val id = created(draft().copy(place = "Room 2", prepNotes = "n", share = EventShare(place = true, ownTitle = "Visit"), reminder = ReminderChoice.ONE_DAY))
        val a = repo.observe(id).first()!!
        assertEquals(1, a.revision)
        assertEquals("Synthetic check-up", a.reason)
        assertEquals(EventShare(place = true, ownTitle = "Visit"), a.share)
        assertEquals(ReminderChoice.ONE_DAY, a.reminder)
        assertEquals(AppointmentStatus.PLANNED, a.status)
        assertEquals(timed(), a.time)
        assertNotNull(a.icsUid)
        assertTrue(a.icsUid != a.id)
        assertEquals(listOf(id), repo.observeList().first().map { it.id })
        val allDay = created(draft(AppointmentTime.AllDay(LocalDate.of(2026, 5, 5), lisbon)))
        assertEquals(AppointmentTime.AllDay(LocalDate.of(2026, 5, 5), lisbon), repo.observe(allDay).first()!!.time)
    }

    @Test
    fun aTimeInTheSpringGapIsStoredAsTheShiftedWallTime(): Unit = runBlocking {
        val id = created(draft(timed(LocalDate.of(2026, 3, 29), 90)))
        assertEquals(timed(LocalDate.of(2026, 3, 29), 150), repo.observe(id).first()!!.time)
    }

    @Test
    fun anInvalidDraftWritesNothing(): Unit = runBlocking {
        val bad = draft(reason = "x".repeat(201))
        assertEquals(AppointmentSaveResult.Invalid(setOf(AppointmentIssue.REASON_INVALID)), repo.create(bad))
        assertEquals(emptyList<Any>(), repo.observeList().first())
        val id = created()
        assertEquals(AppointmentSaveResult.Invalid(setOf(AppointmentIssue.REASON_INVALID)), repo.update(id, 1, bad))
        assertEquals(1, repo.observe(id).first()!!.revision)
    }

    @Test
    fun anUpdateKeepsTheIcsUidStatusAndCreationTimeAndRaisesTheRevision(): Unit = runBlocking {
        val id = created()
        val before = repo.observe(id).first()!!
        clock = 5_000
        assertEquals(AppointmentSaveResult.Saved(id, 2), repo.update(id, 1, draft(reason = "Changed")))
        val after = repo.observe(id).first()!!
        assertEquals("Changed", after.reason)
        assertEquals(before.icsUid, after.icsUid)
        assertEquals(before.createdAt, after.createdAt)
        assertEquals(5_000L, after.updatedAt)
        assertEquals(2, after.revision)
    }

    @Test
    fun anUpdateOfAStaleRevisionOrAMissingAppointmentIsRefused(): Unit = runBlocking {
        val id = created()
        assertEquals(AppointmentSaveResult.Saved(id, 2), repo.update(id, 1, draft(reason = "First")))
        assertEquals(AppointmentSaveResult.Changed, repo.update(id, 1, draft(reason = "Second")))
        assertEquals("First", repo.observe(id).first()!!.reason)
        assertEquals(AppointmentSaveResult.NotFound, repo.update("missing", 1, draft()))
        assertEquals(AppointmentSaveResult.NotFound, repo.cancel("missing", 1))
    }

    @Test
    fun saveIfRevisionInsertsUpdatesAndRefusesAtTheDaoLevel(): Unit = runBlocking {
        val dao = database.appointmentDao()
        assertTrue(dao.saveIfRevision(row("a"), null))
        assertFalse(dao.saveIfRevision(row("a", revision = 3), 2))
        assertEquals(1, dao.find("a")!!.revision)
        assertTrue(dao.saveIfRevision(row("a", revision = 2), 1))
        assertEquals(2, dao.find("a")!!.revision)
        assertFalse(dao.saveIfRevision(row("gone", revision = 2), 1))
        assertNull(dao.find("gone"))
    }

    @Test
    fun aDuplicateIcsUidOrIdThrowsAndTheFirstRowSurvives(): Unit = runBlocking {
        val dao = database.appointmentDao()
        dao.saveIfRevision(row("a", icsUid = "same"), null)
        assertThrows(SQLiteConstraintException::class.java) { runBlocking { dao.saveIfRevision(row("b", icsUid = "same"), null) } }
        assertThrows(SQLiteConstraintException::class.java) { runBlocking { dao.saveIfRevision(row("a", icsUid = "other"), null) } }
        assertNull(dao.find("b"))
        assertEquals("same", dao.find("a")!!.icsUid)
    }

    @Test
    fun cancelMarksTheAppointmentAndKeepsItInTheList(): Unit = runBlocking {
        val id = created()
        assertEquals(AppointmentSaveResult.Saved(id, 2), repo.cancel(id, 1))
        val a = repo.observe(id).first()!!
        assertEquals(AppointmentStatus.CANCELLED, a.status)
        assertEquals(AppointmentSaveResult.Changed, repo.cancel(id, 1))
        assertEquals(AppointmentStatus.CANCELLED, repo.update(id, 2, draft()).let { repo.observe(id).first()!!.status })
    }

    @Test
    fun searchIgnoresCaseAndAccentsBothWays(): Unit = runBlocking {
        created(draft(reason = "Consulta de cardiologia").copy(provider = "Dra. Mónica", place = "Clínica São João", prepNotes = "jejum de 8 horas"))
        created(draft(timed(minute = 700), reason = "Other"))
        listOf("cardiologia", "CARDIOLOGIA", "monica", "Mónica", "clinica sao", "São JOÃO", "jejum", "cons").forEach {
            assertEquals(it, 1, repo.observeList(it).first().size)
        }
        assertEquals(0, repo.observeList("dentista").first().size)
        assertEquals(2, repo.observeList("   ").first().size)
        assertEquals(0, repo.observeList("\"; DROP").first().size)
    }

    @Test
    fun searchFollowsEditsAndDeletes(): Unit = runBlocking {
        val id = created(draft(reason = "Ortopedia"))
        assertEquals(1, repo.observeList("ortopedia").first().size)
        repo.update(id, 1, draft(reason = "Dermatologia"))
        assertEquals(0, repo.observeList("ortopedia").first().size)
        assertEquals(1, repo.observeList("dermatologia").first().size)
        assertTrue(database.appointmentDeletion().delete(id))
        assertEquals(0, repo.observeList("dermatologia").first().size)
        database.openHelper.writableDatabase.execSQL("INSERT INTO appointment_fts(appointment_fts) VALUES('integrity-check')")
    }

    @Test
    fun bucketsSplitAtNowAndOrderByStart(): Unit = runBlocking {
        clock = Instant.parse("2026-05-04T12:00:00Z").toEpochMilli()
        val later = created(draft(timed(LocalDate.of(2026, 5, 20), 600)))
        val soon = created(draft(timed(LocalDate.of(2026, 5, 5), 600)))
        val old = created(draft(timed(LocalDate.of(2026, 4, 1), 600)))
        val older = created(draft(timed(LocalDate.of(2026, 3, 1), 600)))
        val buckets = repo.observeBuckets("", lisbon).first()
        assertEquals(listOf(soon, later), buckets.upcoming.map { it.id })
        assertEquals(listOf(old, older), buckets.past.map { it.id })
        assertEquals(listOf(older, old, soon, later), repo.observeList().first().map { it.id })
        assertEquals(listOf(soon), repo.observeBuckets("check", lisbon).first().upcoming.map { it.id }.take(1))
    }

    @Test
    fun aRowThisBuildCannotReadIsLeftOutOfListsAndNotFoundForEdits(): Unit = runBlocking {
        val dao = database.appointmentDao()
        val good = created()
        val bad = listOf(
            row("zone").copy(zoneId = "Mars/Base"),
            row("status").copy(status = "DONE"),
            row("mask").copy(shareMask = 16),
            row("reminder").copy(reminderMinutes = 15),
            row("half").copy(durationMinutes = null),
            row("half2").copy(startMinute = null),
            row("day").copy(startEpochDay = Long.MAX_VALUE),
        )
        bad.forEach { dao.saveIfRevision(it, null) }
        assertEquals(listOf(good), repo.observeList().first().map { it.id })
        assertEquals(AppointmentSaveResult.NotFound, repo.update("status", 1, draft()))
        assertNull(repo.observe("zone").first())
    }

    @Test
    fun aWriteAfterTheVaultIsCancelledIsLockedAndWritesNothing(): Unit = runBlocking {
        val own = SupervisorJob()
        val locked = AppointmentRepository(database, Vault(CoroutineScope(own + Dispatchers.IO)))
        own.cancel()
        assertEquals(AppointmentSaveResult.Locked, locked.create(draft()))
        assertEquals(emptyList<Any>(), repo.observeList().first())
    }

    @Test
    fun deleteRemovesTheEventRowFirstAndTheLinkWhileTheRecordStays(): Unit = runBlocking {
        val id = created()
        val link = records.saveFromAppointment(RecordDraft("Visit", 20_000), id) as VisitSaveResult.Saved
        database.appointmentEventDao().insert(event(id))
        assertTrue(database.appointmentDeletion().delete(id))
        assertNull(database.appointmentEventDao().find(id))
        assertNull(repo.observeAppointmentOf(link.id).first())
        assertNotNull(records.observeRecord(link.id).first())
        assertFalse(database.appointmentDeletion().delete(id))
    }

    private fun event(id: String, state: String = "PENDING_INSERT") = AppointmentEventEntity(
        id, state, "ev-uid", "old1,old2", 7, "fp", null, null, null, 1, 2, false, "Europe/Lisbon", "h1", "h2", 0, 10,
    )

    @Test
    fun anEventRowRoundTripsEveryColumnIncludingTheWrittenTimezone(): Unit = runBlocking {
        val id = created()
        val dao = database.appointmentEventDao()
        val full = AppointmentEventEntity(
            id, "LINKED", "ev-uid", "old1,old2", 7, "fp", 99, "sync", 3, 1_000, 2_000, true, "UTC", "wh", "ch", 5, 10,
        )
        dao.insert(full)
        assertEquals(full, dao.find(id))
        assertEquals(full, dao.observe(id).first())
        assertEquals("UTC", dao.find(id)!!.writtenTimezone)
        assertNull(dao.find("none"))
    }

    @Test
    fun eventStateMovesOnlyByCompareAndSetAndNoticesKeepTheirBits(): Unit = runBlocking {
        val id = created()
        val dao = database.appointmentEventDao()
        dao.insert(event(id))
        assertEquals(0, dao.transition(id, "LINKED", "GONE", 20))
        assertEquals(1, dao.transition(id, "PENDING_INSERT", "LINKED", 20))
        assertEquals(0, dao.transition(id, "PENDING_INSERT", "LINKED", 30))
        assertEquals(20L, dao.find(id)!!.changedAt)
        assertEquals(0, dao.setNotices(id, "GONE", 3, 40))
        assertEquals(1, dao.setNotices(id, "LINKED", 1 or 4, 40))
        assertEquals(5, dao.find(id)!!.notices)
        assertEquals(1, dao.setNotices(id, "LINKED", 2, 50))
        assertEquals(2, dao.find(id)!!.notices)
    }

    @Test
    fun anEventNeedsItsAppointmentAndHasOneRowPerAppointment(): Unit = runBlocking {
        val dao = database.appointmentEventDao()
        assertThrows(SQLiteConstraintException::class.java) { runBlocking { dao.insert(event("orphan")) } }
        val id = created()
        dao.insert(event(id))
        assertThrows(SQLiteConstraintException::class.java) { runBlocking { dao.insert(event(id, "LINKED")) } }
        // The key has no cascade: the appointment cannot go while its calendar copy's row exists.
        assertThrows(SQLiteConstraintException::class.java) { database.openHelper.writableDatabase.execSQL("DELETE FROM appointment WHERE id = '$id'") }
    }

    @Test
    fun theCalendarSettingIsOneRowThatDefaultsOff(): Unit = runBlocking {
        val dao = database.calendarSettingDao()
        assertNull(dao.get())
        dao.upsert(CalendarSettingEntity())
        assertFalse(dao.get()!!.directEnabled)
        val chosen = CalendarSettingEntity(directEnabled = true, calendarId = 4, accountType = "LOCAL", accountName = "synthetic", ownerAccount = "synthetic", calendarName = "n", calendarDisplayName = "Synthetic")
        dao.upsert(chosen)
        assertEquals(chosen, dao.get())
        assertEquals(chosen, dao.observe().first())
        assertEquals(
            1,
            database.openHelper.writableDatabase.query("SELECT COUNT(*) FROM calendar_setting").use {
                it.moveToFirst()
                it.getInt(0)
            },
        )
    }

    @Test
    fun aVisitRecordIsSavedAndLinkedInOneStepBothWays(): Unit = runBlocking {
        val id = created()
        val appointment = repo.observe(id).first()!!
        val result = records.saveFromAppointment(VisitRecord.draftFor(appointment, "Visit"), id) as VisitSaveResult.Saved
        assertEquals(result.id, repo.observeRecordOf(id).first())
        assertEquals(id, repo.observeAppointmentOf(result.id).first())
        assertEquals("Synthetic check-up", records.observeRecord(result.id).first()!!.title)
    }

    @Test
    fun aSecondVisitRecordIsSavedWithoutALinkAndTheFirstLinkStays(): Unit = runBlocking {
        val id = created()
        val first = records.saveFromAppointment(RecordDraft("One", 20_000), id) as VisitSaveResult.Saved
        val second = records.saveFromAppointment(RecordDraft("Two", 20_000), id) as VisitSaveResult.SavedWithoutLink
        assertNotNull(records.observeRecord(second.id).first())
        assertEquals(first.id, repo.observeRecordOf(id).first())
        assertNull(repo.observeAppointmentOf(second.id).first())
    }

    @Test
    fun aVisitRecordForADeletedAppointmentIsStillSaved(): Unit = runBlocking {
        val result = records.saveFromAppointment(RecordDraft("Orphan visit", 20_000), "gone")
        assertTrue(result is VisitSaveResult.SavedWithoutLink)
        assertNotNull(records.observeRecord((result as VisitSaveResult.SavedWithoutLink).id).first())
    }

    @Test
    fun anInvalidVisitDraftWritesNothing(): Unit = runBlocking {
        val id = created()
        assertEquals(VisitSaveResult.Invalid(setOf(RecordIssue.TITLE_EMPTY)), records.saveFromAppointment(RecordDraft("", 20_000), id))
        assertNull(repo.observeRecordOf(id).first())
    }

    @Test
    fun deletingTheRecordCascadesTheLinkAndKeepsTheAppointmentAndOneRecordHasOneLink(): Unit = runBlocking {
        val id = created()
        val saved = records.saveFromAppointment(RecordDraft("Visit", 20_000), id) as VisitSaveResult.Saved
        val other = created(draft(timed(minute = 700)))
        assertThrows(SQLiteConstraintException::class.java) {
            runBlocking { database.appointmentRecordDao().insert(AppointmentRecordEntity(other, saved.id)) }
        }
        assertTrue(records.deleteRecord(saved.id))
        assertNull(repo.observeRecordOf(id).first())
        assertNotNull(repo.observe(id).first())
    }
}
