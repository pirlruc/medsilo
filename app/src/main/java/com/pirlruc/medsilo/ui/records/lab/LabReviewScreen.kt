package com.pirlruc.medsilo.ui.records.lab

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.domain.lab.AnalyteCatalogue
import com.pirlruc.medsilo.ui.records.ConfirmDialog
import com.pirlruc.medsilo.ui.records.LoadingState
import com.pirlruc.medsilo.ui.records.RecordsText
import com.pirlruc.medsilo.ui.records.RecordsTopBar
import com.pirlruc.medsilo.ui.records.TextRes
import com.pirlruc.medsilo.ui.records.TouchTarget
import com.pirlruc.medsilo.ui.records.currentLocale

/** Font scale from which a row stacks its fields. */
private const val STACK_FONT_SCALE = 1.5f

/**
 * Review and confirm lab values. Reads [state] only and reports what the person does through [onEvent]
 * (CUI-ARCH-001). [editing] is "Edit values" rather than reading a file. [onDone] leaves for the record once the review is saved or left.
 */
@Composable
fun LabReviewScreen(state: LabReviewUiState, editing: Boolean, onEvent: (LabReviewEvent) -> Unit, onDone: () -> Unit) {
    LaunchedEffect(state) {
        if (state == LabReviewUiState.Saved || state == LabReviewUiState.Left) onDone()
    }
    val back = { back(state, onEvent, onDone) }
    BackHandler(onBack = back)
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp).testTag(LabTags.SCREEN)) {
        RecordsTopBar(stringResource(if (editing) R.string.lab_edit_title else R.string.lab_review_title), back)
        Body(state, onEvent)
    }
}

/** A wiped review takes no events, so Back leaves directly; an open test picker closes first. */
private fun back(state: LabReviewUiState, onEvent: (LabReviewEvent) -> Unit, onDone: () -> Unit) {
    when {
        state == LabReviewUiState.Closed -> onDone()
        (state as? LabReviewUiState.Review)?.form?.picker is LabPicker.Analyte -> onEvent(LabReviewEvent.ClosePicker)
        else -> onEvent(LabReviewEvent.Cancel)
    }
}

@Composable
private fun Body(state: LabReviewUiState, onEvent: (LabReviewEvent) -> Unit) {
    when (state) {
        is LabReviewUiState.Processing -> Processing(state, onEvent)
        LabReviewUiState.NoText -> Outcome(R.string.lab_no_text, LabTags.NO_TEXT, onEvent, tips = R.string.lab_no_text_tips, byHand = true)
        is LabReviewUiState.Failed -> Outcome(LabText.failure(state.reason), LabTags.FAILED, onEvent, retry = true)
        LabReviewUiState.Gone -> Outcome(R.string.lab_gone, LabTags.GONE, onEvent)
        LabReviewUiState.Closed -> Outcome(R.string.lab_closed, LabTags.CLOSED, null)
        is LabReviewUiState.Review -> ReviewForm(state.form, saving = false, onEvent)
        is LabReviewUiState.Saving -> ReviewForm(state.form, saving = true, onEvent)
        LabReviewUiState.Loading, LabReviewUiState.Saved, LabReviewUiState.Left -> LoadingState()
    }
}

@Composable
private fun Processing(state: LabReviewUiState.Processing, onEvent: (LabReviewEvent) -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(24.dp).testTag(LabTags.PROCESSING),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(stringResource(R.string.lab_processing), style = MaterialTheme.typography.bodyLarge)
        if (state.pages > 0) {
            LinearProgressIndicator(progress = { state.page.toFloat() / state.pages }, modifier = Modifier.fillMaxWidth())
            Text(stringResource(R.string.lab_processing_page, state.page, state.pages), style = MaterialTheme.typography.bodyMedium)
        } else {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        OutlinedButton(onClick = {
            onEvent(LabReviewEvent.Cancel)
        }, modifier = Modifier.heightIn(min = TouchTarget).testTag(LabTags.CANCEL)) {
            Text(stringResource(R.string.action_cancel))
        }
    }
}

