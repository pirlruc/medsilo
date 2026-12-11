package com.pirlruc.medsilo.reminder

import android.app.AlarmManager
import android.content.Context
import android.os.Build

/**
 * Sets the one reminder alarm. Exact (`setExactAndAllowWhileIdle`) only while the exact-alarm permission is granted
 * (always below API 31), falling back to inexact on a `SecurityException`. Beside every exact alarm it arms an inexact
 * backup with its own request code for the same instant: revoking the permission kills the process and cancels only the
 * exact alarm, and nothing re-arms until a process starts, so the surviving backup is what wakes the app to re-arm
 * (T0, item 2). Inexact alarms fire at the end of their window (0.75 of the time ahead, at most 1 h), so a reminder can
 * arrive up to about an hour after the set time when the permission is off; that delay is accepted and documented, not
 * chased with chained wake-ups, which would add wake-ups without making the window any shorter.
 */
internal class AlarmScheduler(private val context: Context) : ReminderAlarms {
    private val manager: AlarmManager = context.getSystemService(AlarmManager::class.java)

    override fun set(atMs: Long?) {
        val primary = ReminderIntents.alarm(context, ReminderIds.ALARM_PRIMARY)
        val backup = ReminderIntents.alarm(context, ReminderIds.ALARM_BACKUP)
        if (atMs == null) {
            manager.cancel(primary)
            manager.cancel(backup)
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || manager.canScheduleExactAlarms()) {
            try {
                manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, primary)
                manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, backup)
                return
            } catch (_: SecurityException) {
                // The permission was revoked between the check and the call: use the inexact path below.
                manager.cancel(primary)
            }
        }
        manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, primary)
        manager.cancel(backup)
    }

    override fun retryInexact(atMs: Long) {
        manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, ReminderIntents.alarm(context, ReminderIds.ALARM_BACKUP))
    }
}
