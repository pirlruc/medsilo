package com.pirlruc.medsilo.calendar

import com.pirlruc.medsilo.domain.appointment.EventMeta
import com.pirlruc.medsilo.domain.appointment.EventRow
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive

/**
 * Wraps the real [CalendarPort] for the code that calls it from a coroutine. Provider calls block and do not see
 * cancellation, so every write first checks [context] is still active: a session that was closed makes no more provider
 * writes. Any other exception from the provider becomes [CalendarPortException.Kind.FAILED], so a caller only ever has to
 * handle [CalendarPortException]. A writer sets [context] at the start of each operation, while it holds its lock.
 */
internal class GuardedCalendarPort(private val delegate: CalendarPort, @Volatile var context: CoroutineContext = EmptyCoroutineContext) :
    CalendarPort {
    override fun available(): Boolean = call { delegate.available() }

    override fun ownedCalendars(): List<CalendarInfo> = call { delegate.ownedCalendars() }

    override fun insert(calendarId: Long, fields: EventFields, eventUid: String): Long? = write {
        delegate.insert(calendarId, fields, eventUid)
    }

    override fun readOwn(eventId: Long, eventUid: String): EventRow? = call { delegate.readOwn(eventId, eventUid) }

    override fun findOwn(eventUid: String, wantText: (EventMeta) -> Boolean): List<EventRow> = call { delegate.findOwn(eventUid, wantText) }

    override fun findBySyncId(syncId: String, calendarId: Long, wantText: (EventMeta) -> Boolean): List<EventRow> =
        call { delegate.findBySyncId(syncId, calendarId, wantText) }

    override fun probeOwn(eventId: Long, eventUid: String, wantText: (EventMeta) -> Boolean): EventRow? =
        call { delegate.probeOwn(eventId, eventUid, wantText) }

    override fun probeBySyncId(syncId: String, calendarId: Long, wantText: (EventMeta) -> Boolean): List<EventRow> =
        call { delegate.probeBySyncId(syncId, calendarId, wantText) }

    override fun probeByUid(eventUid: String, wantText: (EventMeta) -> Boolean): List<EventRow> =
        call { delegate.probeByUid(eventUid, wantText) }

    override fun calendarFingerprint(calendarId: Long): String? = call { delegate.calendarFingerprint(calendarId) }

    override fun updateOwn(eventId: Long, eventUid: String, fields: EventFields): Int = write {
        delegate.updateOwn(eventId, eventUid, fields)
    }

    override fun updateBySyncId(syncId: String, calendarId: Long, fields: EventFields): Int =
        write { delegate.updateBySyncId(syncId, calendarId, fields) }

    override fun deleteOwn(eventId: Long, eventUid: String): Int = write { delegate.deleteOwn(eventId, eventUid) }

    override fun deleteExact(meta: EventMeta): Int = write { delegate.deleteExact(meta) }

    override fun deleteBySyncId(syncId: String, calendarId: Long): Int = write { delegate.deleteBySyncId(syncId, calendarId) }

    override fun setReminder(eventId: Long, minutes: Int?) = write { delegate.setReminder(eventId, minutes) }

    private inline fun <T> write(block: () -> T): T {
        context.ensureActive()
        return call(block)
    }

    private inline fun <T> call(block: () -> T): T = try {
        block()
    } catch (error: CalendarPortException) {
        throw error
    } catch (error: CancellationException) {
        throw error
    } catch (_: RuntimeException) {
        throw CalendarPortException(CalendarPortException.Kind.FAILED)
    }
}