/** A terminal or retryable outcome with its actions; [onEvent] null shows the message alone. */
@Composable
private fun Outcome(
    message: Int,
    tag: String,
    onEvent: ((LabReviewEvent) -> Unit)?,
    tips: Int? = null,
    byHand: Boolean = false,
    retry: Boolean = false,
) {
    Column(
        Modifier.fillMaxWidth().padding(24.dp).testTag(tag),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(message), style = MaterialTheme.typography.titleMedium)
        tips?.let { Text(stringResource(it), style = MaterialTheme.typography.bodyMedium) }
        if (onEvent == null) return@Column
        if (byHand) Action(R.string.lab_add_by_hand, LabTags.ADD_BY_HAND) { onEvent(LabReviewEvent.AddByHand) }
        if (retry) Action(R.string.action_retry, LabTags.RETRY) { onEvent(LabReviewEvent.Retry) }
        OutlinedButton(onClick = {
            onEvent(LabReviewEvent.Cancel)
        }, modifier = Modifier.heightIn(min = TouchTarget).testTag(LabTags.LEAVE)) {
            Text(stringResource(R.string.action_back))
        }
    }
}

@Composable
private fun Action(label: Int, tag: String, onClick: () -> Unit) {
    Button(onClick = onClick, modifier = Modifier.heightIn(min = TouchTarget).testTag(tag)) { Text(stringResource(label)) }
}

@Composable
private fun ReviewForm(form: LabReviewForm, saving: Boolean, onEvent: (LabReviewEvent) -> Unit) {
    val choosing = form.picker as? LabPicker.Analyte
    val row = choosing?.let { form.rows.getOrNull(it.index) }
    if (!saving && choosing != null && row != null) {
        AnalytePanel(choosing, row, onEvent)
        return
    }
    val stacked = LocalDensity.current.fontScale >= STACK_FONT_SCALE
    val send: (LabReviewEvent) -> Unit = { if (!saving) onEvent(it) }
    Column(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { Banners(form, send) }
            item { Header(form, saving, send) }
            if (form.rows.isEmpty()) {
                item { Text(stringResource(R.string.lab_no_rows), modifier = Modifier.testTag(LabTags.NO_ROWS)) }
            }
            itemsIndexed(form.rows, key = { _, row -> row.key }) { index, row -> LabRowCard(index, row, !saving, stacked, send) }
            item { Footer(form, saving, send) }
        }
        BottomBar(form, saving, send)
    }
    if (!saving) Overlays(form, onEvent)
}

@Composable
private fun BottomBar(form: LabReviewForm, saving: Boolean, send: (LabReviewEvent) -> Unit) {
    if (saving) LinearProgressIndicator(Modifier.fillMaxWidth().testTag(LabTags.SAVING))
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = { send(LabReviewEvent.Cancel) },
            enabled = !saving,
            modifier = Modifier.weight(1f).heightIn(min = TouchTarget).testTag(LabTags.CANCEL),
        ) { Text(stringResource(R.string.action_cancel)) }
        Button(
            onClick = { send(LabReviewEvent.Confirm) },
            enabled = !saving && form.canConfirm,
            modifier = Modifier.weight(1f).heightIn(min = TouchTarget).testTag(LabTags.CONFIRM),
        ) { Text(stringResource(R.string.lab_confirm)) }
    }
}

@Composable
private fun Overlays(form: LabReviewForm, onEvent: (LabReviewEvent) -> Unit) {
    LabPickerDialog(form, onEvent)
    if (form.confirmDiscard) {
        ConfirmDialog(
            title = stringResource(R.string.lab_discard_title),
            body = stringResource(R.string.lab_discard_body),
            confirm = stringResource(R.string.lab_discard),
            onConfirm = { onEvent(LabReviewEvent.Discard) },
            onDismiss = { onEvent(LabReviewEvent.KeepEditing) },
        )
    }
}

@Composable
private fun Banners(form: LabReviewForm, onEvent: (LabReviewEvent) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        form.message?.let { message ->
            Banner(stringResource(LabText.message(message)), LabTags.MESSAGE, error = true) {
                IconButton(onClick = { onEvent(LabReviewEvent.DismissMessage) }, modifier = Modifier.testTag(LabTags.MESSAGE_DISMISS)) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.action_dismiss))
                }
            }
        }
        if (form.truncated) Banner(stringResource(R.string.lab_truncated, LabText.maxPages), LabTags.TRUNCATED, error = false)
        val issues = form.batchIssues.map(LabText::issue) + form.recordIssues.map(com.pirlruc.medsilo.ui.records.RecordsText::issue)
        if (issues.isNotEmpty()) Banner(issues.map { text(it) }.joinToString("\n"), LabTags.BATCH_ISSUES, error = true)
    }
}

