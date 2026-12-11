package com.pirlruc.medsilo.ui.readings

import com.pirlruc.medsilo.data.BatchDeleteResult
import com.pirlruc.medsilo.data.DeleteResult
import com.pirlruc.medsilo.data.GlucoseSetting
import com.pirlruc.medsilo.data.ImportBatch
import com.pirlruc.medsilo.data.SettingSaveResult
import com.pirlruc.medsilo.domain.lab.AnalyteCatalogue
import com.pirlruc.medsilo.domain.reading.GlucoseDisplay
import com.pirlruc.medsilo.domain.reading.GlucoseUnit
import com.pirlruc.medsilo.domain.reading.ReadingKind
import com.pirlruc.medsilo.ui.records.Load
import java.math.BigDecimal

/** The display-range form, in the unit the person picked. [invalid] after a refused save; [saving] while it runs. */
data class SettingsForm(val unit: GlucoseUnit, val low: String, val high: String, val invalid: Boolean = false, val saving: Boolean = false)

/** What covers the readings content. Settings render in-window (text fields never go in a dialog under test). */
sealed interface ReadingsPanel {
    data class Settings(val form: SettingsForm) : ReadingsPanel

    /** Where the default display range comes from. */
    data object Info : ReadingsPanel
}

/** A question asked before a destructive change. */
sealed interface ReadingsConfirm {
    data class Delete(val id: String) : ReadingsConfirm

    /** Undo an import: delete the [rows] that still carry [batchId]. */
    data class Undo(val batchId: String, val rows: Int) : ReadingsConfirm
}

/** A short message above the content. Nothing in it is a value. */
sealed interface ReadingsNotice {
    data object Deleted : ReadingsNotice

    data object NotFound : ReadingsNotice

    data class Undone(val count: Int) : ReadingsNotice

    /** The vault closed under the change, or it threw: nothing was changed. */
    data object Failed : ReadingsNotice
}

/** The readings overview (CUI-ARCH-001). [Closed] is terminal: readings, stats and imports are dropped. */
sealed interface ReadingsUiState {
    data class Open(
        val kind: ReadingKind = ReadingKind.GLUCOSE,
        val days: Int = ReadingsViews.DEFAULT_DAYS,
        val setting: GlucoseSetting = GlucoseSetting.DEFAULT,
        val view: Load<ReadingsView> = Load.Loading,
        val imports: List<ImportBatch> = emptyList(),
        val openDay: Long? = null,
        val panel: ReadingsPanel? = null,
        val confirm: ReadingsConfirm? = null,
        val notice: ReadingsNotice? = null,
        /** A delete or undo is running; another is refused. */
        val busy: Boolean = false,
        /** Bumped by Retry so the same window is read again. */
        val generation: Int = 0,
    ) : ReadingsUiState

    data object Closed : ReadingsUiState
}

/** Anything the readings reducer handles. */
sealed interface ReadingsAction

/** What the person did on the readings screen. */
sealed interface ReadingsEvent : ReadingsAction {
    data class SelectKind(val kind: ReadingKind) : ReadingsEvent

    data class SelectDays(val days: Int) : ReadingsEvent

    /** Opens or closes the readings of one local day. */
    data class ToggleDay(val epochDay: Long) : ReadingsEvent

    data class AskDelete(val id: String) : ReadingsEvent

    data class AskUndo(val batchId: String, val rows: Int) : ReadingsEvent

    /** Yes to the open question. */
    data object Confirm : ReadingsEvent

    data object DismissConfirm : ReadingsEvent

    data object OpenSettings : ReadingsEvent

    data class SetUnit(val unit: GlucoseUnit) : ReadingsEvent

    data class SetLow(val text: String) : ReadingsEvent

    data class SetHigh(val text: String) : ReadingsEvent

    data object SaveSettings : ReadingsEvent

    data object OpenInfo : ReadingsEvent

    data object ClosePanel : ReadingsEvent

    data object DismissNotice : ReadingsEvent

    data object Retry : ReadingsEvent
}

