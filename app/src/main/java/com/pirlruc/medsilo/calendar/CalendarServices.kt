package com.pirlruc.medsilo.calendar

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.domain.appointment.EventLabels

/** The calendar side of the app's composition root: the provider, the permission, the file reader and the debug hook. */
internal class CalendarServices(
    val port: CalendarPort,
    val permission: CalendarPermission,
    val reader: PersonDatabaseReader,
    val hook: CalendarHook,
    val labels: () -> EventLabels,
) {
    companion object {
        /** The production wiring. [defaultCalendarHook] is the one thing that differs between the debug and release builds. */
        fun production(application: Application): CalendarServices = CalendarServices(
            port = ContentResolverCalendar(application.contentResolver),
            permission = CalendarPermission {
                listOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR).all {
                    ContextCompat.checkSelfPermission(application, it) == PackageManager.PERMISSION_GRANTED
                }
            },
            reader = SqlCipherPersonDatabaseReader,
            hook = defaultCalendarHook(application),
            labels = {
                EventLabels(
                    title = application.getString(R.string.event_default_title),
                    providerPrefix = application.getString(R.string.event_provider_prefix),
                )
            },
        )
    }
}
