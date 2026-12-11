package com.pirlruc.medsilo.reminder

import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.domain.medication.DoseSlot
import com.pirlruc.medsilo.domain.reminder.RefillKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** What a lock screen, a watch or a notification listener can see of a reminder, and when it is shown at all. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ReminderNotifierTest {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val shadow = shadowOf(manager)
    private val alias = "0123456789abcdef0123456789abcdef"
    private val slot = DoseSlot("00000000-0000-4000-8000-0000000000a1", 20_000, 480)
    private val notifier = ReminderNotifier(context)

    private fun shown(): Notification = checkNotNull(shadow.getNotification(alias, ReminderIds.dose(slot)))

    private fun Notification.text(key: String): String = extras.getCharSequence(key).toString()

    @Test
    fun theDoseReminderIsGenericPrivateLocalOnlyAndTaggedByTheAlias() {
        notifier.dose(alias, slot, actions = true)
        val n = shown()
        assertEquals(ReminderIds.CHANNEL_DOSE, n.channelId)
        assertEquals("Reminder due", n.text(Notification.EXTRA_TITLE))
        assertEquals("Open medsilo to log it", n.text(Notification.EXTRA_TEXT))
        assertEquals(Notification.VISIBILITY_PRIVATE, n.visibility)
        assertEquals(Notification.CATEGORY_REMINDER, n.category)
        assertTrue(n.flags and Notification.FLAG_LOCAL_ONLY != 0)
        assertTrue(n.flags and Notification.FLAG_AUTO_CANCEL != 0)
        assertEquals(12L * 60 * 60_000, n.timeoutAfter)
        val tags = manager.activeNotifications.map { it.tag }
        assertEquals(listOf(alias), tags)
    }

    @Test
    fun thePublicVersionHasTheSameWordsAndNoActions() {
        notifier.dose(alias, slot, actions = true)
        val public = checkNotNull(shown().publicVersion)
        assertEquals("Reminder due", public.text(Notification.EXTRA_TITLE))
        assertEquals("Open medsilo to log it", public.text(Notification.EXTRA_TEXT))
        assertNull(public.actions)
        assertNull(public.contentIntent)
    }

    @Test
    fun takenSkipAndSnoozeNeedTheDeviceUnlockOnApi31AndLater() {
        notifier.dose(alias, slot, actions = true)
        val actions = shown().actions
        assertEquals(listOf("Taken", "Skip", "Snooze 10 min"), actions.map { it.title.toString() })
        assertTrue(actions.all { it.isAuthenticationRequired })
    }

    @Test
    fun belowApi31OnlySnoozeIsOffered() {
        ReminderNotifier(context, sdk = 30).dose(alias, slot, actions = true)
        val actions = shown().actions
        assertEquals(listOf("Snooze 10 min"), actions.map { it.title.toString() })
    }

    @Test
    fun aReminderWithoutActionsKeepsOnlyTheContentTap() {
        notifier.dose(alias, slot, actions = false)
        val n = shown()
        assertNull(n.actions)
        assertNotNull(n.contentIntent)
    }

    @Test
    fun theRefillReminderUsesTheRefillChannelAndItsOwnWords() {
        val key = RefillKey(alias, "00000000-0000-4000-8000-000000000001", 1_800_000_000_000)
        notifier.refill(key)
        val n = checkNotNull(shadow.getNotification(alias, ReminderIds.refill(key)))
        assertEquals(ReminderIds.CHANNEL_REFILL, n.channelId)
        assertEquals("Refill reminder", n.text(Notification.EXTRA_TITLE))
        assertEquals("Open medsilo to check your stock", n.text(Notification.EXTRA_TEXT))
        assertNull(n.actions)
        assertEquals("Open medsilo to check your stock", checkNotNull(n.publicVersion).text(Notification.EXTRA_TEXT))
    }

    @Test
    fun theChannelsAreNeutralAndPrivate() {
        notifier.dose(alias, slot, actions = true)
        val channels = shadow.notificationChannels.associateBy { it.id }
        assertEquals(setOf("r1", "r2"), channels.keys)
        assertEquals("Reminders", channels.getValue("r1").name.toString())
        assertEquals("Refill reminders", channels.getValue("r2").name.toString())
        assertEquals(NotificationManager.IMPORTANCE_HIGH, channels.getValue("r1").importance)
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, channels.getValue("r2").importance)
        assertTrue(channels.values.all { it.lockscreenVisibility == Notification.VISIBILITY_PRIVATE })
    }

    @Test
    fun nothingIsShownWhenNotificationsOrTheChannelAreOff() {
        shadow.setNotificationsEnabled(false)
        notifier.dose(alias, slot, actions = true)
        assertEquals(0, shadow.size())
        shadow.setNotificationsEnabled(true)
        notifier.dose(alias, slot, actions = true)
        manager.createNotificationChannel(NotificationChannel(ReminderIds.CHANNEL_DOSE, "Reminders", NotificationManager.IMPORTANCE_NONE))
        shadow.getNotification(alias, ReminderIds.dose(slot))?.let { notifier.cancel(alias, slot) }
        notifier.dose(alias, slot, actions = true)
        assertEquals(0, shadow.size())
    }

    @Test
    fun cancelRemovesOneSlotAndCancelAllRemovesEveryNotificationOfTheAlias() {
        val second = DoseSlot(slot.scheduleId, 20_000, 1200)
        notifier.dose(alias, slot, actions = true)
        notifier.dose(alias, second, actions = true)
        notifier.dose("fedcba98765432100123456789abcdef", slot, actions = true)
        notifier.cancel(alias, slot)
        assertEquals(2, shadow.size())
        notifier.cancelAll(alias)
        assertEquals(listOf("fedcba98765432100123456789abcdef"), manager.activeNotifications.map { it.tag })
    }

    @Test
    fun theRestoreNoticeIsGenericToo() {
        notifier.restoreNotice()
        val n = checkNotNull(shadow.getNotification(ReminderIds.NOTICE_TAG, ReminderIds.NOTICE_ID))
        assertEquals("Open medsilo to restore reminders", n.text(Notification.EXTRA_TEXT))
        assertTrue(n.flags and Notification.FLAG_LOCAL_ONLY != 0)
    }

    @Test
    fun idsAreStableDistinctAndFitTheContentLink() {
        val other = DoseSlot(slot.scheduleId, 20_000, 481)
        assertEquals(ReminderIds.dose(slot), ReminderIds.dose(slot.copy()))
        assertFalse(ReminderIds.dose(slot) == ReminderIds.dose(other))
        listOf(ReminderIds.dose(slot), ReminderIds.refill(RefillKey(alias, slot.scheduleId, Long.MAX_VALUE / 2))).forEach {
            assertTrue(it in 0..999_999_999)
        }
    }

    @Test
    @Config(sdk = [34], qualifiers = "pt-rPT")
    fun theWordsFollowTheDeviceLanguageAndStayGeneric() {
        val pt = ApplicationProvider.getApplicationContext<Context>()
        ReminderNotifier(pt).dose(alias, slot, actions = true)
        val n = shown()
        assertEquals("Lembrete de toma", n.text(Notification.EXTRA_TITLE))
        assertEquals("Abra o medsilo para registar", n.text(Notification.EXTRA_TEXT))
        assertEquals(listOf("Tomada", "Saltar", "Adiar 10 min"), n.actions.map { it.title.toString() })
    }
}
