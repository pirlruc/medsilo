package com.pirlruc.medsilo.ui.appointments

import com.pirlruc.medsilo.calendar.CalendarWriter
import com.pirlruc.medsilo.data.AppointmentRepository
import com.pirlruc.medsilo.data.AppointmentSaveResult
import com.pirlruc.medsilo.domain.appointment.Appointment
import com.pirlruc.medsilo.domain.appointment.AppointmentDraft
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf

/**
 * What the appointment screens read and write. [RepositoryAppointments] is the production one; tests pass fakes. A view
 * model keeps the instance of its own session and never resolves another at save time.
 */
interface AppointmentsData {
    /** Every appointment matching [text] (all when it has no searchable word), by start. */
    fun observeList(text: String): Flow<List<Appointment>>

    /** One appointment, or null while it does not exist. */
    fun observe(id: String): Flow<Appointment?>

    /** The id of the record made from [appointmentId], or null. */
    fun observeRecordOf(appointmentId: String): Flow<String?>

    /** The ids of the appointments that have a visit record. */
    fun observeLinked(): Flow<Set<String>>

    /** Whether this person keeps calendar events up to date (direct mode). The event reminder choice shows only then. */
    fun observeDirectMode(): Flow<Boolean>

    suspend fun create(draft: AppointmentDraft): AppointmentSaveResult

    suspend fun update(id: String, expectedRevision: Int, draft: AppointmentDraft): AppointmentSaveResult

    suspend fun cancel(id: String, expectedRevision: Int): AppointmentSaveResult

    /** The appointment a visit record was made from, or null. */
    fun observeVisitOf(recordId: String): Flow<Appointment?>

    /** The calendar side of these appointments: link states, the setting, adds, updates, removals and the `.ics` file. */
    val calendar: AppointmentCalendar

    /**
     * Deletes the appointment, and first its event in the calendar when MedSilo keeps one. When that event cannot be
     * removed (access off, no calendar storage, a provider failure) nothing is deleted and the answer is
     * [DeleteOutcome.CALENDAR_BLOCKED].
     */
    suspend fun delete(id: String): DeleteOutcome

    /** Deletes the appointment and skips the calendar step ("Delete anyway"). An event MedSilo wrote stays in the calendar. */
    suspend fun deleteAnyway(id: String): DeleteOutcome

    /** Runs [action] once, off the main thread, when the vault closes or the handle is disposed. It must not block. */
    fun onVaultClosed(action: () -> Unit): DisposableHandle
}

/**
 * Forwards every call to one person's [AppointmentRepository], and the calendar parts to that session's [CalendarWriter]:
 * direct mode is the person's setting together with the permission, and a delete goes through
 * [CalendarWriter.forgetAndDelete] so the event leaves the calendar first.
 */
internal class RepositoryAppointments(
    private val repository: AppointmentRepository,
    private val writer: CalendarWriter,
    override val calendar: AppointmentCalendar,
) : AppointmentsData {
    override fun observeList(text: String): Flow<List<Appointment>> = repository.observeList(text)

    override fun observe(id: String): Flow<Appointment?> = repository.observe(id)

    override fun observeRecordOf(appointmentId: String): Flow<String?> = repository.observeRecordOf(appointmentId)

    override fun observeLinked(): Flow<Set<String>> = repository.observeLinkedIds()

    override fun observeDirectMode(): Flow<Boolean> = writer.observeDirectMode()

    override suspend fun create(draft: AppointmentDraft): AppointmentSaveResult = repository.create(draft)

    override suspend fun update(id: String, expectedRevision: Int, draft: AppointmentDraft): AppointmentSaveResult =
        repository.update(id, expectedRevision, draft)

    override suspend fun cancel(id: String, expectedRevision: Int): AppointmentSaveResult = repository.cancel(id, expectedRevision)

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observeVisitOf(recordId: String): Flow<Appointment?> =
        repository.observeAppointmentOf(recordId).flatMapLatest { id -> id?.let(repository::observe) ?: flowOf(null) }

    override suspend fun delete(id: String): DeleteOutcome = WriterCalendar.deleteOf(writer.forgetAndDelete(id))

    override suspend fun deleteAnyway(id: String): DeleteOutcome = WriterCalendar.deleteOf(writer.forgetAndDelete(id, anyway = true))

    override fun onVaultClosed(action: () -> Unit): DisposableHandle = repository.onVaultClosed(action)
}

/**
 * The clock of the appointment screens. Upcoming and past are decided from it at read time, and [ticks] makes an open
 * screen decide again, so an appointment moves to Past while the list is on screen.
 */
interface AppointmentClock {
    fun now(): Instant

    /** The device zone now; it can change while the app runs. */
    fun zone(): ZoneId

    /** Emits at once, then whenever the screens should split again. */
    fun ticks(): Flow<Unit>
}

/** The device clock, checked again every minute: the finest step an appointment time has. */
class SystemAppointmentClock(private val periodMs: Long = MINUTE_MS) : AppointmentClock {
    override fun now(): Instant = Instant.now()

    override fun zone(): ZoneId = ZoneId.systemDefault()

    override fun ticks(): Flow<Unit> = flow {
        while (true) {
            emit(Unit)
            delay(periodMs)
        }
    }

    private companion object {
        const val MINUTE_MS = 60_000L
    }
}
