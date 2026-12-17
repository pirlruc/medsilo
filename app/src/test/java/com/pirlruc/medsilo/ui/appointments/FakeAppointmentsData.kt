package com.pirlruc.medsilo.ui.appointments

import com.pirlruc.medsilo.data.AppointmentSaveResult
import com.pirlruc.medsilo.domain.appointment.Appointment
import com.pirlruc.medsilo.domain.appointment.AppointmentDraft
import com.pirlruc.medsilo.domain.appointment.AppointmentStatus
import com.pirlruc.medsilo.domain.appointment.AppointmentTime
import com.pirlruc.medsilo.domain.appointment.AppointmentTimes
import com.pirlruc.medsilo.domain.appointment.AppointmentValidator
import com.pirlruc.medsilo.domain.appointment.EventShare
import com.pirlruc.medsilo.domain.appointment.ReminderChoice
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onSubscription

/** Synthetic appointments only: no real person, doctor or place. */
internal object AppointmentSamples {
    val LISBON: ZoneId = ZoneId.of("Europe/Lisbon")
    val SAO_PAULO: ZoneId = ZoneId.of("America/Sao_Paulo")
    val TODAY: LocalDate = LocalDate.of(2026, 12, 15)

    /** 2026-12-15 12:00 in Lisbon (UTC+0 in winter). */
    val NOW: Instant = Instant.parse("2026-12-15T12:00:00Z")

    fun uuid(n: Int): String = "00000000-0000-4000-8000-%012x".format(n)

    val UPCOMING_ID = uuid(0xa1)
    val PAST_ID = uuid(0xa2)
    val CANCELLED_ID = uuid(0xa3)
    val ALL_DAY_ID = uuid(0xa4)
    val OTHER_ZONE_ID = uuid(0xa5)

    fun timed(
        id: String,
        date: LocalDate,
        minute: Int,
        reason: String? = "Synthetic check-up",
        provider: String? = "Dr. Example",
        place: String? = "Example Clinic",
        notes: String? = null,
        zone: ZoneId = LISBON,
        status: AppointmentStatus = AppointmentStatus.PLANNED,
        duration: Int = 30,
        reminder: ReminderChoice = ReminderChoice.NONE,
    ) = Appointment(
        id = id,
        icsUid = "ics-$id",
        time = AppointmentTime.Timed(date, minute, duration, zone),
        reason = reason,
        provider = provider,
        place = place,
        prepNotes = notes,
        status = status,
        share = EventShare(),
        reminder = reminder,
        revision = 1,
        createdAt = 1L,
        updatedAt = 1L,
    )

    val upcoming = timed(UPCOMING_ID, TODAY.plusDays(1), 600, notes = "Bring the synthetic test results.")
    val past = timed(PAST_ID, TODAY.minusDays(3), 540, reason = "Synthetic follow-up", provider = "Example Health Centre", place = null)
    val cancelled = timed(CANCELLED_ID, TODAY.plusDays(5), 900, reason = "Synthetic eye exam", status = AppointmentStatus.CANCELLED)
    val allDay = timed(ALL_DAY_ID, TODAY.plusDays(2), 0, reason = "Synthetic vaccination day", provider = null, place = "Example Pharmacy")
        .copy(time = AppointmentTime.AllDay(TODAY.plusDays(2), LISBON))
    val otherZone = timed(OTHER_ZONE_ID, TODAY.plusDays(9), 840, reason = "Synthetic consult abroad", zone = SAO_PAULO, place = null)
}

/** A clock that only moves when the test says so. [tick] makes every open screen split again. */
internal class FakeAppointmentClock(var instant: Instant = AppointmentSamples.NOW, var deviceZone: ZoneId = AppointmentSamples.LISBON) : AppointmentClock {
    private val ticks = MutableSharedFlow<Unit>(extraBufferCapacity = 8)

    override fun now(): Instant = instant

    override fun zone(): ZoneId = deviceZone

    override fun ticks(): Flow<Unit> = ticks.onSubscription { emit(Unit) }

    fun tick() {
        ticks.tryEmit(Unit)
    }
}

/** In-memory [AppointmentsData] with switches for every outcome the screens handle. Synthetic data only. */
internal class FakeAppointmentsData : AppointmentsData {
    val appointments = MutableStateFlow<List<Appointment>>(emptyList())
    val links = MutableStateFlow<Map<String, String>>(emptyMap())
    val directMode = MutableStateFlow(false)
    val queries = mutableListOf<String>()
    val created = mutableListOf<AppointmentDraft>()
    val updated = mutableListOf<Triple<String, Int, AppointmentDraft>>()
    val cancelled = mutableListOf<Pair<String, Int>>()
    val deleted = mutableListOf<String>()

    /** Forced results; null runs the in-memory behaviour. */
    var saveResult: AppointmentSaveResult? = null
    var deleteResult: DeleteOutcome? = null
    var deleteAnywayResult: DeleteOutcome? = null
    val deletedAnyway = mutableListOf<String>()
    override val calendar = FakeAppointmentCalendar(this)
    var failRead: Throwable? = null
    var failWrite: Throwable? = null

