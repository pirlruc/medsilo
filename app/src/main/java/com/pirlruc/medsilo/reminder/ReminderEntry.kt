package com.pirlruc.medsilo.reminder

import android.content.Context
import com.pirlruc.medsilo.MedsiloApplication

/** How a receiver finds the engine: the application's container, or an engine a test installs. */
internal object ReminderEntry {
    @Volatile
    internal var override: ReminderServices? = null

    fun services(context: Context): ReminderServices = override ?: (context.applicationContext as MedsiloApplication).container.reminders
}
