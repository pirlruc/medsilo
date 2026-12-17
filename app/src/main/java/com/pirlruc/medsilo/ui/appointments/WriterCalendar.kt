package com.pirlruc.medsilo.ui.appointments

import com.pirlruc.medsilo.calendar.CalendarInfo
import com.pirlruc.medsilo.calendar.CalendarPort
import com.pirlruc.medsilo.calendar.CalendarPortException
import com.pirlruc.medsilo.calendar.CalendarResult
import com.pirlruc.medsilo.calendar.CalendarRows
import com.pirlruc.medsilo.calendar.CalendarWriter
import com.pirlruc.medsilo.calendar.GuardedCalendarPort
import com.pirlruc.medsilo.data.AppointmentRepository
import com.pirlruc.medsilo.data.Vault
import com.pirlruc.medsilo.data.local.CalendarSettingEntity
import com.pirlruc.medsilo.domain.appointment.AppointmentStatus
import com.pirlruc.medsilo.domain.appointment.CalendarBadge
import com.pirlruc.medsilo.domain.appointment.CalendarSection
import com.pirlruc.medsilo.domain.appointment.DirectGate
import com.pirlruc.medsilo.domain.appointment.EventLabels
import com.pirlruc.medsilo.domain.appointment.EventText
import com.pirlruc.medsilo.domain.appointment.LinkState
import com.pirlruc.medsilo.export.IcsExport
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * The screens' [AppointmentCalendar] over one session's [CalendarWriter]. It adds no calendar rule of its own: every
 * write is one writer call. Three pieces are thin glue the writer does not offer: [providerAvailable] asks the port
 * directly (read only, behind the permission), [confirmPending] is [CalendarWriter.remove] then [CalendarWriter.add], and
 * [removeAll] is [CalendarWriter.remove] for every appointment of the person. [exportIcs] writes through [IcsExport] with
 * the session's [scope] for the expiry timer, inside [vault] so a lock, eviction or person switch cancels it.
 */
