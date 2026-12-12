package com.pirlruc.medsilo.reminder

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.MainActivity
import com.pirlruc.medsilo.domain.medication.DoseSlot
import com.pirlruc.medsilo.domain.reminder.ActionVerb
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

/** Every PendingIntent the engine builds: immutable, explicit, and free of person ids and labels. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PendingIntentFlagsTest {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private val alias = "0123456789abcdef0123456789abcdef"
    private val slot = DoseSlot("00000000-0000-4000-8000-0000000000a1", 20_000, 480)

    private fun everyPendingIntent(): List<PendingIntent> {
        ReminderNotifier(context).dose(alias, slot, actions = true)
        val n: Notification = checkNotNull(shadowOf(context.getSystemService(NotificationManager::class.java)).getNotification(alias, ReminderIds.dose(slot)))
        return listOf(
            ReminderIntents.alarm(context, ReminderIds.ALARM_PRIMARY),
            ReminderIntents.alarm(context, ReminderIds.ALARM_BACKUP),
            checkNotNull(n.contentIntent),
        ) + n.actions.map { it.actionIntent }
    }

    @Test
    fun everyPendingIntentIsImmutableExplicitAndCarriesNoPersonId() {
        val all = everyPendingIntent()
        assertEquals(6, all.size)
        all.forEach { pi ->
            val shadow = shadowOf(pi)
            assertTrue(shadow.isImmutable)
            val intent = shadow.savedIntent
            assertNotNull(intent.component)
            val extras = intent.extras?.keySet().orEmpty()
            assertTrue(extras.all { it == ReminderIntents.EXTRA_ALIAS })
            assertFalse(intent.toUri(0).contains("lisa"))
            assertTrue(shadow.flags and PendingIntent.FLAG_IMMUTABLE != 0)
            assertTrue(shadow.flags and PendingIntent.FLAG_MUTABLE == 0)
        }
    }

    @Test
    fun theAlarmHasNoDataAndNoExtrasAndTheContentTapCarriesOnlyTheAlias() {
        val alarm = shadowOf(ReminderIntents.alarm(context, ReminderIds.ALARM_PRIMARY)).savedIntent
        assertNull(alarm.data)
        assertNull(alarm.extras)
        assertEquals(AlarmReceiver::class.java.name, alarm.component?.className)
        val content = shadowOf(checkNotNull(ReminderIntents.content(context, alias, 5))).savedIntent
        assertEquals(MainActivity::class.java.name, content.component?.className)
        assertEquals(context.packageName, content.`package`)
        assertEquals(setOf(ReminderIntents.EXTRA_ALIAS), content.extras?.keySet())
        assertEquals("medsilo-open://$alias/5", content.dataString)
    }

    @Test
    fun actionsAreToldApartByTheirDataLinkNotTheRequestCode() {
        val links = ActionVerb.entries.map { verb ->
            shadowOf(checkNotNull(ReminderIntents.action(context, alias, slot, verb))).savedIntent.also {
                assertEquals(DoseActionReceiver::class.java.name, it.component?.className)
                assertNull(it.extras)
            }.dataString
        }
        assertEquals(3, links.toSet().size)
        assertTrue(links.all { it?.startsWith("medsilo-action://$alias/") == true })
        val a = ReminderIntents.action(context, alias, slot, ActionVerb.TAKEN)
        val b = ReminderIntents.action(context, alias, slot, ActionVerb.TAKEN)
        assertEquals(a, b)
        assertFalse(a == ReminderIntents.action(context, alias, slot.copy(minute = 481), ActionVerb.TAKEN))
    }

    @Test
    fun anInvalidAliasOrSlotBuildsNoLink() {
        assertNull(ReminderIntents.content(context, "NOT-HEX", 1))
        assertNull(ReminderIntents.action(context, "NOT-HEX", slot, ActionVerb.TAKEN))
        assertNull(ReminderIntents.action(context, alias, DoseSlot("x", 1, 1), ActionVerb.TAKEN))
        assertNull(Intent().data)
    }
}