/** What came back from the database. [ViewLoaded] names the window it belongs to, so a stale one is dropped. */
sealed interface ReadingsResult : ReadingsAction {
    /** [setting] is the one the view was built with; null when the read failed. */
    data class ViewLoaded(val kind: ReadingKind, val days: Int, val view: Load<ReadingsView>, val setting: GlucoseSetting? = null) :
        ReadingsResult

    data class ImportsLoaded(val imports: List<ImportBatch>) : ReadingsResult

    /** [result] null: the call threw. */
    data class DeleteDone(val result: DeleteResult?) : ReadingsResult

    data class UndoDone(val result: BatchDeleteResult?) : ReadingsResult

    data class SettingSaved(val result: SettingSaveResult?) : ReadingsResult
}

/** The one reducer of the readings screen. Pure. */
object ReadingsReducer {
    fun reduce(state: ReadingsUiState, action: ReadingsAction): ReadingsUiState = when (state) {
        ReadingsUiState.Closed -> state
        is ReadingsUiState.Open -> when (action) {
            is ReadingsResult -> result(state, action)
            is ReadingsEvent -> if (state.panel is ReadingsPanel.Settings) SettingsForms.reduce(state, action) else event(state, action)
        }
    }

    private fun kind(state: ReadingsUiState.Open, kind: ReadingKind): ReadingsUiState.Open =
        if (kind == state.kind) state else state.copy(kind = kind, view = Load.Loading, openDay = null)

    /** A window outside [ReadingsViews.WINDOWS] or the current one changes nothing. */
    private fun days(state: ReadingsUiState.Open, days: Int): ReadingsUiState.Open =
        if (days == state.days || days !in ReadingsViews.WINDOWS) state else state.copy(days = days, view = Load.Loading, openDay = null)

    private fun event(state: ReadingsUiState.Open, event: ReadingsEvent): ReadingsUiState.Open = when (event) {
        is ReadingsEvent.SelectKind -> kind(state, event.kind)
        is ReadingsEvent.SelectDays -> days(state, event.days)
        is ReadingsEvent.ToggleDay -> state.copy(openDay = event.epochDay.takeIf { it != state.openDay })
        ReadingsEvent.Retry -> if (state.view == Load.Failed) state.copy(view = Load.Loading, generation = state.generation + 1) else state
        else -> dialog(state, event)
    }

    private fun dialog(state: ReadingsUiState.Open, event: ReadingsEvent): ReadingsUiState.Open = when (event) {
        is ReadingsEvent.AskDelete -> if (state.busy) state else state.copy(confirm = ReadingsConfirm.Delete(event.id))
        is ReadingsEvent.AskUndo -> if (state.busy) state else state.copy(confirm = ReadingsConfirm.Undo(event.batchId, event.rows))
        ReadingsEvent.Confirm -> if (state.confirm == null || state.busy) state else state.copy(confirm = null, busy = true, notice = null)
        ReadingsEvent.DismissConfirm -> state.copy(confirm = null)
        else -> panel(state, event)
    }

    private fun panel(state: ReadingsUiState.Open, event: ReadingsEvent): ReadingsUiState.Open = when (event) {
        ReadingsEvent.OpenSettings -> state.copy(panel = ReadingsPanel.Settings(SettingsForms.of(state.setting)))
        ReadingsEvent.OpenInfo -> state.copy(panel = ReadingsPanel.Info)
        ReadingsEvent.ClosePanel -> state.copy(panel = null)
        ReadingsEvent.DismissNotice -> state.copy(notice = null)
        else -> state
    }

    private fun notice(result: DeleteResult?): ReadingsNotice = when (result) {
        DeleteResult.Deleted -> ReadingsNotice.Deleted
        DeleteResult.NotFound -> ReadingsNotice.NotFound
        DeleteResult.Locked, null -> ReadingsNotice.Failed
    }

    /** A view for a kind or window the user has since left is dropped. */
    private fun loaded(state: ReadingsUiState.Open, result: ReadingsResult.ViewLoaded): ReadingsUiState.Open =
        if (result.kind == state.kind && result.days == state.days) {
            state.copy(view = result.view, setting = result.setting ?: state.setting)
        } else {
            state
        }

