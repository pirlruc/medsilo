package com.pirlruc.medsilo.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.util.TimeZone

/**
 * Re-arms after the events that cancel or move alarms: boot, app update, time-zone and clock changes, and a change of
 * the exact-alarm permission. Not exported; the system delivers these (T0 proved all five on a device). Any other action
 * is ignored, and no extra is read. A zone or clock change first resets the cached default zone.
 */
class SystemEventReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action !in ACTIONS) return
        if (action == Intent.ACTION_TIMEZONE_CHANGED || action == Intent.ACTION_TIME_CHANGED) TimeZone.setDefault(null)
        val services = ReminderEntry.services(context)
        val pending: PendingResult? = goAsync()
        services.runForReceiver(finish = { pending?.finish() }) { services.reconcileNow() }
    }

    internal companion object {
        /** The five actions the manifest declares; the manifest tests and `check-merged-manifest.py` pin the same set. */
        val ACTIONS: Set<String> = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_TIME_CHANGED,
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED",
        )
    }
}
