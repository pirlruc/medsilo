package com.pirlruc.medsilo.calendar

import android.content.ContentUris
import android.content.Intent
import android.provider.CalendarContract
import android.provider.CalendarContract.Events
import com.pirlruc.medsilo.domain.appointment.Appointment
import com.pirlruc.medsilo.domain.appointment.AppointmentTime
import com.pirlruc.medsilo.domain.appointment.AppointmentTimes
import com.pirlruc.medsilo.domain.appointment.EventText
import com.pirlruc.medsilo.ui.records.launchExternal

/**
 * The hand-off: `ACTION_INSERT` into whatever calendar app the person chooses. It needs no permission and carries only the
 * text the person accepted in the warning. It never sets a hidden id or `CUSTOM_APP_*`, and it sets no reminder.
 */
internal object CalendarIntents {
    /** The insert intent for [appointment] with exactly [text]; location and description only when [text] has them. */
    fun insert(appointment: Appointment, text: EventText): Intent {
        val resolved = AppointmentTimes.resolve(appointment.time)
        val allDay = appointment.time is AppointmentTime.AllDay
        return Intent(Intent.ACTION_INSERT)
            .setData(Events.CONTENT_URI)
            .putExtra(Events.TITLE, text.title)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, resolved.startUtcMs)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, resolved.endUtcMs)
            .putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, allDay)
            .putExtra(Events.EVENT_TIMEZONE, if (allDay) "UTC" else appointment.time.zone.id)
            .putExtra(Events.ACCESS_LEVEL, Events.ACCESS_PRIVATE)
            .putExtra(Events.AVAILABILITY, Events.AVAILABILITY_BUSY)
            .apply {
                text.location?.let { putExtra(Events.EVENT_LOCATION, it) }
                text.description?.let { putExtra(Events.DESCRIPTION, it) }
            }
    }

    /**
     * The calendar app's view of provider event [eventId] (`ACTION_VIEW` on `Events.CONTENT_URI/<id>`), the documented
     * view intent. It carries the id only: no title, time or text.
     */
    fun view(eventId: Long): Intent = Intent(Intent.ACTION_VIEW).setData(ContentUris.withAppendedId(Events.CONTENT_URI, eventId))

    /**
     * Launches [intent] through [launchExternal], so the app does not relock while the calendar app is open. [noApp] runs
     * when no activity can handle it ("No calendar app found. Export the .ics file instead.").
     */
    fun send(intent: Intent, externalUi: (Boolean) -> Unit, launch: (Intent) -> Unit, noApp: () -> Unit) {
        launchExternal(externalUi, { launch(intent) }, noApp)
    }
}
