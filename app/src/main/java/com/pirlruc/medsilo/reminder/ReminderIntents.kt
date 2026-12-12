package com.pirlruc.medsilo.reminder

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import com.pirlruc.medsilo.MainActivity
import com.pirlruc.medsilo.domain.medication.DoseSlot
import com.pirlruc.medsilo.domain.reminder.ActionVerb
import com.pirlruc.medsilo.domain.reminder.ReminderUris

/**
 * Every PendingIntent the engine builds, and the only place they are built. All are immutable and explicit: they name
 * their component, carry no person id, and no component declares an intent filter for the private link schemes. Content
 * taps and actions are told apart by their data link (an alias plus a notification id or a slot), never by the request
 * code, so two links cannot collide into one PendingIntent.
 */
internal object ReminderIntents {
    /** The only extra the activity reads: the person's alias. */
    const val EXTRA_ALIAS: String = "alias"

    private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

    /** The alarm: explicit [AlarmReceiver], no data, no extras; [code] is [ReminderIds.ALARM_PRIMARY] or [ReminderIds.ALARM_BACKUP]. */
    fun alarm(context: Context, code: Int): PendingIntent =
        PendingIntent.getBroadcast(context, code, Intent(context, AlarmReceiver::class.java), FLAGS)

    /** The content tap of notification [notifId] of person [alias]; null when the link would be invalid. */
    fun content(context: Context, alias: String, notifId: Int): PendingIntent? = ReminderUris.open(alias, notifId)?.let { link ->
        val intent = Intent(context, MainActivity::class.java).setPackage(context.packageName).setData(link.toUri())
            .putExtra(EXTRA_ALIAS, alias)
        PendingIntent.getActivity(context, 0, intent, FLAGS)
    }

    /** A notification action for [slot] of person [alias]; null when the link would be invalid. */
    fun action(context: Context, alias: String, slot: DoseSlot, verb: ActionVerb): PendingIntent? =
        ReminderUris.action(alias, slot, verb)?.let { link ->
            PendingIntent.getBroadcast(context, 0, Intent(context, DoseActionReceiver::class.java).setData(link.toUri()), FLAGS)
        }
}