@Composable
private fun Banner(message: String, tag: String, error: Boolean, action: @Composable () -> Unit = {}) {
    Surface(
        color = if (error) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth().testTag(tag),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(message, modifier = Modifier.weight(1f).padding(12.dp))
            action()
        }
    }
}

@Composable
private fun text(res: TextRes): String = if (res.arg == null) stringResource(res.id) else stringResource(res.id, res.arg)

@Composable
private fun Header(form: LabReviewForm, saving: Boolean, onEvent: (LabReviewEvent) -> Unit) {
    val locale = currentLocale()
    Column {
        form.date?.let { offer ->
            val day = RecordsText.day(offer.value, locale)
            Check(stringResource(R.string.lab_use_date, day), offer.use, !saving, LabTags.USE_DATE) {
                onEvent(LabReviewEvent.SetUseDate(it))
            }
        }
        form.lab?.let { offer ->
            Check(stringResource(R.string.lab_use_lab, offer.value), offer.use, !saving, LabTags.USE_LAB) {
                onEvent(LabReviewEvent.SetUseLab(it))
            }
        }
    }
}

@Composable
private fun Check(label: String, checked: Boolean, enabled: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = TouchTarget)
            .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
        Text(label, modifier = Modifier.padding(start = 8.dp))
    }
}

@Composable
private fun Footer(form: LabReviewForm, saving: Boolean, onEvent: (LabReviewEvent) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = { onEvent(LabReviewEvent.AddRow) },
            enabled = !saving,
            modifier = Modifier.heightIn(min = TouchTarget).testTag(LabTags.ADD_ROW),
        ) { Text(stringResource(R.string.lab_add_row)) }
        if (form.attachmentId != null) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = TouchTarget)
                    .toggleable(value = form.indexText, enabled = !saving, role = Role.Switch) { onEvent(LabReviewEvent.SetIndexText(it)) }
                    .testTag(LabTags.INDEX_TOGGLE),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.lab_index_toggle))
                    Text(stringResource(R.string.lab_index_hint), style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = form.indexText, onCheckedChange = null, enabled = !saving)
            }
        }
        Disclaimer()
    }
}

/** The fixed Q12 line: informational only, ranges as printed by the lab. */
@Composable
internal fun Disclaimer() {
    Text(
        stringResource(R.string.lab_disclaimer),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.testTag(LabTags.DISCLAIMER),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LabRowCard(index: Int, row: LabRowUi, enabled: Boolean, stacked: Boolean, onEvent: (LabReviewEvent) -> Unit) {
    Card(Modifier.fillMaxWidth().testTag(LabTags.row(index))) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            RowTop(index, row, enabled, onEvent)
            if (row.notes.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    LabText.notes(row.notes).forEach { note ->
                        Surface(color = MaterialTheme.colorScheme.tertiaryContainer, shape = MaterialTheme.shapes.small) {
                            Text(
                                stringResource(note),
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }
            Field(row.draft.rawName, R.string.lab_row_name, LabTags.name(index), enabled, Modifier.fillMaxWidth()) {
                onEvent(LabReviewEvent.SetName(index, it))
            }
            ValueFields(index, row, enabled, stacked, onEvent)
            RangeFields(index, row, enabled, stacked, onEvent)
            val issues = if (row.accepted) row.issues.sorted() else emptyList()
            if (issues.isNotEmpty()) {
                Text(
                    issues.map { text(LabText.issue(it)) }.joinToString("\n"),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.testTag(LabTags.issues(index)),
                )
            }
        }
    }
}

@Composable
private fun RowTop(index: Int, row: LabRowUi, enabled: Boolean, onEvent: (LabReviewEvent) -> Unit) {
    val locale = currentLocale()
    val analyte = row.draft.analyteId?.let(AnalyteCatalogue.default::byId)
    val keep = stringResource(R.string.lab_row_accept)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(
            checked = row.accepted,
            onCheckedChange = { onEvent(LabReviewEvent.ToggleAccept(index)) },
            enabled = enabled,
            modifier = Modifier.semantics { contentDescription = keep }.testTag(LabTags.accept(index)),
        )
        TextButton(
            onClick = { onEvent(LabReviewEvent.OpenPicker(LabPicker.Analyte(index))) },
            enabled = enabled,
            modifier = Modifier.weight(1f).heightIn(min = TouchTarget).testTag(LabTags.analyte(index)),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    analyte?.let {
                        LabText.name(it, locale)
                    } ?: stringResource(R.string.lab_row_unmatched),
                    style = MaterialTheme.typography.titleSmall,
                )
                analyte?.let { Text(stringResource(LabText.group(it.group)), style = MaterialTheme.typography.bodySmall) }
            }
            Icon(Icons.Filled.ArrowDropDown, contentDescription = stringResource(R.string.lab_row_choose_analyte))
        }
        IconButton(onClick = {
            onEvent(LabReviewEvent.Remove(index))
        }, enabled = enabled, modifier = Modifier.testTag(LabTags.remove(index))) {
            Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.lab_row_remove))
        }
    }
}

