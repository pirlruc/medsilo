package com.pirlruc.medsilo.ui.appointments

import androidx.lifecycle.ViewModelStore
import com.pirlruc.medsilo.domain.appointment.PermissionAsk
import com.pirlruc.medsilo.ui.records.createdIn
import io.kotest.property.Arb
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.constant
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.orNull
import io.kotest.property.checkAll
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The calendar settings view model and its reducer, on fakes. Synthetic calendars only. */
@OptIn(ExperimentalCoroutinesApi::class)
class CalendarSettingsViewModelTest {
    private val data = FakeAppointmentsData()
    private val calendar = data.calendar
    private val access = FakeCalendarAccess()
    private val stores = mutableListOf<ViewModelStore>()

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        stores.forEach(ViewModelStore::clear)
        Dispatchers.resetMain()
    }

    private fun model() = createdIn(ViewModelStore().also { stores += it }) { CalendarSettingsViewModel(data, access) }

    private fun CalendarSettingsViewModel.shown() = state.value as CalendarSettingsUiState.Shown

    @Test
    fun offShowsNoCalendarsAndReadsNothingFromTheProvider() {
        val model = model()
        val shown = model.shown()
        assertFalse(shown.setting.directEnabled)
        assertEquals(PermissionAsk.ASK, shown.access)
        assertNull(shown.calendars)
        assertTrue(calendar.calls.isEmpty())
    }

    @Test
    fun turningOnAsksOnceAndAGrantWritesTheSettingThenListsTheCalendars() {
        val model = model()
        model.onEvent(CalendarSettingsEvent.Toggle(true))
        assertEquals(SettingsBusy.ASKING, model.shown().busy)
        assertEquals(SettingsEffect.ASK_PERMISSION, model.shown().effect)
        model.onEvent(CalendarSettingsEvent.EffectDone)
        assertNull(model.shown().effect)
        model.onEvent(CalendarSettingsEvent.Toggle(true))
        assertEquals(SettingsBusy.ASKING, model.shown().busy)
        access.granted = true
        model.onEvent(CalendarSettingsEvent.PermissionResult(true, PermissionAsk.ASK))
        assertEquals(listOf("direct=true", "available", "owned"), calendar.calls.distinct())
        val shown = model.shown()
        assertNull(shown.busy)
        assertTrue(shown.setting.directEnabled)
        assertEquals(PermissionAsk.ON, shown.access)
        assertEquals(listOf(FakeAppointmentCalendar.SYNTHETIC, FakeAppointmentCalendar.LOCAL), shown.calendars)
        assertFalse(shown.selectedMissing)
    }

    @Test
    fun twoRefusalsBlockTheDialogAndOpenTheAppSettingsInstead() {
        val model = model()
        repeat(2) {
            model.onEvent(CalendarSettingsEvent.Toggle(true))
            model.onEvent(CalendarSettingsEvent.PermissionResult(false, PermissionAsk.ASK))
        }
        assertEquals(2, access.denials)
        assertEquals(PermissionAsk.BLOCKED, model.shown().access)
        assertNull(model.shown().busy)
        model.onEvent(CalendarSettingsEvent.Toggle(true))
        assertEquals(SettingsEffect.OPEN_SETTINGS, model.shown().effect)
        assertNull(model.shown().busy)
        model.onEvent(CalendarSettingsEvent.PermissionResult(true, PermissionAsk.ON))
        assertTrue(calendar.calls.isEmpty())
    }

    @Test
    fun pickingAndMissingCalendarsAndNoStorage() {
        access.granted = true
        calendar.setting.value = CalendarSettingView(directEnabled = true, calendarId = 7, displayName = "Synthetic", fingerprint = "fp-old")
        val model = model()
        assertTrue(model.shown().selectedMissing)
        model.onEvent(CalendarSettingsEvent.Pick(9))
        assertTrue("choose=9" in calendar.calls)
        assertEquals(9L, model.shown().setting.calendarId)
        assertFalse(model.shown().selectedMissing)

        calendar.available = false
        model.refresh()
        assertEquals(false, model.shown().available)
        assertEquals(emptyList<CalendarChoice>(), model.shown().calendars)

        calendar.available = true
        calendar.calendars = emptyList()
        model.refresh()
        assertEquals(emptyList<CalendarChoice>(), model.shown().calendars)
        assertTrue(model.shown().selectedMissing)
    }

    @Test
    fun turningOffOffersToRemoveTheAccessAndRevokeIsAnEffect() {
        access.granted = true
        calendar.setting.value = CalendarSettingView(directEnabled = true)
        val model = model()
        model.onEvent(CalendarSettingsEvent.Toggle(false))
        assertEquals(SettingsDialog.TURNED_OFF, model.shown().dialog)
        assertTrue(model.shown().revokeOffered)
        assertNull(model.shown().calendars)
        model.onEvent(CalendarSettingsEvent.Revoke)
        assertEquals(SettingsEffect.REVOKE, model.shown().effect)
        assertNull(model.shown().dialog)
        model.onEvent(CalendarSettingsEvent.EffectDone)
        model.onEvent(CalendarSettingsEvent.Toggle(true))
        model.onEvent(CalendarSettingsEvent.Toggle(false))
        model.onEvent(CalendarSettingsEvent.OpenSettings)
        assertEquals(SettingsEffect.OPEN_SETTINGS, model.shown().effect)
        model.onEvent(CalendarSettingsEvent.DismissDialog)
        assertNull(model.shown().dialog)
    }

    @Test
    fun aFailedWriteSaysSoAndBelowApi33TheDialogOpensSettings() {
        access.granted = true
        access.sdk = 30
        val model = model()
        calendar.outcome = CalendarOutcome.Failed
        model.onEvent(CalendarSettingsEvent.Toggle(true))
        assertTrue(model.shown().failed)
        assertNull(model.shown().busy)
        calendar.outcome = CalendarOutcome.Done
        model.onEvent(CalendarSettingsEvent.Toggle(false))
        assertFalse(model.shown().failed)
        assertFalse(model.shown().revokeOffered)
        assertEquals(SettingsDialog.TURNED_OFF, model.shown().dialog)
    }

    @Test
    fun removeAllAsksThenReportsAndAThrowSaysItFailed() {
        val model = model()
        model.onEvent(CalendarSettingsEvent.ConfirmRemoveAll)
        assertTrue(calendar.calls.isEmpty())
        model.onEvent(CalendarSettingsEvent.AskRemoveAll)
        assertEquals(SettingsDialog.REMOVE_ALL, model.shown().dialog)
        val gate = CompletableDeferred<Unit>()
        calendar.gate = gate
        model.onEvent(CalendarSettingsEvent.ConfirmRemoveAll)
        assertEquals(SettingsBusy.REMOVING, model.shown().busy)
        model.onEvent(CalendarSettingsEvent.Toggle(true))
        model.onEvent(CalendarSettingsEvent.Pick(7))
        gate.complete(Unit)
        assertEquals(RemoveAllReport(2, 0, 0, 0), model.shown().report)
        assertEquals(listOf("removeAll"), calendar.calls)
        model.onEvent(CalendarSettingsEvent.DismissReport)
        assertNull(model.shown().report)

        calendar.gate = null
        calendar.failWrite = IllegalStateException("synthetic lock")
        model.onEvent(CalendarSettingsEvent.AskRemoveAll)
        model.onEvent(CalendarSettingsEvent.ConfirmRemoveAll)
        assertTrue(model.shown().failed)
        assertNull(model.shown().report)
    }

    @Test
    fun aSettingReadThatFailsShowsOffAndTheVaultCloseIsTerminal() {
        calendar.failSection = IOException("synthetic")
        val model = model()
        assertFalse(model.shown().setting.directEnabled)
        data.closeVault()
        assertEquals(CalendarSettingsUiState.Closed, model.state.value)
        model.onEvent(CalendarSettingsEvent.Toggle(true))
        assertEquals(CalendarSettingsUiState.Closed, model.state.value)
    }

    // Reducer

    private val choices = Arb.element(FakeAppointmentCalendar.SYNTHETIC, FakeAppointmentCalendar.LOCAL)
    private val settings = Arb.bind(Arb.boolean(), Arb.element(7L, 9L).orNull()) { on, id -> CalendarSettingView(on, id, fingerprint = "fp-synthetic") }
    private val asks = Arb.element(PermissionAsk.entries)
    private val actions: Arb<CalendarSettingsAction> = Arb.choice(
        Arb.boolean().map { CalendarSettingsEvent.Toggle(it) },
        Arb.bind(Arb.boolean(), asks) { granted, ask -> CalendarSettingsEvent.PermissionResult(granted, ask) },
        Arb.long(1L..10L).map { CalendarSettingsEvent.Pick(it) },
        Arb.element(
            CalendarSettingsEvent.AskRemoveAll,
            CalendarSettingsEvent.ConfirmRemoveAll,
            CalendarSettingsEvent.DismissDialog,
            CalendarSettingsEvent.Revoke,
            CalendarSettingsEvent.OpenSettings,
            CalendarSettingsEvent.EffectDone,
            CalendarSettingsEvent.DismissReport,
        ),
        Arb.bind(settings, asks, Arb.int(26..37)) { setting, ask, sdk -> CalendarSettingsResult.Loaded(setting, ask, sdk) },
        Arb.bind(Arb.boolean(), Arb.list(choices, 0..2)) { available, list -> CalendarSettingsResult.Calendars(available, list) },
        Arb.bind(Arb.boolean(), Arb.boolean()) { ok, off -> CalendarSettingsResult.WriteDone(ok, off) },
        Arb.constant(CalendarSettingsResult.RemovedAll(RemoveAllReport(1, 1, 0, 0))),
        Arb.constant(CalendarSettingsResult.RemovedAll(null)),
    )

    @Test
    fun anySequenceListsCalendarsOnlyWhenReachableAndStartsWorkOnlyFromIdle() {
        runBlocking {
            checkAll(400, Arb.list(actions, 0..30)) { sequence ->
                var state: CalendarSettingsUiState = CalendarSettingsUiState.Loading
                for (action in sequence) {
                    val before = state
                    state = CalendarSettingsReducer.reduce(state, action)
                    val now = state as? CalendarSettingsUiState.Shown ?: continue
                    if (action is CalendarSettingsResult.Loaded && !(now.setting.directEnabled && now.access == PermissionAsk.ON)) {
                        assertNull(now.calendars)
                    }
                    val started = before is CalendarSettingsUiState.Shown && before.busy == null && now.busy != null
                    if (started) assertTrue(action is CalendarSettingsEvent)
                    if (now.busy == SettingsBusy.REMOVING && before is CalendarSettingsUiState.Shown && before.busy == null) {
                        assertEquals(SettingsDialog.REMOVE_ALL, before.dialog)
                    }
                }
                assertSame(CalendarSettingsUiState.Closed, CalendarSettingsReducer.reduce(CalendarSettingsUiState.Closed, CalendarSettingsEvent.Toggle(true)))
            }
        }
    }

    @Test
    fun theLoadingStateWaitsForTheSetting() {
        assertSame(CalendarSettingsUiState.Loading, CalendarSettingsReducer.reduce(CalendarSettingsUiState.Loading, CalendarSettingsEvent.Toggle(true)))
    }
}

/** The calendar permission without Android: a switch, a refusal count and an API level. */
internal class FakeCalendarAccess(var granted: Boolean = false, override var sdk: Int = 36) : CalendarAccessPort {
    var denials = 0

    override fun granted(): Boolean = granted

    override fun denials(): Int = denials

    override fun markDenied() {
        denials++
    }
}
