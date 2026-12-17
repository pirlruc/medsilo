package com.pirlruc.medsilo.ui.appointments

import com.pirlruc.medsilo.domain.appointment.CalendarAccessRules
import com.pirlruc.medsilo.domain.appointment.PermissionAsk

/**
 * The app-wide facts behind the calendar permission row: the API level, Android's answer, and how often the person said
 * no. It holds nothing about a person; the production one keeps one counter in a plain preferences file.
 */
interface CalendarAccessPort {
    val sdk: Int

    /** Both `READ_CALENDAR` and `WRITE_CALENDAR` are granted. */
    fun granted(): Boolean

    /** How often the permission dialog was refused. */
    fun denials(): Int

    /** Records one more refusal. */
    fun markDenied()

    /** What the permission row offers now. */
    fun ask(): PermissionAsk = CalendarAccessRules.ask(granted(), denials())
}

/** What the settings screen is doing. */
enum class SettingsBusy { ASKING, SAVING, REMOVING }

/** The dialog on top of the settings screen. */
enum class SettingsDialog {
    /** Calendar updates were just turned off: offer to remove the calendar access (or open the app's settings). */
    TURNED_OFF,

    /** "Remove all calendar events for this person?" */
    REMOVE_ALL,
}

/** Something the route must do once with the activity, then answer with `EffectDone`. */
enum class SettingsEffect { ASK_PERMISSION, OPEN_SETTINGS, REVOKE }

/** The calendar settings of the open person (CUI-ARCH-001). [Closed] is terminal. */
sealed interface CalendarSettingsUiState {
    data object Loading : CalendarSettingsUiState

    /**
     * [available] and [calendars] are read only while calendar updates are on and the permission is granted; null means
     * not read. [failed] says the last write did not go through.
     */
    data class Shown(
        val setting: CalendarSettingView,
        val access: PermissionAsk,
        val sdk: Int,
        val available: Boolean? = null,
        val calendars: List<CalendarChoice>? = null,
        val busy: SettingsBusy? = null,
        val dialog: SettingsDialog? = null,
        val effect: SettingsEffect? = null,
        val report: RemoveAllReport? = null,
        val failed: Boolean = false,
    ) : CalendarSettingsUiState {
        /** A calendar was chosen and it is not listed any more as the same calendar: "Choose a calendar again". */
        val selectedMissing: Boolean
            get() = setting.calendarId != null &&
                calendars != null &&
                calendars.none { it.id == setting.calendarId && it.fingerprint == setting.fingerprint }

        /** API 33 and later can give the permission back; below, the app's settings page is offered instead. */
        val revokeOffered: Boolean get() = sdk >= REVOKE_API
    }

    data object Closed : CalendarSettingsUiState

    companion object {
        /** `Build.VERSION_CODES.TIRAMISU`: the first level with `revokeSelfPermissionsOnKill`. */
        const val REVOKE_API: Int = 33
    }
}

/** Anything the settings reducer handles. */
sealed interface CalendarSettingsAction

/** What the person did. */
sealed interface CalendarSettingsEvent : CalendarSettingsAction {
    /** The "Keep calendar events up to date" switch, or "Allow calendar access" with [on] true. */
    data class Toggle(val on: Boolean) : CalendarSettingsEvent

    /** The permission dialog answered; [access] is the row's state after it. */
    data class PermissionResult(val granted: Boolean, val access: PermissionAsk) : CalendarSettingsEvent

    data class Pick(val calendarId: Long) : CalendarSettingsEvent

    data object AskRemoveAll : CalendarSettingsEvent

    data object ConfirmRemoveAll : CalendarSettingsEvent

    data object DismissDialog : CalendarSettingsEvent

    data object Revoke : CalendarSettingsEvent

    data object OpenSettings : CalendarSettingsEvent

    data object EffectDone : CalendarSettingsEvent

    data object DismissReport : CalendarSettingsEvent
}

/** What came back. */
sealed interface CalendarSettingsResult : CalendarSettingsAction {
    data class Loaded(val setting: CalendarSettingView, val access: PermissionAsk, val sdk: Int) : CalendarSettingsResult

    data class Calendars(val available: Boolean, val calendars: List<CalendarChoice>) : CalendarSettingsResult

    /** A write finished; [ok] false shows "That did not work". [turnedOff] opens the access dialog. */
    data class WriteDone(val ok: Boolean, val turnedOff: Boolean = false) : CalendarSettingsResult

    /** [report] null: Remove all threw. */
    data class RemovedAll(val report: RemoveAllReport?) : CalendarSettingsResult
}