    /** Held by a write until completed, so a test can see the busy state or lock the vault meanwhile. */
    var gate: CompletableDeferred<Unit>? = null
    private var ids = 0xc00
    private val vaultWatchers = mutableListOf<() -> Unit>()

    /** Watchers not yet fired or disposed. */
    val watchers: Int get() = vaultWatchers.size

    /** What a lock does to the real repository: every pending `onVaultClosed` action runs, once. */
    fun closeVault() {
        val pending = vaultWatchers.toList()
        vaultWatchers.clear()
        pending.forEach { it() }
    }

    internal fun <T> guarded(source: Flow<T>): Flow<T> = flow {
        failRead?.let { throw it }
        source.collect { emit(it) }
    }

    override fun observeList(text: String): Flow<List<Appointment>> = guarded(
        appointments.map { list ->
            val words = text.trim().lowercase()
            list.filter { words.isEmpty() || listOfNotNull(it.reason, it.provider, it.place, it.prepNotes).any { field -> words in field.lowercase() } }
        },
    ).also { queries += text }

    override fun observe(id: String): Flow<Appointment?> = guarded(appointments.map { list -> list.firstOrNull { it.id == id } })

    override fun observeRecordOf(appointmentId: String): Flow<String?> = guarded(links.map { it[appointmentId] })

    override fun observeLinked(): Flow<Set<String>> = guarded(links.map { it.keys })

    override fun observeDirectMode(): Flow<Boolean> = guarded(directMode)

    private suspend fun write(): AppointmentSaveResult? {
        gate?.await()
        failWrite?.let { throw it }
        return saveResult
    }

    override suspend fun create(draft: AppointmentDraft): AppointmentSaveResult {
        write()?.let { return it }
        created += draft
        val id = AppointmentSamples.uuid(ids++)
        appointments.value = appointments.value + stored(id, 1, AppointmentStatus.PLANNED, draft)
        return AppointmentSaveResult.Saved(id, 1)
    }

    override suspend fun update(id: String, expectedRevision: Int, draft: AppointmentDraft): AppointmentSaveResult {
        write()?.let { return it }
        updated += Triple(id, expectedRevision, draft)
        val current = appointments.value.firstOrNull { it.id == id } ?: return AppointmentSaveResult.NotFound
        if (current.revision != expectedRevision) return AppointmentSaveResult.Changed
        appointments.value = appointments.value.map { if (it.id == id) stored(id, expectedRevision + 1, it.status, draft) else it }
        return AppointmentSaveResult.Saved(id, expectedRevision + 1)
    }

    override suspend fun cancel(id: String, expectedRevision: Int): AppointmentSaveResult {
        write()?.let { return it }
        cancelled += id to expectedRevision
        val current = appointments.value.firstOrNull { it.id == id } ?: return AppointmentSaveResult.NotFound
        if (current.revision != expectedRevision) return AppointmentSaveResult.Changed
        appointments.value = appointments.value.map {
            if (it.id == id) it.copy(status = AppointmentStatus.CANCELLED, revision = expectedRevision + 1) else it
        }
        return AppointmentSaveResult.Saved(id, expectedRevision + 1)
    }

    override suspend fun delete(id: String): DeleteOutcome {
        gate?.await()
        failWrite?.let { throw it }
        deleted += id
        deleteResult?.let { return it }
        return remove(id)
    }

    override suspend fun deleteAnyway(id: String): DeleteOutcome {
        gate?.await()
        failWrite?.let { throw it }
        deletedAnyway += id
        deleteAnywayResult?.let { return it }
        return remove(id)
    }

    private fun remove(id: String): DeleteOutcome {
        val existed = appointments.value.any { it.id == id }
        appointments.value = appointments.value.filterNot { it.id == id }
        links.value = links.value - id
        return if (existed) DeleteOutcome.DELETED else DeleteOutcome.MISSING
    }

    override fun observeVisitOf(recordId: String): Flow<Appointment?> = guarded(
        combine(links, appointments) { links, list -> links.entries.firstOrNull { it.value == recordId }?.key?.let { id -> list.firstOrNull { it.id == id } } },
    )

    private fun stored(id: String, revision: Int, status: AppointmentStatus, draft: AppointmentDraft): Appointment {
        val clean = AppointmentValidator.clean(draft)
        return Appointment(
            id, "ics-$id", AppointmentTimes.resolve(clean.time).wall, clean.reason, clean.provider, clean.place, clean.prepNotes,
            status, clean.share, clean.reminder, revision, 1L, 2L,
        )
    }

    override fun onVaultClosed(action: () -> Unit): DisposableHandle {
        var done = false
        val once = {
            if (!done) {
                done = true
                action()
            }
        }
        vaultWatchers += once
        return DisposableHandle { vaultWatchers.remove(once) }
    }
}
