package com.pirlruc.medsilo.ui.reminders

import android.Manifest
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResult
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.data.SlotEntry
import com.pirlruc.medsilo.ui.medication.MedSamples
import com.pirlruc.medsilo.ui.medication.TodayScreen
import com.pirlruc.medsilo.ui.medication.TodayUiState
import com.pirlruc.medsilo.ui.records.Load
import com.pirlruc.medsilo.ui.records.RecordsTags
import com.pirlruc.medsilo.ui.theme.MedsiloTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The reminder settings in each state the brief names (granted, denied, refused for good, exact on and off, below API
 * 31 and below API 33), the Today row, and the route's dialogs, system screens, external-UI marks and re-arm on return.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w411dp-h1600dp")
class ReminderSettingsScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val context: Application get() = ApplicationProvider.getApplicationContext()
    private val events = mutableListOf<Any>()
    private var content: @Composable () -> Unit by mutableStateOf({})
    private var started = false

    private fun text(id: Int) = context.getString(id)

    private fun exists(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun show(screen: @Composable () -> Unit) {
        content = screen
        if (!started) {
            started = true
            compose.setContent { MedsiloTheme { content() } }
        }
        compose.waitForIdle()
    }

    private fun settings(access: ReminderAccess) = show { ReminderSettingsScreen(access, { events += it }, { events += "back" }) }

    private fun click(tag: String) {
        compose.onNodeWithTag(tag).performScrollTo().performClick()
        compose.waitForIdle()
    }

    @Test
    fun grantedShowsBothOnWithNoButtonsAndTheFixedNotes() {
        settings(ReminderAccess(NotificationAccess.ON, ExactAccess.ON))
        compose.onNodeWithTag(ReminderTags.NOTIFICATIONS_STATE).assertTextEquals(text(R.string.rem_state_on))
        compose.onNodeWithTag(ReminderTags.EXACT_STATE).assertTextEquals(text(R.string.rem_state_on))
        compose.onNodeWithTag(ReminderTags.EXACT_NOTE).assertTextEquals(text(R.string.rem_exact_on_note))
        compose.onNodeWithTag(ReminderTags.RESTART_NOTE).assertTextEquals("After a restart, reminders resume once the phone is unlocked.")
        assertFalse(exists(ReminderTags.NOTIFICATIONS_ALLOW) || exists(ReminderTags.NOTIFICATIONS_SETTINGS) || exists(ReminderTags.EXACT_ALLOW))
        assertFalse(exists(ReminderTags.NOTIFICATIONS_NOTE))
        click(ReminderTags.CHANNEL)
        click(RecordsTags.BACK)
        assertEquals(listOf<Any>(ReminderSettingsEvent.OpenChannel, "back"), events)
    }

    @Test
    fun deniedOffersTheDialogAndSaysAlarmsStaySet() {
        settings(ReminderAccess(NotificationAccess.ASK, ExactAccess.ON))
        compose.onNodeWithTag(ReminderTags.NOTIFICATIONS_STATE).assertTextEquals(text(R.string.rem_state_off))
        compose.onNodeWithTag(ReminderTags.NOTIFICATIONS_NOTE).assertTextEquals("Reminders are off: alarms stay set but nothing is shown.")
        assertFalse(exists(ReminderTags.NOTIFICATIONS_SETTINGS))
        click(ReminderTags.NOTIFICATIONS_ALLOW)
        assertEquals(listOf<Any>(ReminderSettingsEvent.AllowNotifications), events)
    }

    @Test
    fun refusedForGoodOrBelowApiThirtyThreeOpensTheSettingsInstead() {
        settings(ReminderAccess(NotificationAccess.BLOCKED, ExactAccess.ON))
        assertFalse(exists(ReminderTags.NOTIFICATIONS_ALLOW))
        assertTrue(exists(ReminderTags.NOTIFICATIONS_NOTE))
        click(ReminderTags.NOTIFICATIONS_SETTINGS)
        assertEquals(listOf<Any>(ReminderSettingsEvent.OpenNotificationSettings), events)
        // Below API 33 an off state is always the settings path, whatever the rationale says.
        val old = ReminderAccessRules.read(FakeReminderAccess(sdk = 32, on = false, granted = false), rationale = true)
        assertEquals(ReminderAccess(NotificationAccess.BLOCKED, ExactAccess.ON), old)
    }

    @Test
    fun exactOffOffersTheGrantAndSaysUpToAboutAnHour() {
        settings(ReminderAccess(NotificationAccess.ON, ExactAccess.OFF))
        compose.onNodeWithTag(ReminderTags.EXACT_STATE).assertTextEquals(text(R.string.rem_state_off))
        compose.onNodeWithTag(ReminderTags.EXACT_NOTE).assertTextEquals("Reminders can arrive up to about an hour after the set time.")
        click(ReminderTags.EXACT_ALLOW)
        assertEquals(listOf<Any>(ReminderSettingsEvent.AllowExact), events)
    }

    @Test
    fun belowApiThirtyOneThereIsNoExactRow() {
        settings(ReminderAccess(NotificationAccess.ON, ExactAccess.NOT_NEEDED))
        assertFalse(exists(ReminderTags.EXACT_ROW))
        assertTrue(exists(ReminderTags.CHANNEL))
    }

    @Test
    fun theCardShowsTheSameRows() {
        show { ReminderSettingsCard(ReminderAccess(NotificationAccess.ASK, ExactAccess.OFF)) { events += it } }
        assertTrue(exists(ReminderTags.CARD) && exists(ReminderTags.NOTIFICATIONS_ALLOW) && exists(ReminderTags.EXACT_ALLOW))
    }

    @Test
    fun todayShowsOneNeutralRowOnlyWhenSomethingIsOff() {
        val slots = Load.Ready(emptyList<SlotEntry>())
        show { TodayScreen(TodayUiState.Open(MedSamples.TODAY, slots), {}, {}, reminderNote = false) { events += "settings" } }
        assertFalse(exists(ReminderTags.ATTENTION))
        show { TodayScreen(TodayUiState.Open(MedSamples.TODAY, slots), {}, {}, reminderNote = true) { events += "settings" } }
        assertEquals(1, compose.onAllNodesWithTag(ReminderTags.ATTENTION).fetchSemanticsNodes().size)
        click(ReminderTags.ATTENTION_OPEN)
        assertEquals(listOf<Any>("settings"), events)
        show { TodayScreen(TodayUiState.Closed, {}, {}, reminderNote = true) {} }
        assertFalse(exists(ReminderTags.ATTENTION))
    }

    // The route: dialogs and system screens through a fake registry

    private val launched = mutableListOf<String>()
    private val external = mutableListOf<Boolean>()
    private var noActivity = false
    private var onLaunch: () -> Unit = {}

    private val registry = object : ActivityResultRegistry() {
        override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
            if (noActivity) throw ActivityNotFoundException()
            onLaunch()
            when (contract) {
                is ActivityResultContracts.RequestPermission -> {
                    launched += "permission:$input"
                    dispatchResult(requestCode, true)
                }
                is ActivityResultContracts.StartActivityForResult -> {
                    val intent = input as Intent
                    launched += "${intent.action}|${intent.dataString}|${intent.getStringExtra(Settings.EXTRA_CHANNEL_ID)}"
                    dispatchResult(requestCode, ActivityResult(0, null))
                }
                else -> error("unexpected contract")
            }
        }
    }

    private val lifecycle = object : LifecycleOwner {
        val registry = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        override val lifecycle: Lifecycle get() = registry
    }

    private fun route(port: FakeReminderAccess) {
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = registry
        }
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner, LocalLifecycleOwner provides lifecycle) {
                MedsiloTheme { ReminderSettingsRoute(port, { external += it }) { events += "back" } }
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun theDialogIsMarkedAskedAndCoveredAndAGrantShowsOnOnReturn() {
        val port = FakeReminderAccess(on = false, granted = false)
        onLaunch = {
            port.on = true
            port.granted = true
        }
        route(port)
        click(ReminderTags.NOTIFICATIONS_ALLOW)
        assertTrue(port.wasAsked)
        assertEquals(listOf("permission:${Manifest.permission.POST_NOTIFICATIONS}"), launched)
        assertEquals(listOf(true, false), external)
        compose.onNodeWithTag(ReminderTags.NOTIFICATIONS_STATE).assertTextEquals(text(R.string.rem_state_on))
    }

    @Test
    fun theSystemScreensOpenForThisAppAndEveryReturnReArms() {
        val port = FakeReminderAccess(on = false, exact = false, wasAsked = true)
        route(port)
        click(ReminderTags.NOTIFICATIONS_SETTINGS)
        click(ReminderTags.EXACT_ALLOW)
        click(ReminderTags.CHANNEL)
        assertEquals(
            listOf(
                "${Settings.ACTION_APP_NOTIFICATION_SETTINGS}|null|null",
                "${Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM}|package:${context.packageName}|null",
                "${Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS}|null|r1",
            ),
            launched,
        )
        assertEquals(1, port.channelsPrepared)
        assertEquals(listOf(true, false, true, false, true, false), external)
        assertEquals(0, port.rearms)
        // Back from the system settings with exact alarms granted: the row reads again and the engine re-arms.
        port.exact = true
        lifecycle.registry.currentState = Lifecycle.State.STARTED
        lifecycle.registry.currentState = Lifecycle.State.RESUMED
        compose.waitForIdle()
        assertEquals(1, port.rearms)
        compose.onNodeWithTag(ReminderTags.EXACT_STATE).assertTextEquals(text(R.string.rem_state_on))
    }

    @Test
    fun aMissingSystemScreenLeavesTheAppUncovered() {
        noActivity = true
        val port = FakeReminderAccess(exact = false)
        route(port)
        click(ReminderTags.EXACT_ALLOW)
        assertEquals(listOf(true, false), external)
        assertTrue(launched.isEmpty())
        click(RecordsTags.BACK)
        assertEquals(listOf<Any>("back"), events)
    }

    @Test
    @Config(sdk = [30])
    fun belowApiThirtyOneTheRouteHasNoExactRowAndNoDialog() {
        val port = FakeReminderAccess(sdk = 30, on = false, granted = false, exact = false)
        route(port)
        assertFalse(exists(ReminderTags.EXACT_ROW))
        assertFalse(exists(ReminderTags.NOTIFICATIONS_ALLOW))
        click(ReminderTags.NOTIFICATIONS_SETTINGS)
        assertEquals(listOf("${Settings.ACTION_APP_NOTIFICATION_SETTINGS}|null|null"), launched)
    }

    @Test
    @Config(sdk = [30])
    fun belowApiThirtyThreeAnAskStateSendsNothing() {
        // The rules never produce ASK below 33; if the screen were shown one, the event is a no-op, not a crash.
        val port = FakeReminderAccess(sdk = 33, on = false, granted = false)
        route(port)
        click(ReminderTags.NOTIFICATIONS_ALLOW)
        assertTrue(launched.isEmpty())
        assertTrue(external.isEmpty())
    }
}