/** The one reducer of the calendar settings. Pure; property-tested. */
object CalendarSettingsReducer {
    fun reduce(state: CalendarSettingsUiState, action: CalendarSettingsAction): CalendarSettingsUiState = when (state) {
        CalendarSettingsUiState.Loading ->
            (action as? CalendarSettingsResult.Loaded)?.let { CalendarSettingsUiState.Shown(it.setting, it.access, it.sdk) } ?: state
        is CalendarSettingsUiState.Shown -> shown(state, action)
        CalendarSettingsUiState.Closed -> state
    }

    private fun shown(state: CalendarSettingsUiState.Shown, action: CalendarSettingsAction): CalendarSettingsUiState.Shown = when (action) {
        is CalendarSettingsResult.Loaded -> loaded(state, action)
        is CalendarSettingsResult.Calendars -> state.copy(available = action.available, calendars = action.calendars)
        is CalendarSettingsResult.WriteDone -> state.copy(
            busy = null,
            failed = !action.ok,
            dialog = if (action.ok && action.turnedOff && state.access == PermissionAsk.ON) SettingsDialog.TURNED_OFF else state.dialog,
        )
        is CalendarSettingsResult.RemovedAll -> state.copy(busy = null, report = action.report, failed = action.report == null)
        is CalendarSettingsEvent -> if (state.busy == null) event(state, action) else busyEvent(state, action)
    }

    private fun loaded(state: CalendarSettingsUiState.Shown, action: CalendarSettingsResult.Loaded): CalendarSettingsUiState.Shown {
        val reachable = action.setting.directEnabled && action.access == PermissionAsk.ON
        return state.copy(
            setting = action.setting,
            access = action.access,
            sdk = action.sdk,
            available = state.available.takeIf { reachable },
            calendars = state.calendars.takeIf { reachable },
        )
    }

    /** While busy only the permission answer and the end of a launch count. */
    private fun busyEvent(state: CalendarSettingsUiState.Shown, event: CalendarSettingsEvent): CalendarSettingsUiState.Shown =
        when (event) {
            is CalendarSettingsEvent.PermissionResult -> if (state.busy == SettingsBusy.ASKING) answered(state, event) else state
            CalendarSettingsEvent.EffectDone -> state.copy(effect = null)
            else -> state
        }

    private fun answered(state: CalendarSettingsUiState.Shown, event: CalendarSettingsEvent.PermissionResult) =
        state.copy(access = event.access, busy = if (event.granted) SettingsBusy.SAVING else null)

    private fun event(state: CalendarSettingsUiState.Shown, event: CalendarSettingsEvent): CalendarSettingsUiState.Shown = when (event) {
        is CalendarSettingsEvent.Toggle -> if (event.on) turnOn(state) else state.copy(busy = SettingsBusy.SAVING, failed = false)
        is CalendarSettingsEvent.Pick -> state.copy(busy = SettingsBusy.SAVING, failed = false)
        CalendarSettingsEvent.EffectDone -> state.copy(effect = null)
        CalendarSettingsEvent.DismissReport -> state.copy(report = null, failed = false)
        is CalendarSettingsEvent.PermissionResult -> state
        else -> dialog(state, event)
    }

    /** Remove all asks first; the turned-off dialog leads to revoking or to the app's settings. */
    private fun dialog(state: CalendarSettingsUiState.Shown, event: CalendarSettingsEvent): CalendarSettingsUiState.Shown = when (event) {
        CalendarSettingsEvent.AskRemoveAll -> state.copy(dialog = SettingsDialog.REMOVE_ALL, report = null)
        CalendarSettingsEvent.ConfirmRemoveAll ->
            if (state.dialog ==
                SettingsDialog.REMOVE_ALL
            ) {
                state.copy(dialog = null, busy = SettingsBusy.REMOVING, failed = false)
            } else {
                state
            }
        CalendarSettingsEvent.Revoke -> state.copy(dialog = null, effect = SettingsEffect.REVOKE)
        CalendarSettingsEvent.OpenSettings -> state.copy(dialog = null, effect = SettingsEffect.OPEN_SETTINGS)
        else -> state.copy(dialog = null)
    }

    /** On: write at once when granted, ask when Android still shows the dialog, otherwise open the app's settings. */
    private fun turnOn(state: CalendarSettingsUiState.Shown): CalendarSettingsUiState.Shown = when (state.access) {
        PermissionAsk.ON -> state.copy(busy = SettingsBusy.SAVING, failed = false)
        PermissionAsk.ASK -> state.copy(busy = SettingsBusy.ASKING, effect = SettingsEffect.ASK_PERMISSION, failed = false)
        PermissionAsk.BLOCKED -> state.copy(effect = SettingsEffect.OPEN_SETTINGS)
    }
}
