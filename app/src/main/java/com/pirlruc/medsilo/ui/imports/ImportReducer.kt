package com.pirlruc.medsilo.ui.imports

import com.pirlruc.medsilo.data.BatchDeleteResult
import com.pirlruc.medsilo.data.ImportResult
import com.pirlruc.medsilo.data.health.HealthAvailability
import com.pirlruc.medsilo.domain.reading.ReadingKind
import com.pirlruc.medsilo.domain.reading.csv.CsvHints
import com.pirlruc.medsilo.domain.reading.csv.CsvNeed

/**
 * The one reducer of the import screen. Pure; property-tested. Confirm is accepted only from a complete preview and
 * moves to [ImportStep.Saving] in the same step, so a second tap finds no preview. [ImportStep.Closed] accepts nothing.
 */
object ImportReducer {
    fun reduce(state: ImportUiState, action: ImportAction): ImportUiState {
        val step = state.step
        if (step == ImportStep.Closed) return state
        if (action is ImportResultAction.Checked) {
            return state.copy(health = state.health.copy(availability = action.availability, granted = action.granted))
        }
        return when (step) {
            ImportStep.Idle -> idle(state, action)
            is ImportStep.Reading -> reading(state, step, action)
            is ImportStep.Preview -> preview(state, step, action)
            else -> finishing(state, step, action)
        }
    }

    private fun finishing(state: ImportUiState, step: ImportStep, action: ImportAction): ImportUiState = when (step) {
        is ImportStep.Saving -> if (action is ImportResultAction.SaveDone) state.copy(step = saved(step, action.result)) else state
        is ImportStep.Done -> done(state, step, action)
        is ImportStep.Failed -> if (action == ImportEvent.Cancel) state.copy(step = ImportStep.Idle) else state
        else -> state
    }

    private fun idle(state: ImportUiState, action: ImportAction): ImportUiState {
        val health = state.health
        return when (action) {
            is ImportEvent.Picked -> picked(state, action.chosen)
            is ImportEvent.Start -> if (canRead(state, action.kind)) {
                state.copy(step = ImportStep.Reading(action.kind), health = health.copy(missing = null))
            } else {
                state
            }
            is ImportEvent.SetWindow -> state.copy(health = health.copy(window = action.window))
            is ImportEvent.ShowHow -> state.copy(health = health.copy(showHow = action.show))
            is ImportEvent.PermissionAnswered -> state.copy(health = answered(health, action))
            else -> state
        }
    }

    private fun picked(state: ImportUiState, chosen: Boolean): ImportUiState =
        if (chosen && state.origin == ImportOrigin.FILE) state.copy(step = ImportStep.Reading(ReadingKind.GLUCOSE)) else state

    private fun canRead(state: ImportUiState, kind: ReadingKind): Boolean = state.origin == ImportOrigin.HEALTH_CONNECT &&
        state.health.availability == HealthAvailability.AVAILABLE &&
        kind in state.health.granted

    private fun answered(health: HealthPanel, answer: ImportEvent.PermissionAnswered): HealthPanel {
        val kind = answer.kind
        return if (answer.allowed) {
            health.copy(granted = health.granted + kind, declined = health.declined - kind, missing = null)
        } else {
            health.copy(granted = health.granted - kind, declined = health.declined + (kind to (health.declined[kind] ?: 0) + 1))
        }
    }

    private fun reading(state: ImportUiState, step: ImportStep.Reading, action: ImportAction): ImportUiState = when (action) {
        is ImportResultAction.Prepared -> state.copy(step = ImportStep.Preview(action.summary))
        is ImportResultAction.ReadFailed -> if (action.reason == ImportFailure.PERMISSION_MISSING) {
            val health = state.health
            state.copy(step = ImportStep.Idle, health = health.copy(granted = health.granted - step.kind, missing = step.kind))
        } else {
            state.copy(step = ImportStep.Failed(action.reason))
        }
        ImportEvent.Cancel -> state.copy(step = ImportStep.Idle)
        else -> state
    }

    private fun preview(state: ImportUiState, step: ImportStep.Preview, action: ImportAction): ImportUiState = when (action) {
        is ImportEvent.ChooseUnit -> chosen(state, step, step.choices.copy(unit = action.unit))
        is ImportEvent.ChooseOrder -> chosen(state, step, step.choices.copy(dateOrder = action.order))
        ImportEvent.Confirm -> if (step.canConfirm) state.copy(step = ImportStep.Saving(step.summary)) else state
        ImportEvent.Cancel -> state.copy(step = ImportStep.Idle)
        else -> state
    }

    /** Records a choice; once every need is answered the file is read again with the choices. */
    private fun chosen(state: ImportUiState, step: ImportStep.Preview, choices: CsvHints): ImportUiState {
        val needs = step.summary.needs
        if (needs.isEmpty()) return state
        val complete = (CsvNeed.UNIT !in needs || choices.unit != null) && (CsvNeed.DATE_ORDER !in needs || choices.dateOrder != null)
        return state.copy(step = if (complete) ImportStep.Reading(step.summary.kind, choices) else step.copy(choices = choices))
    }

    private fun saved(step: ImportStep.Saving, result: ImportResult?): ImportStep = when (result) {
        is ImportResult.Saved -> ImportStep.Done(result.inserted, result.duplicates + step.summary.skipped, result.batchId)
        is ImportResult.Invalid -> ImportStep.Failed(ImportFailure.REFUSED)
        ImportResult.Locked -> ImportStep.Failed(ImportFailure.LOCKED)
        null -> ImportStep.Failed(ImportFailure.SAVE_FAILED)
    }

    private fun done(state: ImportUiState, step: ImportStep.Done, action: ImportAction): ImportUiState = when {
        action == ImportEvent.Undo && step.batchId != null && step.undo in setOf(UndoState.AVAILABLE, UndoState.FAILED) ->
            state.copy(step = step.copy(undo = UndoState.RUNNING))
        action is ImportResultAction.UndoDone && step.undo == UndoState.RUNNING -> state.copy(step = undone(step, action.result))
        action == ImportEvent.Cancel && step.undo != UndoState.RUNNING -> state.copy(step = ImportStep.Idle)
        else -> state
    }

    private fun undone(step: ImportStep.Done, result: BatchDeleteResult?): ImportStep.Done = when (result) {
        is BatchDeleteResult.Deleted -> step.copy(undo = UndoState.DONE, undone = result.count)
        else -> step.copy(undo = UndoState.FAILED)
    }
}