    private fun result(state: ReadingsUiState.Open, result: ReadingsResult): ReadingsUiState.Open = when (result) {
        is ReadingsResult.ViewLoaded -> loaded(state, result)
        is ReadingsResult.ImportsLoaded -> state.copy(imports = result.imports)
        is ReadingsResult.DeleteDone -> state.copy(busy = false, notice = notice(result.result))
        is ReadingsResult.UndoDone -> state.copy(
            busy = false,
            notice = (result.result as? BatchDeleteResult.Deleted)?.let { ReadingsNotice.Undone(it.count) } ?: ReadingsNotice.Failed,
        )
        is ReadingsResult.SettingSaved -> SettingsForms.saved(state, result.result)
    }
}

/** The display-range form: filling it from the setting, unit changes, and checking it. Pure. */
object SettingsForms {
    private val catalogue = AnalyteCatalogue.default
    private val PLAIN = Regex("[0-9]{1,6}([.][0-9]{1,4})?")

    /** The form for [setting]: its range shown in its display unit. */
    fun of(setting: GlucoseSetting): SettingsForm {
        val range = setting.range
        if (range.unit == setting.displayUnit) return SettingsForm(setting.displayUnit, plain(range.low), plain(range.high))
        return SettingsForm(
            setting.displayUnit,
            convert(plain(range.low), range.unit, setting.displayUnit),
            convert(plain(range.high), range.unit, setting.displayUnit),
        )
    }

    /** The setting the form describes, or null when the range is not `0 < low < high` within plausible values. */
    fun setting(form: SettingsForm): GlucoseSetting? {
        val low = decimal(form.low) ?: return null
        val high = decimal(form.high) ?: return null
        return GlucoseDisplay.rangeFromDisplay(low, high, form.unit, catalogue)?.let { GlucoseSetting(form.unit, it) }
    }

    /** [text] in [from] shown in [to]; unchanged when it is not a number. */
    fun convert(text: String, from: GlucoseUnit, to: GlucoseUnit): String {
        val value = decimal(text) ?: return text
        val mgdl = GlucoseDisplay.mgdlOf(value, from.symbol, catalogue) ?: return text
        return GlucoseDisplay.toDisplay(mgdl, to, catalogue)?.let(::plain) ?: text
    }

    internal fun reduce(state: ReadingsUiState.Open, event: ReadingsEvent): ReadingsUiState.Open {
        val form = (state.panel as ReadingsPanel.Settings).form
        if (form.saving) return state
        val next = when (event) {
            is ReadingsEvent.SetUnit -> form.copy(
                unit = event.unit,
                low = convert(form.low, form.unit, event.unit),
                high = convert(form.high, form.unit, event.unit),
            )
            is ReadingsEvent.SetLow -> form.copy(low = event.text, invalid = false)
            is ReadingsEvent.SetHigh -> form.copy(high = event.text, invalid = false)
            ReadingsEvent.SaveSettings -> if (setting(form) == null) form.copy(invalid = true) else form.copy(saving = true)
            ReadingsEvent.ClosePanel -> return state.copy(panel = null)
            else -> form
        }
        return state.copy(panel = ReadingsPanel.Settings(next))
    }

    internal fun saved(state: ReadingsUiState.Open, result: SettingSaveResult?): ReadingsUiState.Open {
        val form = (state.panel as? ReadingsPanel.Settings)?.form ?: return state
        return when (result) {
            SettingSaveResult.Saved -> state.copy(panel = null, setting = setting(form) ?: state.setting)
            SettingSaveResult.Invalid -> state.copy(panel = ReadingsPanel.Settings(form.copy(saving = false, invalid = true)))
            SettingSaveResult.Locked, null -> state.copy(panel = null, notice = ReadingsNotice.Failed)
        }
    }

    private fun decimal(text: String): BigDecimal? = text.trim().replace(',', '.').takeIf(PLAIN::matches)?.let(::BigDecimal)

    private fun plain(value: BigDecimal): String = value.stripTrailingZeros().let { it.setScale(maxOf(it.scale(), 0)) }.toPlainString()
}
