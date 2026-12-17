package com.pirlruc.medsilo.calendar

import com.pirlruc.medsilo.data.Vault
import com.pirlruc.medsilo.data.committed
import com.pirlruc.medsilo.data.local.AppointmentEventEntity
import com.pirlruc.medsilo.data.local.AppointmentMapper
import com.pirlruc.medsilo.data.local.CalendarLeftoverEntity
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
import com.pirlruc.medsilo.domain.appointment.Presence
import com.pirlruc.medsilo.domain.appointment.ProbeStep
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
    private val leftovers = database.calendarLeftoverDao()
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

    private companion object {
        /** States whose removal was started: a probe decides what is next. */
        val REMOVING = setOf(LinkState.PENDING_DELETE, LinkState.STILL_IN_CALENDAR)
    }

    private data class ProviderFacts(val available: Boolean = true, val fingerprintMatches: Boolean = true)

    // Setting and state for the screens

    /** Whether this person keeps calendar events up to date: the setting and Android's permission together (F9). */
    fun observeDirectMode(): Flow<Boolean> = settings.observe().map { it?.directEnabled == true && permission.granted() }

    /** This person's calendar setting, or null before any is stored. */
    fun observeSetting(): Flow<CalendarSettingEntity?> = settings.observe()

    /** Every stored link of this person, read only: the list's badges and which rows a list-open reconcile visits. */
    fun observeLinks(): Flow<List<CalendarLink>> = events.observeAll().map { rows -> rows.mapNotNull(CalendarLinkMapper::toDomain) }

    /**
     * Events whose appointment was deleted before their removal was confirmed, still tracked. Each is a link with an empty
     * [CalendarLink.appointmentId]; its identity is [CalendarLink.eventUid]. State is `PENDING_DELETE` or `STILL_IN_CALENDAR`.
     */
    fun observeLeftovers(): Flow<List<CalendarLink>> = leftovers.observeAll().map { rows -> rows.mapNotNull(CalendarLinkMapper::toDomain) }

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

    /**
     * Removes the event from the calendar: the linked event and exact copies of it. The link is forgotten only when a
     * probe that also sees soft-deleted rows finds nothing; until then it stays `PENDING_DELETE`. Anything else is left and counted.
     */
    suspend fun remove(appointmentId: String): CalendarResult = serialized {
        val entity = events.find(appointmentId) ?: return@serialized CalendarResult.NotFound
        val gate = gateOf(settings.get())
        when {
            entity.state == LinkState.GONE.code -> forgetLink(entity)
            !(CalendarLinkMapper.toDomain(entity)?.state?.managesEvent ?: false) -> CalendarResult.NotFound
            gate != DirectGate.OPEN -> CalendarResult.NotReady(gate)
            // Probe only: a stuck link makes no more writes, so "Remove all" reports it as still there.
            LinkState.fromCode(entity.state) in REMOVING -> checkDelete(trackOf(entity))
            else -> removeLocked(entity)
        }
    }

    /**
     * "Try again" for a link in `STILL_IN_CALENDAR`: allows one more delete. A row the person edited since it came back is
     * never deleted (it stays `STILL_IN_CALENDAR` with the changed notice).
     */
    suspend fun tryAgain(appointmentId: String): CalendarResult = serialized {
        val entity = events.find(appointmentId) ?: return@serialized CalendarResult.NotFound
        val gate = gateOf(settings.get())
        when {
            entity.state != LinkState.STILL_IN_CALENDAR.code -> CalendarResult.NotFound
            gate != DirectGate.OPEN -> CalendarResult.NotReady(gate)
            events.beginDelete(appointmentId, entity.state, LinkState.PENDING_DELETE.code, 1, nowMs()) == 0 -> CalendarResult.Busy
            else -> checkDelete(trackOf(entity.copy(state = LinkState.PENDING_DELETE.code, deleteTries = 1)))
        }
    }

    /** [tryAgain] for a leftover, identified by [eventUid] (see [observeLeftovers]). */
    suspend fun tryAgainLeftover(eventUid: String): CalendarResult = serialized {
        val row = leftovers.find(eventUid) ?: return@serialized CalendarResult.NotFound
        val gate = gateOf(settings.get())
        when {
            row.state != LinkState.STILL_IN_CALENDAR.code -> CalendarResult.NotFound
            gate != DirectGate.OPEN -> CalendarResult.NotReady(gate)
            leftovers.move(eventUid, row.state, LinkState.PENDING_DELETE.code, 1, nowMs()) == 0 -> CalendarResult.Busy
            else -> checkDelete(trackOf(row.copy(state = LinkState.PENDING_DELETE.code, deleteTries = 1)))
        }
    }

    /** Probes every leftover once (see [reconcile]). Nothing happens while the gate is closed. */
    suspend fun reconcileLeftovers(): CalendarResult = serialized {
        if (gateOf(settings.get()) != DirectGate.OPEN) return@serialized CalendarResult.Done
        leftovers.all().forEach { checkDelete(trackOf(it)) }
        CalendarResult.Done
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
     * the calendar step. When the removal is not confirmed yet (waiting for sync, or it came back), the event's identity moves
     * to `calendar_leftover` in that transaction and reconcile keeps probing it.
     */
    suspend fun forgetAndDelete(appointmentId: String, anyway: Boolean = false): CalendarResult = serialized {
        val entity = events.find(appointmentId)
        val link = entity?.let(CalendarLinkMapper::toDomain)
        if (entity == null || link == null || anyway || !link.state.managesEvent) {
            return@serialized deleteAppointment(appointmentId, 0, null)
        }
        val gate = gateOf(settings.get())
        if (gate != DirectGate.OPEN) return@serialized CalendarResult.NotReady(gate)
        val settled = removeBeforeDelete(entity, link)
        when {
            settled.failed > 0 -> CalendarResult.Removed(settled.extraCopies, settled.failed)
            settled.presence == Presence.ABSENT -> deleteAppointment(appointmentId, settled.extraCopies, null)
            else -> deleteAppointment(appointmentId, settled.extraCopies, leftoverOf(settled))
        }
    }

    private suspend fun deleteAppointment(id: String, extra: Int, leftover: CalendarLeftoverEntity?): CalendarResult = when {
        leftover == null -> if (deletion.delete(id)) CalendarResult.Deleted(extra) else CalendarResult.NotFound
        deletion.deleteKeeping(id, leftover) -> CalendarResult.Deleted(extra, leftover = true)
        else -> CalendarResult.NotFound
    }

    /** What [removeBeforeDelete] saw: the link as it stands, the probe's [presence] and the [failed] and [extraCopies] counts. */
    private data class Settled(val link: CalendarLink, val presence: Presence, val failed: Int, val extraCopies: Int)

    /**
     * A link that still manages a live event is recorded `PENDING_DELETE` (one try) and deleted; a link already removing or
     * stuck is only probed (no more writes). The probe also records the sync id.
     */
    private suspend fun removeBeforeDelete(entity: AppointmentEventEntity, link: CalendarLink): Settled {
        val tracked = if (link.state == LinkState.PENDING_DELETE || link.state == LinkState.STILL_IN_CALENDAR) {
            link
        } else {
            events.beginDelete(entity.appointmentId, entity.state, LinkState.PENDING_DELETE.code, 1, nowMs())
            hook.at(CalendarPoints.BEFORE_DELETE)
            link.copy(state = LinkState.PENDING_DELETE, deleteTries = 1)
        }
        if (tracked === link) {
            val seen = CalendarReaper.probe(port, tracked)
            return Settled(tracked.copy(syncId = seen.syncId ?: tracked.syncId), seen.presence, 0, 0).also {
                recordSync(trackOf(entity), seen.syncId)
            }
        }
        val reaped = reap(tracked)
        reaped.syncId?.let { events.recordSyncId(entity.appointmentId, it) }
        return Settled(
            tracked.copy(syncId = reaped.syncId ?: tracked.syncId),
            reaped.presence ?: Presence.LIVE_EXACT,
            reaped.failed,
            reaped.extraCopies,
        )
    }

    private fun leftoverOf(settled: Settled): CalendarLeftoverEntity? {
        val link = settled.link
        val next = when (CalendarPlan.afterProbe(link, settled.presence)) {
            ProbeStep.STUCK, ProbeStep.STUCK_CHANGED -> LinkState.STILL_IN_CALENDAR
            else -> link.state
        }
        return CalendarLinkMapper.leftoverOf(link, next, nowMs())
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

    /** Records `PENDING_DELETE` with one try, deletes by the one rule, probes, and settles by [CalendarPlan.afterProbe]. */
    private suspend fun removeLocked(entity: AppointmentEventEntity): CalendarResult {
        if (events.beginDelete(entity.appointmentId, entity.state, LinkState.PENDING_DELETE.code, 1, nowMs()) == 0) {
            return CalendarResult.Busy
        }
        hook.at(CalendarPoints.BEFORE_DELETE)
        return deleteAndSettle(trackOf(entity.copy(state = LinkState.PENDING_DELETE.code, deleteTries = 1)))
    }

    /** Where one removal is stored: an appointment's link row or a leftover row. Every change is a compare-and-set. */
    private class Tracked(
        val link: CalendarLink,
        val forget: suspend () -> Unit,
        val stick: suspend (changed: Boolean) -> Unit,
        val commitTry: suspend () -> Boolean,
        val recordSync: suspend (String) -> Unit,
    )

    private fun trackOf(entity: AppointmentEventEntity): Tracked {
        val link = checkNotNull(CalendarLinkMapper.toDomain(entity))
        val id = entity.appointmentId
        return Tracked(
            link,
            forget = { events.deleteIf(id, link.state.code) },
            stick = { changed -> events.stick(id, changed, nowMs()) },
            commitTry = { events.commitTry(id, link.deleteTries, nowMs()) > 0 },
            recordSync = { events.recordSyncId(id, it) },
        )
    }

    private fun trackOf(row: CalendarLeftoverEntity): Tracked {
        val link = checkNotNull(CalendarLinkMapper.toDomain(row))
        val uid = row.eventUid
        return Tracked(
            link,
            forget = { leftovers.deleteIf(uid, link.state.code) },
            stick = { _ ->
                leftovers.move(uid, LinkState.PENDING_DELETE.code, LinkState.STILL_IN_CALENDAR.code, link.deleteTries, nowMs())
            },
            commitTry = { leftovers.commitTry(uid, link.deleteTries, nowMs()) > 0 },
            recordSync = { leftovers.recordSyncId(uid, it) },
        )
    }

    private suspend fun recordSync(tracked: Tracked, syncId: String?) {
        if (syncId != null) tracked.recordSync(syncId)
    }

    private suspend fun recordSync(entity: AppointmentEventEntity, syncId: String?) = recordSync(trackOf(entity), syncId)

    /**
     * Probes (deleted rows included) and acts: forget when confirmed gone, wait while soft-deleted, delete once more while
     * tries remain, otherwise give up as `STILL_IN_CALENDAR`. A row the person edited is never deleted by a retry.
     */
    private suspend fun checkDelete(tracked: Tracked): CalendarResult {
        val seen = CalendarReaper.probe(port, tracked.link)
        recordSync(tracked, seen.syncId)
        if (CalendarPlan.afterProbe(tracked.link, seen.presence) != ProbeStep.DELETE) return settle(tracked, seen.presence, 0)
        if (!tracked.commitTry()) return CalendarResult.Busy
        hook.at(CalendarPoints.BEFORE_DELETE)
        val counted = tracked.link.copy(deleteTries = tracked.link.deleteTries + 1)
        return deleteAndSettle(Tracked(counted, tracked.forget, tracked.stick, tracked.commitTry, tracked.recordSync))
    }

    /** Deletes by the one rule, probes, and settles; a delete that did not take waits for the next reconcile for its retry. */
    private suspend fun deleteAndSettle(tracked: Tracked): CalendarResult {
        val reaped = reap(tracked.link)
        if (reaped.failed > 0) return CalendarResult.Removed(0, reaped.failed)
        recordSync(tracked, reaped.syncId)
        return settle(tracked, checkNotNull(reaped.presence), reaped.extraCopies)
    }

    /** [CalendarReaper.remove] with a pause point between the delete and the probe; a provider failure counts once. */
    private suspend fun reap(link: CalendarLink): ReapResult = try {
        val done = CalendarReaper.delete(port, link)
        hook.at(CalendarPoints.AFTER_DELETE)
        CalendarReaper.settled(done, CalendarReaper.probe(port, link))
    } catch (_: CalendarPortException) {
        ReapResult(0, 1, 0)
    }

    private suspend fun settle(tracked: Tracked, presence: Presence, extraCopies: Int): CalendarResult {
        when (CalendarPlan.afterProbe(tracked.link, presence)) {
            ProbeStep.FORGET -> tracked.forget()
            ProbeStep.STUCK -> tracked.stick(false)
            ProbeStep.STUCK_CHANGED -> tracked.stick(true)
            ProbeStep.WAIT, ProbeStep.DELETE, ProbeStep.NOTHING -> Unit
        }
        val live = presence == Presence.LIVE_EXACT || presence == Presence.LIVE_CHANGED
        return CalendarResult.Removed(
            extraCopies = extraCopies,
            failed = 0,
            waiting = if (presence == Presence.SOFT_DELETED) 1 else 0,
            stillThere = if (live) 1 else 0,
        )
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
            ReconcileStep.CHECK_DELETE -> checkDelete(trackOf(entity))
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
