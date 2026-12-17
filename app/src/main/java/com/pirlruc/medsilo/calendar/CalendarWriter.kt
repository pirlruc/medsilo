package com.pirlruc.medsilo.calendar

import com.pirlruc.medsilo.data.Vault
import com.pirlruc.medsilo.data.committed
import com.pirlruc.medsilo.data.local.AppointmentEventEntity
import com.pirlruc.medsilo.data.local.AppointmentMapper
import com.pirlruc.medsilo.data.local.CalendarLinkMapper
import com.pirlruc.medsilo.data.local.CalendarSettingEntity
import com.pirlruc.medsilo.data.local.MedsiloDatabase
import com.pirlruc.medsilo.domain.appointment.Appointment
import com.pirlruc.medsilo.domain.appointment.AppointmentStatus
import com.pirlruc.medsilo.domain.appointment.CalendarAccessRules
import com.pirlruc.medsilo.domain.appointment.CalendarLink
import com.pirlruc.medsilo.domain.appointment.CalendarPlan
import com.pirlruc.medsilo.domain.appointment.CalendarSection
import com.pirlruc.medsilo.domain.appointment.DirectGate
import com.pirlruc.medsilo.domain.appointment.EventLabels
import com.pirlruc.medsilo.domain.appointment.EventText
import com.pirlruc.medsilo.domain.appointment.LinkState
import com.pirlruc.medsilo.domain.appointment.Notices
import com.pirlruc.medsilo.domain.appointment.PushDecision
import com.pirlruc.medsilo.domain.appointment.ReconcileStep
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The only writer of `appointment_event` and `calendar_setting`, and the only code that changes events in the calendar
 * provider. One [Mutex] guards every operation of the session, so two screens cannot both insert, and a losing commit
 * deletes its own insert. A change of the provider is always recorded first (`PENDING_*`) and finished later by hidden id,
 * so a crash, lock or eviction at any point is repaired by the next [reconcile].
 *
 * Direct mode is: this person's setting is on, the calendar permission is granted, a calendar is chosen and it is still
 * the one that was chosen. Otherwise no provider call is made. Only consented text is ever written: a change of the shared
 * text waits for the person's confirmation. Edits made in the calendar app are shown (`CHANGED_IN_CALENDAR`), never copied
 * in. Nothing here logs; a failure is only a [CalendarResult] or a [CalendarPortException.Kind].
 */
