package com.pirlruc.medsilo.ui.reminders

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every permission state the reminder settings tell apart, and the re-arm on return (review F18). */
class ReminderAccessTest {
    private fun read(port: FakeReminderAccess, rationale: Boolean = false) = ReminderAccessRules.read(port, rationale)

    @Test
    fun grantedNotificationsAndExactAlarmsAreOnAndNeedNothing() {
        val access = read(FakeReminderAccess())
        assertEquals(ReminderAccess(NotificationAccess.ON, ExactAccess.ON), access)
        assertFalse(access.needsAttention)
    }

    @Test
    fun deniedNotificationsCanBeAskedForUntilTheRefusalIsFinal() {
        val never = FakeReminderAccess(on = false, granted = false)
        assertEquals(NotificationAccess.ASK, read(never).notifications)
        val once = FakeReminderAccess(on = false, granted = false, wasAsked = true)
        assertEquals(NotificationAccess.ASK, read(once, rationale = true).notifications)
        // Asked before and no rationale any more: the dialog will not show again, only the settings help.
        assertEquals(NotificationAccess.BLOCKED, read(once, rationale = false).notifications)
        assertTrue(read(once).needsAttention)
    }

    @Test
    fun aGrantedPermissionWithTheChannelOrAppTurnedOffIsBlocked() {
        assertEquals(NotificationAccess.BLOCKED, read(FakeReminderAccess(on = false, granted = true)).notifications)
    }

    @Test
    fun belowApiThirtyThreeThereIsNoDialogOnlyTheSettings() {
        val old = FakeReminderAccess(sdk = 32, on = false, granted = false)
        assertEquals(NotificationAccess.BLOCKED, read(old, rationale = true).notifications)
        assertEquals(NotificationAccess.ON, read(FakeReminderAccess(sdk = 32)).notifications)
    }

    @Test
    fun exactTimingIsOnOffOrNotNeededBelowApiThirtyOne() {
        val off = read(FakeReminderAccess(exact = false))
        assertEquals(ExactAccess.OFF, off.exact)
        assertTrue(off.needsAttention)
        assertEquals(ExactAccess.ON, read(FakeReminderAccess(sdk = 31)).exact)
        val old = read(FakeReminderAccess(sdk = 30, exact = false))
        assertEquals(ExactAccess.NOT_NEEDED, old.exact)
        assertFalse(old.needsAttention)
    }

    @Test
    fun theHolderReadsOnEveryResumeAndReArmsOnlyOnReturn() {
        val port = FakeReminderAccess(exact = false)
        val holder = ReminderAccessHolder({ read(port) }, port::rearm)
        assertEquals(ExactAccess.OFF, holder.access.exact)
        holder.onResume()
        assertEquals(0, port.rearms)
        // The person grants exact alarms in the system settings and comes back.
        port.exact = true
        holder.refresh()
        assertEquals(ExactAccess.ON, holder.access.exact)
        assertEquals(0, port.rearms)
        holder.onResume()
        assertEquals(1, port.rearms)
        port.on = false
        holder.onResume()
        assertEquals(NotificationAccess.BLOCKED, holder.access.notifications)
        assertEquals(2, port.rearms)
    }
}
