package com.pirlruc.medsilo.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.pirlruc.medsilo.domain.reminder.ReminderUri
import com.pirlruc.medsilo.domain.reminder.ReminderUris

/**
 * Taken, Skip and Snooze from a notification. Not exported; reads only the data link, which the total parser validates,
 * and no extras. The device-unlock gate is the notification action's `setAuthenticationRequired` (API 31+): this
 * receiver does not second-guess it with `KeyguardManager.isDeviceLocked`, which is still true at that instant (T0).
 * The outcome goes to the queue under the engine's monitor and is applied to the database at the next unlock.
 */
class DoseActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = ReminderUris.parse(intent.data?.toString()) as? ReminderUri.Action ?: return
        val services = ReminderEntry.services(context)
        val pending: PendingResult? = goAsync()
        services.runForReceiver(finish = { pending?.finish() }) { services.onAction(action) }
    }
}
