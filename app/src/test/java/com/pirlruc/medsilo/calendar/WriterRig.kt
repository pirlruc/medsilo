package com.pirlruc.medsilo.calendar

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.data.AppointmentRepository
import com.pirlruc.medsilo.data.AppointmentSaveResult
import com.pirlruc.medsilo.data.Vault
import com.pirlruc.medsilo.data.local.AppointmentEventEntity
import com.pirlruc.medsilo.data.local.MedsiloDatabase
import com.pirlruc.medsilo.domain.appointment.AppointmentDraft
import com.pirlruc.medsilo.domain.appointment.AppointmentTime
import com.pirlruc.medsilo.domain.appointment.EventLabels
import com.pirlruc.medsilo.domain.appointment.EventShare
import com.pirlruc.medsilo.domain.appointment.EventText
import com.pirlruc.medsilo.domain.appointment.LinkState
import com.pirlruc.medsilo.domain.appointment.ReminderChoice
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first

/** A process stand-in that dies at a [CalendarPoints] point, to prove the next reconcile repairs the half-done write. */
internal class Crash : RuntimeException("crash")

/** A real in-memory Room database, a fake calendar provider and a [CalendarWriter] over them. Synthetic data only. */
internal class WriterRig {
    val labels = EventLabels("Appointment", "With:")
    val port = FakeCalendarPort()
    var granted = true
    var clock = 1_000L
    private var uids = 0
    private var ids = 0

    /** What the writer's hook does at each point; tests replace it to crash or to hold the writer. */
    var atPoint: suspend (String) -> Unit = {}
    val job = SupervisorJob()
    val database: MedsiloDatabase = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext<Application>(),
        MedsiloDatabase::class.java,
    ).allowMainThreadQueries().build()
    val vault = Vault(CoroutineScope(job + Dispatchers.IO))
    val repo = AppointmentRepository(database, vault, nowMs = { clock }, newId = { "id-${ids++}" })
    val writer = newWriter(vault)
    val zone: ZoneId = ZoneId.of("Europe/Lisbon")

    fun newWriter(on: Vault, provider: CalendarPort = port): CalendarWriter = CalendarWriter(
        database,
        on,
        provider,
        { granted },
        { labels },
        { point -> atPoint(point) },
        nowMs = { clock++ },
        newUid = { "uid-${uids++}" },
    )

    fun close() {
        job.cancel()
        database.close()
    }

    fun timed(minute: Int = 600, day: LocalDate = LocalDate.of(2026, 5, 4)) = AppointmentTime.Timed(day, minute, 30, zone)

    fun allDay(day: LocalDate = LocalDate.of(2026, 5, 5)) = AppointmentTime.AllDay(day, zone)

    fun draft(time: AppointmentTime = timed(), share: EventShare = EventShare(), reminder: ReminderChoice = ReminderChoice.NONE) = AppointmentDraft(time, reason = "Synthetic check-up", provider = "Clinic A", place = "Room 2", prepNotes = "Bring nothing", share = share, reminder = reminder)

    suspend fun create(draft: AppointmentDraft = draft()): String = (repo.create(draft) as AppointmentSaveResult.Saved).id

    /** Turns direct mode on with the first synthetic calendar chosen. */
    suspend fun enable() {
        writer.setDirectEnabled(true)
        writer.chooseCalendar(port.calendars.first())
    }

    suspend fun hashOf(id: String): String = EventText.of(repo.observe(id).first()!!, labels).hash()

    suspend fun link(id: String): AppointmentEventEntity? = database.appointmentEventDao().find(id)

    suspend fun state(id: String): LinkState? = link(id)?.let { LinkState.fromCode(it.state) }

    /** Saves a new time for [id] (a time-only change), at its current revision. */
    suspend fun retime(id: String, minute: Int) {
        val current = repo.observe(id).first()!!
        repo.update(id, current.revision, draft(timed(minute), current.share, current.reminder))
    }

    /** Saves [share] for [id]: a change of the shared text. */
    suspend fun reshare(id: String, share: EventShare, reminder: ReminderChoice = ReminderChoice.NONE) {
        val current = repo.observe(id).first()!!
        repo.update(id, current.revision, draft(current.time, share, reminder))
    }

    /** Adds [id] with the hash of its current text. */
    suspend fun add(id: String): CalendarResult = writer.add(id, hashOf(id))
}
