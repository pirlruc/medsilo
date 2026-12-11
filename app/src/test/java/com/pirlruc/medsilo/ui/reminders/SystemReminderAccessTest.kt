package com.pirlruc.medsilo.ui.reminders

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.reminder.ReminderIds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager

/** The production port over the real system services, on each API band the settings tell apart. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class SystemReminderAccessTest {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private val notifications: NotificationManager get() = context.getSystemService(NotificationManager::class.java)
    private var rearms = 0
    private val port by lazy { SystemReminderAccess(context) { rearms += 1 } }

    @Test
    @Config(sdk = [34])
    fun apiThirtyFourReadsThePermissionTheExactGrantAndTheChannel() {
        assertEquals(34, port.sdk)
        shadowOf(context).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertFalse(port.permissionGranted())
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertTrue(port.permissionGranted())

        shadowOf(notifications).setNotificationsEnabled(false)
        assertFalse(port.notificationsOn())
        shadowOf(notifications).setNotificationsEnabled(true)
        assertTrue(port.notificationsOn())
        notifications.createNotificationChannel(NotificationChannel(ReminderIds.CHANNEL_DOSE, "x", NotificationManager.IMPORTANCE_NONE))
        assertFalse(port.notificationsOn())

        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        assertFalse(port.exactAllowed())
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        assertTrue(port.exactAllowed())
        assertTrue(context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms())
    }

    @Test
    @Config(sdk = [34])
    fun theAskedFlagPersistsAndPreparingCreatesBothChannelsAndRearmPassesThrough() {
        assertFalse(port.asked())
        port.markAsked()
        assertTrue(SystemReminderAccess(context) {}.asked())
        port.prepareChannels()
        assertEquals(setOf(ReminderIds.CHANNEL_DOSE, ReminderIds.CHANNEL_REFILL), notifications.notificationChannels.map { it.id }.toSet())
        port.rearm()
        assertEquals(1, rearms)
    }

    @Test
    @Config(sdk = [34])
    fun theIntentsNameThisAppAndTheDoseChannel() {
        assertEquals(Manifest.permission.POST_NOTIFICATIONS, ReminderSettingsIntents.notificationPermission())
        val exact = requireNotNull(ReminderSettingsIntents.exactAlarms(context))
        assertEquals(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, exact.action)
        assertEquals("package:${context.packageName}", exact.dataString)
        val app = ReminderSettingsIntents.appNotifications(context)
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, app.action)
        assertEquals(context.packageName, app.getStringExtra(Settings.EXTRA_APP_PACKAGE))
        val channel = ReminderSettingsIntents.doseChannel(context)
        assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, channel.action)
        assertEquals(ReminderIds.CHANNEL_DOSE, channel.getStringExtra(Settings.EXTRA_CHANNEL_ID))
    }

    @Test
    @Config(sdk = [30])
    fun belowApiThirtyOneEveryAlarmMayBeExactAndThereIsNoPermissionToAskFor() {
        // API 30 is below both thresholds; the Robolectric sandboxes are kept to the levels the suite already uses.
        shadowOf(context).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertTrue(port.permissionGranted())
        assertNull(ReminderSettingsIntents.notificationPermission())
        assertTrue(port.exactAllowed())
        assertNull(ReminderSettingsIntents.exactAlarms(context))
        assertEquals(ExactAccess.NOT_NEEDED, ReminderAccessRules.read(port, rationale = false).exact)
    }
}
