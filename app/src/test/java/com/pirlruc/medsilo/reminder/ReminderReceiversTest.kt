package com.pirlruc.medsilo.reminder

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.domain.medication.DoseSlot
import com.pirlruc.medsilo.domain.medication.SchedulePattern
import com.pirlruc.medsilo.domain.medication.ScheduleRule
import com.pirlruc.medsilo.domain.reminder.ActionVerb
import com.pirlruc.medsilo.domain.reminder.PersonRules
import com.pirlruc.medsilo.domain.reminder.ReminderRules
import com.pirlruc.medsilo.domain.reminder.ReminderUris
import java.util.TimeZone
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Each receiver against a real engine: what runs for which action, and what is ignored. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ReminderReceiversTest {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private val alias = "0123456789abcdef0123456789abcdef"
    private val sched = "00000000-0000-4000-8000-0000000000a1"
    private val med = "00000000-0000-4000-8000-000000000001"
    private val day = 20_000L
    private val alarms = FakeAlarms()
    private val presenter = FakePresenter()
    private val prefs = ReminderRig.prefs(context)
    private val now = day * 86_400_000L + 8 * 3_600_000L + 60_000L
    private lateinit var services: ReminderServices
    private val zone = TimeZone.getDefault()

    @Before
    fun install() {
        services = ReminderRig.services(context, alarms = alarms, presenter = presenter, prefs = prefs, clock = { now })
        ReminderEntry.override = services
        ReminderStore.write(prefs, rules = ReminderRules(listOf(PersonRules(alias, "lisa", listOf(ScheduleRule(sched, med, listOf(480), SchedulePattern.Daily, day - 5, null)), emptyList(), emptySet()))))
    }

    @After
    fun uninstall() {
        ReminderEntry.override = null
        TimeZone.setDefault(zone)
    }

    private fun idle() = services.awaitIdle()

    @Test
    fun theAlarmReceiverPostsWhatIsDueWhateverTheIntentSays() {
        AlarmReceiver().onReceive(context, Intent("anything").putExtra("alias", "x"))
        idle()
        assertEquals(1, presenter.doses.size)
    }

    @Test
    fun everyOneOfTheFiveSystemActionsReArms() {
        SystemEventReceiver.ACTIONS.forEach { action ->
            SystemEventReceiver().onReceive(context, Intent(action))
            idle()
            assertTrue(action, alarms.sets.isNotEmpty())
            alarms.sets.clear()
        }
    }

    @Test
    fun anyOtherActionAndAMissingActionAreIgnored() {
        listOf("android.intent.action.LOCKED_BOOT_COMPLETED", "com.htc.intent.action.QUICKBOOT_POWERON", "x").forEach {
            SystemEventReceiver().onReceive(context, Intent(it))
        }
        SystemEventReceiver().onReceive(context, Intent())
        idle()
        assertTrue(alarms.sets.isEmpty())
        assertTrue(presenter.doses.isEmpty())
    }

    @Test
    fun aZoneOrClockChangeResetsTheCachedDefaultZone() {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"))
        SystemEventReceiver().onReceive(context, Intent(Intent.ACTION_TIMEZONE_CHANGED))
        assertTrue(TimeZone.getDefault().id != "Asia/Tokyo")
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"))
        SystemEventReceiver().onReceive(context, Intent(Intent.ACTION_TIME_CHANGED))
        assertTrue(TimeZone.getDefault().id != "Asia/Tokyo")
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"))
        SystemEventReceiver().onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertEquals("Asia/Tokyo", TimeZone.getDefault().id)
        idle()
    }

    private fun act(verb: ActionVerb, data: String? = ReminderUris.action(alias, DoseSlot(sched, day, 480), verb)): Intent = Intent().setData(data?.let(Uri::parse))

    @Test
    fun theActionReceiverQueuesTakenFromTheLinkAloneAndIgnoresGarbageAndExtras() {
        AlarmReceiver().onReceive(context, Intent())
        idle()
        DoseActionReceiver().onReceive(context, act(ActionVerb.TAKEN).putExtra("alias", "other").putExtra("personId", "lisa"))
        idle()
        assertEquals(1, (ReminderStore.read(prefs) as ReadResult.Ok).snapshot.queue.items.size)
        listOf(null, "medsilo-action://nope", "https://example.com/x", "medsilo-open://$alias/1").forEach {
            DoseActionReceiver().onReceive(context, act(ActionVerb.TAKEN, it))
        }
        idle()
        assertEquals(1, (ReminderStore.read(prefs) as ReadResult.Ok).snapshot.queue.items.size)
    }

    @Test
    fun theActionReceiverSnoozesAndSkips() {
        AlarmReceiver().onReceive(context, Intent())
        idle()
        DoseActionReceiver().onReceive(context, act(ActionVerb.SNOOZE))
        DoseActionReceiver().onReceive(context, act(ActionVerb.SKIPPED))
        idle()
        val state = (ReminderStore.read(prefs) as ReadResult.Ok).snapshot
        assertEquals(1, state.ledger.snoozes.size)
        assertEquals(1, state.queue.items.size)
    }
}