@Composable
private fun ValueFields(index: Int, row: LabRowUi, enabled: Boolean, stacked: Boolean, onEvent: (LabReviewEvent) -> Unit) {
    val comparator = @Composable { modifier: Modifier ->
        val label = stringResource(R.string.lab_row_comparator)
        OutlinedButton(
            onClick = { onEvent(LabReviewEvent.OpenPicker(LabPicker.Comparators(index))) },
            enabled = enabled,
            modifier = modifier.heightIn(min = TouchTarget).semantics { contentDescription = label }.testTag(LabTags.comparator(index)),
        ) { Text(LabText.comparator(row.draft.comparator)) }
    }
    val value = @Composable { modifier: Modifier ->
        Field(row.draft.value, R.string.lab_row_value, LabTags.value(index), enabled, modifier, KeyboardType.Decimal) {
            onEvent(LabReviewEvent.SetValue(index, it))
        }
    }
    val unit = @Composable { modifier: Modifier ->
        Field(row.draft.unit, R.string.lab_row_unit, LabTags.unit(index), enabled, modifier, trailing = {
            IconButton(onClick = {
                onEvent(LabReviewEvent.OpenPicker(LabPicker.Units(index)))
            }, enabled = enabled, modifier = Modifier.testTag(LabTags.unitPicker(index))) {
                Icon(Icons.Filled.ArrowDropDown, contentDescription = stringResource(R.string.lab_row_choose_unit))
            }
        }) { onEvent(LabReviewEvent.SetUnit(index, it)) }
    }
    if (stacked) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            comparator(Modifier)
            value(Modifier.fillMaxWidth())
            unit(Modifier.fillMaxWidth())
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            comparator(Modifier.width(64.dp))
            value(Modifier.weight(1f))
            unit(Modifier.weight(1f))
        }
    }
}

@Composable
private fun RangeFields(index: Int, row: LabRowUi, enabled: Boolean, stacked: Boolean, onEvent: (LabReviewEvent) -> Unit) {
    val low = @Composable { modifier: Modifier ->
        Field(row.draft.referenceLow.orEmpty(), R.string.lab_row_low, LabTags.low(index), enabled, modifier, KeyboardType.Decimal) {
            onEvent(LabReviewEvent.SetLow(index, it))
        }
    }
    val high = @Composable { modifier: Modifier ->
        Field(row.draft.referenceHigh.orEmpty(), R.string.lab_row_high, LabTags.high(index), enabled, modifier, KeyboardType.Decimal) {
            onEvent(LabReviewEvent.SetHigh(index, it))
        }
    }
    if (stacked) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            low(Modifier.fillMaxWidth())
            high(Modifier.fillMaxWidth())
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            low(Modifier.weight(1f))
            high(Modifier.weight(1f))
        }
    }
}

@Composable
private fun Field(
    value: String,
    label: Int,
    tag: String,
    enabled: Boolean,
    modifier: Modifier,
    keyboard: KeyboardType = KeyboardType.Text,
    trailing: (@Composable () -> Unit)? = null,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(stringResource(label)) },
        enabled = enabled,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        trailingIcon = trailing,
        modifier = modifier.testTag(tag),
    )
}