internal class CalendarWriter(
    private val database: MedsiloDatabase,
    private val vault: Vault,
    provider: CalendarPort,
    private val permission: CalendarPermission,
    private val labels: () -> EventLabels,
    private val hook: CalendarHook = CalendarHook.NONE,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val newUid: () -> String = { UUID.randomUUID().toString() },
) {
    private val port = GuardedCalendarPort(provider)
    private val events = database.appointmentEventDao()
    private val settings = database.calendarSettingDao()
    private val appointments = database.appointmentDao()
    private val deletion = database.appointmentDeletion()
    private val resolver = CalendarResolver(port)
    private val mutex = Mutex()
    private val queued = ConcurrentHashMap.newKeySet<String>()

    @Volatile
    private var quiesced = false

    /**
     * What the gate last learned from the provider, for [observeSection]; the first answer is read at the first operation.
     * It is a flow so an open detail re-reads its section when a reconcile finds the calendar gone or changed.
     */
    private val lastProvider = MutableStateFlow(ProviderFacts())

    private data class ProviderFacts(val available: Boolean = true, val fingerprintMatches: Boolean = true)

    // Setting and state for the screens

    /** Whether this person keeps calendar events up to date: the setting and Android's permission together (F9). */
    fun observeDirectMode(): Flow<Boolean> = settings.observe().map { it?.directEnabled == true && permission.granted() }

    /** This person's calendar setting, or null before any is stored. */
    fun observeSetting(): Flow<CalendarSettingEntity?> = settings.observe()

    /** Every stored link of this person, read only: the list's badges and which rows a list-open reconcile visits. */
    fun observeLinks(): Flow<List<CalendarLink>> = events.observeAll().map { rows -> rows.mapNotNull(CalendarLinkMapper::toDomain) }

    /** The detail screen's calendar section for [appointmentId], from the stored link, the setting and the permission. */
    fun observeSection(appointmentId: String): Flow<CalendarSection?> =
        combine(appointments.observe(appointmentId), events.observe(appointmentId), settings.observe(), lastProvider) {
                row,
                event,
                setting,
                provider,
            ->
            val appointment = row?.let(AppointmentMapper::toDomain) ?: return@combine null
            val link = event?.let(CalendarLinkMapper::toDomain)
            val gate = CalendarAccessRules.gate(
                directEnabled = setting?.directEnabled == true,
                permissionGranted = permission.granted(),
                calendarChosen = setting?.calendarId != null,
                providerAvailable = { provider.available },
                fingerprintMatches = { provider.fingerprintMatches },
            )
            CalendarSection.of(link, gate, appointment.revision, EventText.of(appointment, labels()).hash())
        }

    // Quiesce

    /** Waits for the operation in flight, then refuses new work until the token is resumed. */
    suspend fun quiesce(): QuiesceToken {
        mutex.withLock { quiesced = true }
        return QuiesceToken { quiesced = false }
    }

    // Settings

    /** Turns this person's calendar updates on or off. Off stops every provider call for this person at once. */
    suspend fun setDirectEnabled(on: Boolean): CalendarResult = serialized {
        settings.upsert((settings.get() ?: CalendarSettingEntity()).copy(directEnabled = on))
        CalendarResult.Done
    }

    /** The visible calendars this phone can fully manage, whoever owns the account (needs the permission). */
    suspend fun ownedCalendars(): List<CalendarInfo> = vault.inVault {
        try {
            port.ownedCalendars()
        } catch (_: CalendarPortException) {
            // Without the permission there is nothing to list; the gate says why.
            emptyList()
        }
    }

    /** Stores [calendar] as the target of new events. It must be one of [ownedCalendars]. Existing events stay where they are. */
    suspend fun chooseCalendar(calendar: CalendarInfo): CalendarResult = serialized {
        if (calendar.id !in port.ownedCalendars().map { it.id }) return@serialized CalendarResult.NotFound
        val current = settings.get() ?: CalendarSettingEntity()
        settings.upsert(
            current.copy(
                calendarId = calendar.id,
                accountType = calendar.accountType,
                accountName = calendar.accountName,
                ownerAccount = calendar.ownerAccount,
                calendarName = calendar.name,
                calendarDisplayName = calendar.displayName,
            ),
        )
        CalendarResult.Done
    }

    // Operations

    /**
     * Adds [appointmentId] to the chosen calendar. [acceptedHash] is the hash of the text the person just read in the
     * warning; if the text is not that, nothing is written and the answer is [CalendarResult.NeedsConfirmation].
     */
    suspend fun add(appointmentId: String, acceptedHash: String): CalendarResult = serialized { addLocked(appointmentId, acceptedHash) }

    /** Records that the calendar app was opened with this appointment. MedSilo cannot see whether it was saved. */
    suspend fun markHandedOff(appointmentId: String, acceptedHash: String): CalendarResult = serialized {
        val appointment = plannedAppointment(appointmentId) ?: return@serialized CalendarResult.NotFound
        val prior = events.find(appointmentId)
        if (prior != null && managed(prior)) return@serialized CalendarResult.Busy
        val row = CalendarRows.handedOff(appointment, acceptedHash, prior, nowMs())
        val stored = store(prior, row)
        if (stored) CalendarResult.Done else CalendarResult.Busy
    }

    /** Call after an appointment was saved: a time-only change is pushed at once, a text change waits for [confirmUpdate]. */
    suspend fun onSaved(appointmentId: String): CalendarResult = serialized {
        val entity = events.find(appointmentId)?.takeIf { it.state == LinkState.LINKED.code }
        val appointment = plannedAppointment(appointmentId)
        if (entity == null || appointment == null) return@serialized CalendarResult.Done
        val gate = gateOf(settings.get())
        if (gate != DirectGate.OPEN) return@serialized CalendarResult.NotReady(gate)
        val link = checkNotNull(CalendarLinkMapper.toDomain(entity))
        val hash = EventText.of(appointment, labels()).hash()
        if (CalendarPlan.pushDecision(link, hash) ==
            PushDecision.CONFIRM
        ) {
            CalendarResult.NeedsConfirmation
        } else {
            push(entity, appointment, hash)
        }
    }

    /** Pushes the current text after the person accepted [acceptedHash] in the warning, and remembers that consent. */
    suspend fun confirmUpdate(appointmentId: String, acceptedHash: String): CalendarResult = serialized {
        val entity = events.find(appointmentId)?.takeIf { it.state == LinkState.LINKED.code }
        val appointment = plannedAppointment(appointmentId)
        if (entity == null || appointment == null) return@serialized CalendarResult.NotFound
        val gate = gateOf(settings.get())
        when {
            gate != DirectGate.OPEN -> CalendarResult.NotReady(gate)
            EventText.of(appointment, labels()).hash() != acceptedHash -> CalendarResult.NeedsConfirmation
            else -> push(entity, appointment, acceptedHash)
        }
    }

    /** Removes the event from the calendar: the linked event and exact copies of it. Anything else is left and counted. */
    suspend fun remove(appointmentId: String): CalendarResult = serialized {
        val entity = events.find(appointmentId) ?: return@serialized CalendarResult.NotFound
        val gate = gateOf(settings.get())
        when {
            entity.state == LinkState.GONE.code -> forgetLink(entity)
            !(CalendarLinkMapper.toDomain(entity)?.state?.managesEvent ?: false) -> CalendarResult.NotFound
            gate != DirectGate.OPEN -> CalendarResult.NotReady(gate)
            else -> removeLocked(entity)
        }
    }

    /**
     * Brings the link of [appointmentId] up to date: finishes a pending insert or delete, finds the event again, flags what
     * changed in the calendar and removes exact copies. A second call for a row that is already queued does nothing.
     */
    suspend fun reconcile(appointmentId: String): CalendarResult {
        if (!queued.add(appointmentId)) return CalendarResult.Busy
        try {
            return serialized { reconcileLocked(appointmentId) }
        } finally {
            queued.remove(appointmentId)
        }
    }

    /**
     * Deletes [appointmentId]: first its event in the calendar by the one deletion rule, then the link and the appointment in
     * one transaction. When the event cannot be removed (access off, no provider) nothing is deleted, unless [anyway] skips
     * the calendar step.
     */
    suspend fun forgetAndDelete(appointmentId: String, anyway: Boolean = false): CalendarResult = serialized {
        val entity = events.find(appointmentId)
        var extra = 0
        if (entity != null && !anyway && CalendarLinkMapper.toDomain(entity)?.state?.managesEvent == true) {
            val gate = gateOf(settings.get())
            if (gate != DirectGate.OPEN) return@serialized CalendarResult.NotReady(gate)
            val removed = removeEvents(entity)
            if (removed.failed > 0) return@serialized CalendarResult.Removed(removed.extraCopies, removed.failed)
            extra = removed.extraCopies
        }
        if (deletion.delete(appointmentId)) CalendarResult.Deleted(extra) else CalendarResult.NotFound
    }

    // Add and push

    private suspend fun addLocked(appointmentId: String, acceptedHash: String): CalendarResult {
        val appointment = plannedAppointment(appointmentId) ?: return CalendarResult.NotFound
        val setting = settings.get()
        val gate = gateOf(setting)
        if (gate != DirectGate.OPEN || setting == null) return CalendarResult.NotReady(gate)
        val text = EventText.of(appointment, labels())
        val prior = events.find(appointmentId)
        return when {
            text.hash() != acceptedHash -> CalendarResult.NeedsConfirmation
            prior != null && managed(prior) -> CalendarResult.Busy
            else -> {
                val fields = CalendarRows.fieldsOf(appointment, labels())
                val pending = CalendarRows.pending(appointment, setting, fields, newUid(), acceptedHash, prior, nowMs())
                val stored = store(prior, pending)
                if (stored) insertEvent(pending, fields, prior) else CalendarResult.Busy
            }
        }
    }

    /** Inserts the event for a committed `PENDING_INSERT`, then commits `LINKED` from the read-back. */
    private suspend fun insertEvent(pending: AppointmentEventEntity, fields: EventFields, prior: AppointmentEventEntity?): CalendarResult {
        hook.at(CalendarPoints.AFTER_PENDING)
        val uid = checkNotNull(pending.eventUid)
        val eventId = try {
            port.insert(checkNotNull(pending.calendarId), fields, uid)
        } catch (error: CalendarPortException) {
            if (error.kind == CalendarPortException.Kind.REFUSED) revert(pending, prior)
            return CalendarResult.Failed(error.kind)
        }
        if (eventId == null) {
            revert(pending, prior)
            return CalendarResult.Failed(CalendarPortException.Kind.REFUSED)
        }
        hook.at(CalendarPoints.AFTER_INSERT)
        return commitInserted(pending, eventId, fields)
    }

    private suspend fun commitInserted(pending: AppointmentEventEntity, eventId: Long, fields: EventFields): CalendarResult {
        val uid = checkNotNull(pending.eventUid)
        if (fields.reminderMinutes != null) port.setReminder(eventId, fields.reminderMinutes)
        val back = port.readOwn(eventId, uid) ?: return CalendarResult.Done
        val linked = CalendarRows.linked(pending, back, checkNotNull(pending.writtenRevision), nowMs())
        if (!events.replaceIf(LinkState.PENDING_INSERT.code, linked)) {
            port.deleteOwn(eventId, uid)
            return CalendarResult.Busy
        }
        hook.at(CalendarPoints.AFTER_COMMIT)
        return CalendarResult.Done
    }

    /** Puts the row back the way it was before an add that the provider refused, so it is not retried for ever. */
    private suspend fun revert(pending: AppointmentEventEntity, prior: AppointmentEventEntity?) {
        if (prior ==
            null
        ) {
            events.deleteIf(pending.appointmentId, LinkState.PENDING_INSERT.code)
        } else {
            events.replaceIf(LinkState.PENDING_INSERT.code, prior)
        }
    }

    /** Writes [appointment]'s current values to the linked event, then stores the read-back and [consent]. */
    private suspend fun push(entity: AppointmentEventEntity, appointment: Appointment, consent: String): CalendarResult {
        val link = checkNotNull(CalendarLinkMapper.toDomain(entity))
        val resolution = resolver.resolve(link)
        val found = resolution.row ?: return markGone(entity, resolution.extraCopies)
        val fields = CalendarRows.fieldsOf(appointment, labels())
        if (resolver.update(resolution, link, fields) == 0) return CalendarResult.Busy
        hook.at(CalendarPoints.AFTER_UPDATE)
        val eventId = found.meta.eventId
        val uid = found.meta.eventUid ?: checkNotNull(link.eventUid)
        port.setReminder(eventId, fields.reminderMinutes)
        val back = port.readOwn(eventId, uid) ?: return markGone(entity, resolution.extraCopies)
        val base = resolver.linkedTo(entity, resolution)
        val notices = Notices.without(Notices.without(base.notices, Notices.CHANGED_IN_CALENDAR), Notices.ZONE_RULES_CHANGED)
        val row = CalendarRows.written(base.copy(consentedTextHash = consent, notices = notices), back, appointment.revision, nowMs())
        return if (events.replaceIf(LinkState.LINKED.code, row)) CalendarResult.Done else CalendarResult.Busy
    }

    private suspend fun markGone(entity: AppointmentEventEntity, extraCopies: Int): CalendarResult {
        events.replaceIf(entity.state, resolver.gone(entity, extraCopies, nowMs()))
        return CalendarResult.Done
    }

    // Remove and reconcile

    private suspend fun removeLocked(entity: AppointmentEventEntity): CalendarResult {
        val removed = removeEvents(entity)
        if (removed.failed == 0) events.deleteIf(entity.appointmentId, LinkState.PENDING_DELETE.code)
        return CalendarResult.Removed(removed.extraCopies, removed.failed)
    }

    /** Records `PENDING_DELETE`, then deletes by the one rule. A failure leaves the pending removal for the next reconcile. */
    private suspend fun removeEvents(entity: AppointmentEventEntity): ReapResult {
        if (entity.state != LinkState.PENDING_DELETE.code) {
            events.transition(entity.appointmentId, entity.state, LinkState.PENDING_DELETE.code, nowMs())
        }
        hook.at(CalendarPoints.BEFORE_DELETE)
        val link = checkNotNull(CalendarLinkMapper.toDomain(entity))
        return CalendarReaper.remove(port, link)
    }

    private suspend fun forgetLink(entity: AppointmentEventEntity): CalendarResult {
        events.deleteIf(entity.appointmentId, entity.state)
        return CalendarResult.Done
    }

    private suspend fun reconcileLocked(appointmentId: String): CalendarResult {
        val stored = events.find(appointmentId) ?: return CalendarResult.Done
        val appointment = appointments.find(appointmentId)?.let(AppointmentMapper::toDomain) ?: return CalendarResult.Done
        val gate = gateOf(settings.get())
        return markAccess(stored, gate)?.let { reconcileStep(it, gate, appointment) } ?: CalendarResult.Done
    }

    private suspend fun reconcileStep(entity: AppointmentEventEntity, gate: DirectGate, appointment: Appointment): CalendarResult {
        val link = CalendarLinkMapper.toDomain(entity) ?: return CalendarResult.Done
        val hash = EventText.of(appointment, labels()).hash()
        return when (CalendarPlan.reconcileStep(link, gate, hash)) {
            ReconcileStep.NOTHING -> if (gate == DirectGate.OPEN) CalendarResult.Done else CalendarResult.NotReady(gate)
            ReconcileStep.CONFIRM_TEXT -> CalendarResult.NeedsConfirmation
            ReconcileStep.FINISH_INSERT -> finishInsert(entity, link, appointment)
            ReconcileStep.FINISH_DELETE -> removeLocked(entity)
            ReconcileStep.RESOLVE -> resolveLinked(entity, link, appointment, hash)
        }
    }

    /** Sets the access-off notice while calendar updates are on but the permission is off, clears it otherwise; the row as it is now. */
    private suspend fun markAccess(entity: AppointmentEventEntity, gate: DirectGate): AppointmentEventEntity? {
        val off = gate == DirectGate.ACCESS_OFF
        val managed = LinkState.fromCode(entity.state)?.managesEvent == true
        if (!managed || Notices.has(entity.notices, Notices.ACCESS_OFF) == off) return entity
        events.changeNotices(
            entity.appointmentId,
            entity.state,
            set = if (off) Notices.ACCESS_OFF else 0,
            clear = if (off) 0 else Notices.ACCESS_OFF,
        )
        return events.find(entity.appointmentId)
    }

    /** A pending insert: a cancelled appointment is removed; otherwise adopt what is there by the adoption rule, or insert once. */
    private suspend fun finishInsert(entity: AppointmentEventEntity, link: CalendarLink, appointment: Appointment): CalendarResult {
        if (appointment.status != AppointmentStatus.PLANNED) return removeLocked(entity)
        val adoption = resolver.adopt(link)
        return when {
            adoption.row != null -> {
                val row = resolver.adopted(entity, adoption, nowMs())
                if (events.replaceIf(LinkState.PENDING_INSERT.code, row)) CalendarResult.Done else CalendarResult.Busy
            }
            adoption.sawOurs -> markGone(entity, adoption.extraCopies)
            else -> recoverInsert(entity, appointment)
        }
    }

    /**
     * Inserts once more for a pending insert that found nothing. The row first takes the values about to be written, so
     * that an interruption after the insert still finds an exact copy to adopt (a time-only edit may have come in between).
     * A refused insert leaves the link `GONE`, which keeps its retired hidden ids.
     */
    private suspend fun recoverInsert(entity: AppointmentEventEntity, appointment: Appointment): CalendarResult {
        val fields = CalendarRows.fieldsOf(appointment, labels())
        val intended = CalendarRows.intended(checkNotNull(entity.calendarId), fields)
        val current = CalendarRows.withIntended(entity, intended, appointment.revision)
        if (current != entity && !events.replaceIf(LinkState.PENDING_INSERT.code, current)) return CalendarResult.Busy
        return insertEvent(current, fields, prior = resolver.gone(current, 0, nowMs()))
    }

    private suspend fun resolveLinked(
        entity: AppointmentEventEntity,
        link: CalendarLink,
        appointment: Appointment,
        hash: String,
    ): CalendarResult {
        val resolution = resolver.resolve(link)
        if (resolution.row == null) return markGone(entity, resolution.extraCopies)
        val row = resolver.flagged(entity, link, resolution, appointment, nowMs())
        if (row != entity && !events.replaceIf(LinkState.LINKED.code, row)) return CalendarResult.Busy
        val stale = row.writtenRevision != appointment.revision && appointment.status == AppointmentStatus.PLANNED
        return if (stale &&
            CalendarPlan.pushDecision(link, hash) == PushDecision.AUTOMATIC
        ) {
            push(row, appointment, hash)
        } else {
            CalendarResult.Done
        }
    }

    // Plumbing

    private suspend fun plannedAppointment(id: String): Appointment? =
        appointments.find(id)?.let(AppointmentMapper::toDomain)?.takeIf { it.status == AppointmentStatus.PLANNED }

    private fun managed(row: AppointmentEventEntity): Boolean = LinkState.fromCode(row.state)?.managesEvent != false

    /** Inserts [row] when there was no earlier row, otherwise replaces [prior] only while it is still in the state it was read in. */
    private suspend fun store(prior: AppointmentEventEntity?, row: AppointmentEventEntity): Boolean {
        if (prior != null) return events.replaceIf(prior.state, row)
        events.insert(row)
        return true
    }

    /** The first reason that stops provider calls; it reaches the provider only when the setting and the permission allow. */
    private fun gateOf(setting: CalendarSettingEntity?): DirectGate {
        var available = true
        var matches = true
        val gate = CalendarAccessRules.gate(
            directEnabled = setting?.directEnabled == true,
            permissionGranted = permission.granted(),
            calendarChosen = setting?.calendarId != null,
            providerAvailable = { guardedAvailable().also { available = it } },
            fingerprintMatches = { guardedFingerprint(setting).also { matches = it } },
        )
        lastProvider.value = ProviderFacts(available, matches)
        return gate
    }

    private fun guardedAvailable(): Boolean = try {
        port.available()
    } catch (_: CalendarPortException) {
        false
    }

    private fun guardedFingerprint(setting: CalendarSettingEntity?): Boolean = try {
        val calendar = setting?.calendarId
        calendar != null && port.calendarFingerprint(calendar) == CalendarRows.fingerprintOf(setting)
    } catch (_: CalendarPortException) {
        false
    }

    /** One operation of the session at a time. A provider failure becomes [CalendarResult.Failed]; a closed vault [CalendarResult.Locked]. */
    private suspend fun serialized(block: suspend () -> CalendarResult): CalendarResult =
        database.committed(vault, CalendarResult.Locked, transaction = false) {
            mutex.withLock {
                if (quiesced) {
                    CalendarResult.Quiesced
                } else {
                    port.context = currentCoroutineContext()
                    try {
                        block()
                    } catch (error: CalendarPortException) {
                        CalendarResult.Failed(error.kind)
                    }
                }
            }
        }
}
