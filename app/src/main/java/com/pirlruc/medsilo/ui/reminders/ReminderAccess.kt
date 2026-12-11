package com.pirlruc.medsilo.ui.reminders

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.net.toUri
import com.pirlruc.medsilo.reminder.ReminderIds
import com.pirlruc.medsilo.reminder.ReminderNotifier

/** Whether reminder notifications can be shown. */
enum class NotificationAccess {
    /** App notifications and the reminder channel are on. */
    ON,

    /** Off, and the system dialog can still ask for them (API 33 and later, not refused for good). */
    ASK,

    /** Off, and only the system settings can turn them on. */
    BLOCKED,
}

/** Whether reminders can be set for the exact minute. */
enum class ExactAccess {
    ON,

    /** Reminders use inexact alarms: up to about an hour after the set time. */
    OFF,

    /** Below API 31 every alarm may be exact; there is nothing to grant. */
    NOT_NEEDED,
}

/** What the reminder settings show. App-wide: no person, medicine or schedule is part of it (review F20). */
data class ReminderAccess(val notifications: NotificationAccess, val exact: ExactAccess) {
    /** True when a reminder may not show, or may not show on time. */
    val needsAttention: Boolean get() = notifications != NotificationAccess.ON || exact == ExactAccess.OFF
}

/**
 * The system facts behind [ReminderAccess], read fresh on every call, and the engine's re-arm. App-wide and safe to
 * use before a person opens: nothing here reads a database.
 */
interface ReminderAccessPort {
    /** The device's API level. */
    val sdk: Int

    /** App notifications are on and the dose channel is not blocked: what the notifier checks before posting. */
    fun notificationsOn(): Boolean

    /** POST_NOTIFICATIONS is granted; always true below API 33. */
    fun permissionGranted(): Boolean

    /** Exact alarms are allowed; always true below API 31. */
    fun exactAllowed(): Boolean

    /** The notification dialog was shown once before, so a refusal without a rationale is final. */
    fun asked(): Boolean

    /** Records that the notification dialog is about to be shown. */
    fun markAsked()

    /** Creates the reminder channels, so their system settings page exists before anything was posted. */
    fun prepareChannels()

    /** Re-evaluates and re-arms the reminder alarm, so a grant made in the system settings takes effect. */
    fun rearm()
}

/** Turns the system facts into [ReminderAccess]. Pure. */
object ReminderAccessRules {
    /** First API level with the runtime notification permission. */
    const val NOTIFICATION_PERMISSION_API: Int = Build.VERSION_CODES.TIRAMISU

    /** First API level where exact alarms need a grant. */
    const val EXACT_PERMISSION_API: Int = Build.VERSION_CODES.S

    /** [rationale] is the activity's `shouldShowRequestPermissionRationale` for the notification permission. */
    fun read(port: ReminderAccessPort, rationale: Boolean): ReminderAccess {
        val notifications = when {
            port.notificationsOn() -> NotificationAccess.ON
            port.sdk >= NOTIFICATION_PERMISSION_API && !port.permissionGranted() && (!port.asked() || rationale) -> NotificationAccess.ASK
            else -> NotificationAccess.BLOCKED
        }
        val exact = when {
            port.sdk < EXACT_PERMISSION_API -> ExactAccess.NOT_NEEDED
            port.exactAllowed() -> ExactAccess.ON
            else -> ExactAccess.OFF
        }
        return ReminderAccess(notifications, exact)
    }
}

/**
 * The production [ReminderAccessPort]. The "asked" flag sits in a plain, non-secret preferences file: it is one
 * boolean about the app, never about a person.
 */
internal class SystemReminderAccess(private val context: Context, private val onRearm: () -> Unit) : ReminderAccessPort {
    private val notifications: NotificationManager = context.getSystemService(NotificationManager::class.java)
    private val alarms: AlarmManager = context.getSystemService(AlarmManager::class.java)
    private val prefs by lazy { context.getSharedPreferences(FILE, Context.MODE_PRIVATE) }

    override val sdk: Int = Build.VERSION.SDK_INT

    override fun notificationsOn(): Boolean = notifications.areNotificationsEnabled() &&
        notifications.getNotificationChannel(ReminderIds.CHANNEL_DOSE)?.importance != NotificationManager.IMPORTANCE_NONE

    override fun permissionGranted(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    override fun exactAllowed(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()

    override fun asked(): Boolean = prefs.getBoolean(ASKED, false)

    override fun markAsked() {
        prefs.edit { putBoolean(ASKED, true) }
    }

    override fun prepareChannels() {
        ReminderNotifier(context).ensureChannels()
    }

    override fun rearm() {
        onRearm()
    }

    private companion object {
        const val FILE = "medsilo_reminder_ui"
        const val ASKED = "notifications_asked"
    }
}

/** The system screens the reminder settings open. Each returns null where the platform has no such screen. */
object ReminderSettingsIntents {
    /** The app's notification settings, where a refused permission or a blocked app is turned back on. */
    fun appNotifications(context: Context): Intent =
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)

    /** The dose reminder channel's settings: sound, vibration, lock screen. */
    fun doseChannel(context: Context): Intent = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        .putExtra(Settings.EXTRA_CHANNEL_ID, ReminderIds.CHANNEL_DOSE)

    /** The "Alarms and reminders" grant for this app; null below API 31, where there is nothing to grant. */
    fun exactAlarms(context: Context): Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, "package:${context.packageName}".toUri())
    } else {
        null
    }

    /** The runtime permission to ask for; null below API 33, where notifications are on unless turned off in settings. */
    fun notificationPermission(): String? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.POST_NOTIFICATIONS
    } else {
        null
    }
}
