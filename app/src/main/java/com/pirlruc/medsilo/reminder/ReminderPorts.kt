package com.pirlruc.medsilo.reminder

import com.pirlruc.medsilo.domain.medication.DoseSlot
import com.pirlruc.medsilo.domain.reminder.RefillKey

/** Notification channel ids, request codes and the notification id hash. Neutral on purpose: listeners and `dumpsys` see them. */
internal object ReminderIds {
    const val CHANNEL_DOSE: String = "r1"
    const val CHANNEL_REFILL: String = "r2"

    /** Request code of the alarm that is exact when the permission allows it. */
    const val ALARM_PRIMARY: Int = 1

    /** Request code of the inexact backup armed beside an exact alarm, and of the read-failure retry. */
    const val ALARM_BACKUP: Int = 2

    /** Tag and id of the one "restore reminders" notice; the tag cannot be an alias (aliases are hex). */
    const val NOTICE_TAG: String = "rx"
    const val NOTICE_ID: Int = 1

    private const val ID_MODULUS = 1_000_000_000

    /** A stable id for a dose notification, at most nine digits so it fits a content link. */
    fun dose(slot: DoseSlot): Int = hash("d:${slot.scheduleId}/${slot.epochDay}/${slot.minute}")

    /** A stable id for a refill notification. */
    fun refill(key: RefillKey): Int = hash("r:${key.medicationId}/${key.instantMs}")

    private fun hash(text: String): Int = (text.hashCode() and Int.MAX_VALUE) % ID_MODULUS
}

/** The alarm side of the engine. Calls arrive with the engine's monitor held. */
internal interface ReminderAlarms {
    /** Arms the next alarm at [atMs] (exact when allowed, always with an inexact backup beside it), or clears both for null. */
    fun set(atMs: Long?)

    /** Arms only the inexact backup at [atMs], leaving the primary alarm as it is. */
    fun retryInexact(atMs: Long)
}

/** The notification side of the engine. Calls arrive with the engine's monitor held. */
internal interface ReminderPresenter {
    /** Shows the generic dose reminder; [actions] false leaves Taken, Skip and Snooze off (the queue was full). */
    fun dose(alias: String, slot: DoseSlot, actions: Boolean)

    /** Shows the generic refill reminder. */
    fun refill(key: RefillKey)

    /** Shows the one "open the app to restore reminders" notice. */
    fun restoreNotice()

    /** Removes the reminder of one slot. */
    fun cancel(alias: String, slot: DoseSlot)

    /** Removes every notification whose tag is [alias]. */
    fun cancelAll(alias: String)
}
