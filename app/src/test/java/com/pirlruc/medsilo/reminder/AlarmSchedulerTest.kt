package com.pirlruc.medsilo.reminder

import android.app.AlarmManager
import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAlarmManager

/** An alarm manager whose exact call is refused after the check passed: the permission was revoked in between. */
@Implements(AlarmManager::class)
class RevokedAlarmShadow : ShadowAlarmManager() {
    @Implementation
    override fun setExactAndAllowWhileIdle(type: Int, triggerAtMillis: Long, operation: android.app.PendingIntent): Unit = throw SecurityException("revoked")
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AlarmSchedulerTest {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private val manager = context.getSystemService(AlarmManager::class.java)
    private val scheduler = AlarmScheduler(context)

    /** The scheduled alarms by request code. Reading cancels them: the shadow does not expose the operation without a deprecated field. */
    private fun alarms(): Map<Int, ShadowAlarmManager.ScheduledAlarm> {
        val found = mutableMapOf<Int, ShadowAlarmManager.ScheduledAlarm>()
        listOf(ReminderIds.ALARM_PRIMARY, ReminderIds.ALARM_BACKUP).forEach { code ->
            val before = shadowOf(manager).scheduledAlarms.toSet()
            manager.cancel(ReminderIntents.alarm(context, code))
            (before - shadowOf(manager).scheduledAlarms.toSet()).singleOrNull()?.let { found[code] = it }
        }
        return found
    }

    @After
    fun reset() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
    }

    @Test
    fun withTheExactPermissionTheAlarmIsExactAndAnInexactBackupSitsBesideIt() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        scheduler.set(5_000)
        val set = alarms()
        assertEquals(setOf(ReminderIds.ALARM_PRIMARY, ReminderIds.ALARM_BACKUP), set.keys)
        assertEquals(ShadowAlarmManager.WINDOW_EXACT, set.getValue(ReminderIds.ALARM_PRIMARY).windowLengthMs)
        assertTrue(set.getValue(ReminderIds.ALARM_BACKUP).windowLengthMs != ShadowAlarmManager.WINDOW_EXACT)
        assertEquals(listOf(5_000L, 5_000L), set.values.map { it.triggerAtMs })
        assertTrue(set.values.all { it.isAllowWhileIdle })
    }

    @Test
    fun withoutThePermissionTheAlarmIsInexactAndNoBackupIsKept() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        scheduler.set(5_000)
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        scheduler.set(7_000)
        val set = alarms()
        assertEquals(setOf(ReminderIds.ALARM_PRIMARY), set.keys)
        assertTrue(set.getValue(ReminderIds.ALARM_PRIMARY).windowLengthMs != ShadowAlarmManager.WINDOW_EXACT)
        assertEquals(7_000L, set.getValue(ReminderIds.ALARM_PRIMARY).triggerAtMs)
    }

    @Test
    @Config(sdk = [34], shadows = [RevokedAlarmShadow::class])
    fun aRevokeBetweenTheCheckAndTheCallFallsBackToInexact() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        scheduler.set(9_000)
        val set = alarms()
        assertEquals(setOf(ReminderIds.ALARM_PRIMARY), set.keys)
        assertTrue(set.getValue(ReminderIds.ALARM_PRIMARY).windowLengthMs != ShadowAlarmManager.WINDOW_EXACT)
    }

    @Test
    @Config(sdk = [30])
    fun beforeApi31ExactNeedsNoPermission() {
        scheduler.set(4_000)
        assertEquals(ShadowAlarmManager.WINDOW_EXACT, alarms().getValue(ReminderIds.ALARM_PRIMARY).windowLengthMs)
    }

    @Test
    fun nullClearsBothAlarmsAndRetryTouchesOnlyTheBackup() {
        scheduler.set(5_000)
        scheduler.retryInexact(8_000)
        val set = alarms()
        assertEquals(5_000L, set.getValue(ReminderIds.ALARM_PRIMARY).triggerAtMs)
        assertEquals(8_000L, set.getValue(ReminderIds.ALARM_BACKUP).triggerAtMs)
        scheduler.set(5_000)
        scheduler.set(null)
        assertTrue(alarms().isEmpty())
    }
}