internal class WriterCalendar(
    private val repository: AppointmentRepository,
    private val writer: CalendarWriter,
    port: CalendarPort,
    private val labels: () -> EventLabels,
    private val ics: IcsExport,
    private val scope: CoroutineScope,
    private val vault: Vault,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : AppointmentCalendar {
    private val port = GuardedCalendarPort(port)

    override fun labels(): EventLabels = labels.invoke()

    override fun observeSection(appointmentId: String): Flow<CalendarSection?> = writer.observeSection(appointmentId)

    override fun observeSetting(): Flow<CalendarSettingView> = writer.observeSetting().map(::viewOf)

    override suspend fun providerAvailable(): Boolean = withContext(io) {
        try {
            port.available()
        } catch (_: CalendarPortException) {
            // Without the permission or with a broken provider there is no storage to use; the screen says so.
            false
        }
    }

    override suspend fun ownedCalendars(): List<CalendarChoice> = writer.ownedCalendars().map(::choiceOf)

    override suspend fun reconcile(appointmentId: String): CalendarOutcome = outcomeOf(writer.reconcile(appointmentId))

    override fun observeBadges(): Flow<Map<String, CalendarBadge>> = combine(writer.observeLinks(), repository.observeList()) {
            links,
            list,
        ->
        val appointments = list.associateBy { it.id }
        links.mapNotNull { link ->
            // The text hash matters only to an add that has not reached the calendar yet.
            val hash = appointments[link.appointmentId]?.takeIf {
                link.state == LinkState.PENDING_INSERT
            }?.let { EventText.of(it, labels()).hash() }
            CalendarBadge.of(link, hash)?.let { link.appointmentId to it }
        }.toMap()
    }

    override suspend fun reconcileOpen(): Int {
        if (!writer.observeDirectMode().first()) return 0
        val ids = writer.observeLinks().first().filter { it.state.managesEvent }.map { it.appointmentId }
        // Each call is the detail's own path: the writer's queue skips a row already being reconciled, and its mutex
        // runs one operation at a time. The outcome shows in the rows and the detail, so it is not kept here.
        ids.forEach { writer.reconcile(it) }
        // Only when there is one: the call takes the writer's lock, which a detail may hold mid-reconcile.
        if (writer.observeLeftovers().first().isNotEmpty()) writer.reconcileLeftovers()
        return ids.size
    }

    override suspend fun add(appointmentId: String, acceptedHash: String): CalendarOutcome =
        outcomeOf(writer.add(appointmentId, acceptedHash))

    override suspend fun markHandedOff(appointmentId: String, acceptedHash: String): CalendarOutcome =
        outcomeOf(writer.markHandedOff(appointmentId, acceptedHash))

    override suspend fun onSaved(appointmentId: String): CalendarOutcome = outcomeOf(writer.onSaved(appointmentId))

    override suspend fun confirmUpdate(appointmentId: String, acceptedHash: String): CalendarOutcome =
        outcomeOf(writer.confirmUpdate(appointmentId, acceptedHash))

    override suspend fun confirmPending(appointmentId: String, acceptedHash: String): CalendarOutcome {
        val removed = outcomeOf(writer.remove(appointmentId))
        if (!clearsTheWay(removed)) return removed
        return keepingCopyNote(removed, outcomeOf(writer.add(appointmentId, acceptedHash)))
    }

    private fun clearsTheWay(removed: CalendarOutcome): Boolean =
        removed is CalendarOutcome.Removed && removed.failed == 0 || removed == CalendarOutcome.Done || removed == CalendarOutcome.NotFound

    /** A copy the person edited in the calendar app is left (B1); a successful add must not hide that. */
    private fun keepingCopyNote(removed: CalendarOutcome, added: CalendarOutcome): CalendarOutcome =
        if (removed is CalendarOutcome.Removed && removed.extraCopies > 0 && added == CalendarOutcome.Done) {
            CalendarOutcome.Removed(removed.extraCopies, 0)
        } else {
            added
        }

    override suspend fun remove(appointmentId: String): CalendarOutcome = outcomeOf(writer.remove(appointmentId))

    override suspend fun tryAgain(appointmentId: String): CalendarOutcome = outcomeOf(writer.tryAgain(appointmentId))

    override fun observeLeftovers(): Flow<List<LeftoverView>> = writer.observeLeftovers().map { rows ->
        rows.map { link ->
            val written = link.written
            LeftoverView(
                key = checkNotNull(link.eventUid),
                eventId = link.eventId,
                startMs = written?.startMs,
                allDay = written?.allDay == true,
                timezone = written?.timezone,
                stillThere = link.state == LinkState.STILL_IN_CALENDAR,
            )
        }
    }

    override suspend fun tryAgainLeftover(key: String): CalendarOutcome = outcomeOf(writer.tryAgainLeftover(key))

    override suspend fun setDirectEnabled(on: Boolean): CalendarOutcome = outcomeOf(writer.setDirectEnabled(on))

    override suspend fun chooseCalendar(calendarId: Long): CalendarOutcome {
        val calendar = writer.ownedCalendars().firstOrNull { it.id == calendarId } ?: return CalendarOutcome.NotFound
        return outcomeOf(writer.chooseCalendar(calendar))
    }

    override suspend fun removeAll(): RemoveAllReport {
        var report = RemoveAllReport(0, 0, 0, 0)
        for (appointment in repository.observeList().first()) {
            report = when (val outcome = outcomeOf(writer.remove(appointment.id))) {
                is CalendarOutcome.Removed -> report.copy(
                    removed = report.removed + (if (outcome.failed + outcome.waiting + outcome.stillThere == 0) 1 else 0),
                    waiting = report.waiting + outcome.waiting,
                    stillThere = report.stillThere + outcome.stillThere,
                    failed = report.failed + outcome.failed,
                    extraCopies = report.extraCopies + outcome.extraCopies,
                )
                is CalendarOutcome.NotReady -> if (outcome.gate == DirectGate.DIRECT_OFF) {
                    report.copy(updatesOff = report.updatesOff + 1)
                } else {
                    report.copy(notReady = report.notReady + 1)
                }
                CalendarOutcome.Failed, CalendarOutcome.Busy -> report.copy(failed = report.failed + 1)
                CalendarOutcome.Locked -> return report
                else -> report
            }
        }
        return report
    }

    override suspend fun exportIcs(appointmentId: String, acceptedHash: String): ShareResult {
        val appointment =
            repository.observe(appointmentId).first()?.takeIf { it.status == AppointmentStatus.PLANNED } ?: return ShareResult.Failed
        val shown = labels()
        if (EventText.of(appointment, shown).hash() != acceptedHash) return ShareResult.TextChanged
        return vault.inVaultCancellable {
            withContext(io) {
                try {
                    ShareResult.Made(ics.export(appointment, shown, scope))
                } catch (_: IOException) {
                    // Nothing is left behind (a write after the session ended is refused); the screen says the file could not be made.
                    ShareResult.Failed
                }
            }
        }
    }

    companion object {
        fun viewOf(setting: CalendarSettingEntity?): CalendarSettingView = CalendarSettingView(
            directEnabled = setting?.directEnabled == true,
            calendarId = setting?.calendarId,
            displayName = setting?.calendarDisplayName,
            accountName = setting?.accountName,
            onPhoneOnly = setting?.accountType == CalendarInfo.LOCAL,
            fingerprint = CalendarRows.fingerprintOf(setting),
        )

        fun choiceOf(info: CalendarInfo): CalendarChoice =
            CalendarChoice(info.id, info.displayName, info.accountName, info.onPhoneOnly, info.fingerprint)

        fun outcomeOf(result: CalendarResult): CalendarOutcome = when (result) {
            CalendarResult.Done, is CalendarResult.Deleted -> CalendarOutcome.Done
            is CalendarResult.Removed -> CalendarOutcome.Removed(result.extraCopies, result.failed, result.waiting, result.stillThere)
            is CalendarResult.NotReady -> CalendarOutcome.NotReady(result.gate)
            CalendarResult.NeedsConfirmation -> CalendarOutcome.NeedsConfirmation
            CalendarResult.NotFound -> CalendarOutcome.NotFound
            CalendarResult.Busy, CalendarResult.Quiesced -> CalendarOutcome.Busy
            is CalendarResult.Failed -> CalendarOutcome.Failed
            CalendarResult.Locked -> CalendarOutcome.Locked
        }

        /** How a writer delete reads on the detail: [DeleteOutcome.CALENDAR_BLOCKED] offers "Delete anyway". */
        fun deleteOf(result: CalendarResult): DeleteOutcome = when (result) {
            is CalendarResult.Deleted -> DeleteOutcome.DELETED
            CalendarResult.NotFound -> DeleteOutcome.MISSING
            is CalendarResult.NotReady, is CalendarResult.Failed, is CalendarResult.Removed -> DeleteOutcome.CALENDAR_BLOCKED
            else -> DeleteOutcome.NOT_DONE
        }
    }
}
