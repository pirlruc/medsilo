package com.pirlruc.medsilo.ui.appointments

import android.net.Uri
import com.pirlruc.medsilo.domain.appointment.CalendarBadge
import com.pirlruc.medsilo.domain.appointment.CalendarSection
import com.pirlruc.medsilo.domain.appointment.EventLabels
import com.pirlruc.medsilo.export.ExportFiles
import com.pirlruc.medsilo.export.ExportName
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

/** In-memory [AppointmentCalendar]: every call is recorded and answers what the test set. Synthetic data only. */
internal class FakeAppointmentCalendar(private val data: FakeAppointmentsData) : AppointmentCalendar {
    val labels = EventLabels("Appointment", "With:")
    val section = MutableStateFlow<CalendarSection?>(CalendarSection(CalendarSection.Kind.NOT_ADDED))
    val setting = MutableStateFlow(CalendarSettingView())
    val calls = mutableListOf<String>()

    /** The hashes the screens passed, in order. */
    val hashes = mutableListOf<String>()
    var outcome: CalendarOutcome = CalendarOutcome.Done
    var savedOutcome: CalendarOutcome = CalendarOutcome.Done
    var available = true
    var calendars = listOf(SYNTHETIC, LOCAL)
    var report = RemoveAllReport(2, 0, 0, 0)

    /** Null makes the export fail; [exportOk] sets one (it needs Robolectric for the [Uri]). */
    var export: ExportFiles.Export? = null

    fun exportOk() {
        export = ExportFiles.Export(File("event.ics"), Uri.parse("content://test/event.ics"), ExportName.EVENT)
    }
    var failWrite: Throwable? = null

    /** Held by a write until completed, so a test can see the working state. */
    var gate: CompletableDeferred<Unit>? = null

    override fun labels(): EventLabels = labels

    /** Makes the section and setting reads fail, while the appointment itself still reads. */
    var failSection: Throwable? = null

    private fun <T> failing(source: Flow<T>): Flow<T> = flow {
        failSection?.let { throw it }
        emitAll(data.guarded(source))
    }

    override fun observeSection(appointmentId: String): Flow<CalendarSection?> = failing(section)

    override fun observeSetting(): Flow<CalendarSettingView> = failing(setting)

    override suspend fun providerAvailable(): Boolean = record("available") { available }

    override suspend fun ownedCalendars(): List<CalendarChoice> = record("owned") { calendars }

    override suspend fun reconcile(appointmentId: String): CalendarOutcome = record("reconcile") { CalendarOutcome.Done }

    /** The list's badges; the test sets them. */
    val badges = MutableStateFlow<Map<String, CalendarBadge>>(emptyMap())

    override fun observeBadges(): Flow<Map<String, CalendarBadge>> = failing(badges)

    override suspend fun reconcileOpen(): Int = record("reconcileOpen") { badges.value.size }

    override suspend fun add(appointmentId: String, acceptedHash: String): CalendarOutcome = record("add", acceptedHash) { outcome }

    override suspend fun markHandedOff(appointmentId: String, acceptedHash: String): CalendarOutcome = record("handedOff", acceptedHash) { outcome }

    override suspend fun onSaved(appointmentId: String): CalendarOutcome = record("saved") { savedOutcome }

    override suspend fun confirmUpdate(appointmentId: String, acceptedHash: String): CalendarOutcome = record("update", acceptedHash) { outcome }

    override suspend fun confirmPending(appointmentId: String, acceptedHash: String): CalendarOutcome = record("pending", acceptedHash) { outcome }

    override suspend fun remove(appointmentId: String): CalendarOutcome = record("remove") { outcome }

    override suspend fun setDirectEnabled(on: Boolean): CalendarOutcome = record("direct=$on") {
        setting.value = setting.value.copy(directEnabled = on)
        outcome
    }

    override suspend fun chooseCalendar(calendarId: Long): CalendarOutcome = record("choose=$calendarId") {
        calendars.firstOrNull { it.id == calendarId }?.let {
            setting.value = setting.value.copy(calendarId = it.id, displayName = it.displayName, accountName = it.accountName, fingerprint = it.fingerprint)
        }
        outcome
    }

    /** The leftovers the test sets. */
    val leftovers = MutableStateFlow<List<LeftoverView>>(emptyList())

    override suspend fun tryAgain(appointmentId: String): CalendarOutcome = record("tryAgain") { outcome }

    override fun observeLeftovers(): Flow<List<LeftoverView>> = failing(leftovers)

    override suspend fun tryAgainLeftover(key: String): CalendarOutcome = record("tryAgainLeftover=$key") { outcome }

    override suspend fun removeAll(): RemoveAllReport = record("removeAll") { report }

    /** The hashes the share path passed, in order. */
    val shareHashes = mutableListOf<String>()

    /** Makes the share path answer that the text is not what the person accepted. */
    var shareTextChanged = false

    override suspend fun exportIcs(appointmentId: String, acceptedHash: String): ShareResult = record("export") {
        shareHashes += acceptedHash
        val made = export
        when {
            shareTextChanged -> ShareResult.TextChanged
            made != null -> ShareResult.Made(made)
            else -> ShareResult.Failed
        }
    }

    private suspend fun <T> record(name: String, hash: String? = null, answer: () -> T): T {
        calls += name
        hash?.let { hashes += it }
        gate?.await()
        failWrite?.let { throw it }
        return answer()
    }

    companion object {
        val SYNTHETIC = CalendarChoice(7, "Synthetic", "synthetic@example.invalid", false, "fp-synthetic")
        val LOCAL = CalendarChoice(9, "Phone calendar", "synthetic", true, "fp-local")
    }
}
