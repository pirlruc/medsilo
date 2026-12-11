package com.pirlruc.medsilo.reminder

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.domain.medication.DoseSlot
import com.pirlruc.medsilo.domain.reminder.ActionVerb
import com.pirlruc.medsilo.domain.reminder.RefillKey
import java.util.concurrent.TimeUnit

/**
 * The reminder notifications. They are generic on purpose: the title and text name no person, medicine, dose or count,
 * so the lock screen, a watch and any notification listener see only "a reminder is due". The tag is the person's
 * random alias, the id a stable hash of the slot, the channel ids neutral. Visibility is PRIVATE with a public version
 * that has no actions, the notification is local only (no watch bridging) and clears itself after 12 hours.
 *
 * Taken and Skip exist only on API 31+, where `setAuthenticationRequired(true)` makes the system ask for the device
 * unlock first; on API 26 to 30 only Snooze is offered. Only the final `notify` is gated on the notification state:
 * alarms are armed whether or not notifications are allowed.
 */
internal class ReminderNotifier(private val context: Context, private val sdk: Int = Build.VERSION.SDK_INT) : ReminderPresenter {
    private val manager: NotificationManager = context.getSystemService(NotificationManager::class.java)

    override fun dose(alias: String, slot: DoseSlot, actions: Boolean) {
        val id = ReminderIds.dose(slot)
        val builder = base(ReminderIds.CHANNEL_DOSE, alias, id, R.string.reminder_title, R.string.reminder_text)
        if (actions) {
            if (sdk >= ReminderServices.ACTIONS_API) {
                action(builder, alias, slot, ActionVerb.TAKEN, R.string.reminder_action_taken)
                action(builder, alias, slot, ActionVerb.SKIPPED, R.string.reminder_action_skip)
            }
            action(builder, alias, slot, ActionVerb.SNOOZE, R.string.reminder_action_snooze)
        }
        show(alias, id, builder.build(), ReminderIds.CHANNEL_DOSE)
    }

    override fun refill(key: RefillKey) {
        val id = ReminderIds.refill(key)
        show(
            key.alias,
            id,
            base(ReminderIds.CHANNEL_REFILL, key.alias, id, R.string.refill_title, R.string.refill_text).build(),
            ReminderIds.CHANNEL_REFILL,
        )
    }

    override fun restoreNotice() {
        ensureChannels()
        val builder = NotificationCompat.Builder(context, ReminderIds.CHANNEL_DOSE)
            .setSmallIcon(R.drawable.ic_medsilo)
            .setContentTitle(context.getString(R.string.reminder_restore_title))
            .setContentText(context.getString(R.string.reminder_restore_text))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setLocalOnly(true)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setTimeoutAfter(TIMEOUT_MS)
        show(ReminderIds.NOTICE_TAG, ReminderIds.NOTICE_ID, builder.build(), ReminderIds.CHANNEL_DOSE)
    }

    override fun cancel(alias: String, slot: DoseSlot) {
        manager.cancel(alias, ReminderIds.dose(slot))
    }

    override fun cancelAll(alias: String) {
        manager.activeNotifications.filter { it.tag == alias }.forEach { manager.cancel(alias, it.id) }
    }

    private fun base(channel: String, alias: String, id: Int, title: Int, text: Int): NotificationCompat.Builder {
        ensureChannels()
        val shown = context.getString(title)
        val body = context.getString(text)
        val public = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_medsilo)
            .setContentTitle(shown)
            .setContentText(body)
            .build()
        return NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_medsilo)
            .setContentTitle(shown)
            .setContentText(body)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .setLocalOnly(true)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setTimeoutAfter(TIMEOUT_MS)
            .setContentIntent(ReminderIntents.content(context, alias, id))
    }

    private fun action(builder: NotificationCompat.Builder, alias: String, slot: DoseSlot, verb: ActionVerb, label: Int) {
        val intent = ReminderIntents.action(context, alias, slot, verb) ?: return
        val action = NotificationCompat.Action.Builder(0, context.getString(label), intent)
        if (sdk >= ReminderServices.ACTIONS_API) action.setAuthenticationRequired(true)
        builder.addAction(action.build())
    }

    private fun show(tag: String, id: Int, notification: Notification, channel: String) {
        if (!allowed(channel)) return
        manager.notify(tag, id, notification)
    }

    /** True when the app's notifications (which includes the API 33 permission) and the channel are on. */
    private fun allowed(channel: String): Boolean =
        manager.areNotificationsEnabled() && manager.getNotificationChannel(channel)?.importance != NotificationManager.IMPORTANCE_NONE

    /** Creates both channels (idempotent). The reminder settings call it so the channel settings page exists early. */
    fun ensureChannels() {
        manager.createNotificationChannel(
            channel(ReminderIds.CHANNEL_DOSE, R.string.reminder_channel_doses, NotificationManager.IMPORTANCE_HIGH),
        )
        manager.createNotificationChannel(
            channel(ReminderIds.CHANNEL_REFILL, R.string.reminder_channel_refills, NotificationManager.IMPORTANCE_DEFAULT),
        )
    }

    private fun channel(id: String, name: Int, importance: Int): NotificationChannel =
        NotificationChannel(id, context.getString(name), importance).apply { lockscreenVisibility = Notification.VISIBILITY_PRIVATE }

    private companion object {
        val TIMEOUT_MS: Long = TimeUnit.HOURS.toMillis(12)
    }
}
