package com.pirlruc.medsilo.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * The alarm landing point. Not exported, not direct-boot aware, reads no extras: the intent is only a wake-up. The work
 * runs on the engine's worker under `goAsync`, so the main thread never touches the Keystore.
 */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val services = ReminderEntry.services(context)
        val pending: PendingResult? = goAsync()
        services.runForReceiver(finish = { pending?.finish() }) { services.reconcileNow() }
    }
}
