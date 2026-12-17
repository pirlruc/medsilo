package com.pirlruc.medsilo.ui.records

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.domain.record.AttachmentInfo
import com.pirlruc.medsilo.domain.record.MedicalRecord
import com.pirlruc.medsilo.domain.record.RecordDetails
import com.pirlruc.medsilo.domain.record.RecordType
import com.pirlruc.medsilo.ui.appointments.AppointmentTags
import com.pirlruc.medsilo.ui.appointments.AppointmentText
import com.pirlruc.medsilo.ui.records.lab.LabResultsSection
import com.pirlruc.medsilo.ui.records.lab.LabTags
import java.time.LocalDate

@Composable
fun RecordDetailScreen(
    state: RecordDetailUiState,
    onEvent: (RecordDetailEvent) -> Unit,
    onEdit: () -> Unit,
    onOpenFile: (String) -> Unit,
    onPickFile: () -> Unit,
    onTakePhoto: () -> Unit,
    onLab: (attachmentId: String?) -> Unit,
    onBack: () -> Unit,
    onTrend: (analyteId: String) -> Unit = {},
    visit: VisitLink? = null,
) {
    val record = (state.record as? Load.Ready)?.value
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp).testTag(RecordsTags.DETAIL)) {
        RecordsTopBar(record?.title ?: stringResource(R.string.record_title), onBack) {
            if (record != null) {
                IconButton(onClick = onEdit, modifier = Modifier.testTag(RecordsTags.EDIT)) {
                    Icon(Icons.Filled.Edit, contentDescription = stringResource(R.string.record_edit))
                }
                IconButton(onClick = { onEvent(RecordDetailEvent.RequestDelete) }, modifier = Modifier.testTag(RecordsTags.DELETE)) {
                    Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.record_delete))
                }
            }
        }
        when (val load = state.record) {
            Load.Loading -> LoadingState()
            Load.Failed -> ErrorState(stringResource(R.string.record_load_failed)) { onEvent(RecordDetailEvent.Retry) }
            is Load.Ready -> if (load.value == null) {
                MessageState(stringResource(R.string.record_missing), RecordsTags.MISSING)
            } else {
                val actions = FileActions(onOpenFile, onPickFile, onTakePhoto, onLab, onTrend)
                RecordBody(load.value, state, onEvent, actions, visit)
            }
        }
    }
    state.confirm?.let { ConfirmFor(it, onEvent) }
}

/** What the files and lab sections can do; grouped to keep parameter lists short. [lab] null is "Edit values". */
private class FileActions(
    val open: (String) -> Unit,
    val pick: () -> Unit,
    val photo: () -> Unit,
    val lab: (String?) -> Unit,
    val trend: (String) -> Unit,
)

@Composable
private fun ConfirmFor(confirm: DetailConfirm, onEvent: (RecordDetailEvent) -> Unit) {
    val record = confirm == DetailConfirm.DeleteRecord
    ConfirmDialog(
        title = stringResource(if (record) R.string.record_delete_title else R.string.attachment_remove_title),
        body = stringResource(if (record) R.string.record_delete_body else R.string.attachment_remove_body),
        confirm = stringResource(if (record) R.string.record_delete else R.string.attachment_remove),
        onConfirm = { onEvent(RecordDetailEvent.Confirm) },
        onDismiss = { onEvent(RecordDetailEvent.DismissConfirm) },
    )
}

@Composable
private fun RecordBody(
    record: MedicalRecord,
    state: RecordDetailUiState,
    onEvent: (RecordDetailEvent) -> Unit,
    actions: FileActions,
    visit: VisitLink?,
) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(120.dp),
        contentPadding = PaddingValues(bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        full { Facts(record) }
        visit?.let { link -> full { VisitBackLink(link) } }
        if (record.type == RecordType.LAB_PANEL || state.labResults.isNotEmpty()) {
            full { LabResultsSection(state.labResults, onEdit = { actions.lab(null) }, onTrend = actions.trend) }
        }
        full { FilesHeader(state, onEvent, actions) }
        if (record.attachments.isEmpty()) {
            full { Text(stringResource(R.string.record_no_files), style = MaterialTheme.typography.bodyMedium) }
        }
        items(record.attachments, key = { it.id }) { info ->
            AttachmentTile(info, state.thumbnails[info.id], TileActions({ actions.open(info.id) }, { actions.lab(info.id) })) {
                onEvent(RecordDetailEvent.RequestRemove(info.id))
            }
        }
    }
}

private fun LazyGridScope.full(content: @Composable () -> Unit) {
    item(span = { GridItemSpan(maxLineSpan) }) { content() }
}

@Composable
private fun Facts(record: MedicalRecord) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(R.string.record_type_date, stringResource(RecordsText.type(record.type)), dateText(record)),
            style = MaterialTheme.typography.titleMedium,
        )
        Fact(R.string.field_provider, record.provider)
        DetailFacts(record.details)
        Fact(R.string.field_notes, record.notes)
        if (record.tags.isNotEmpty()) {
            Fact(R.string.field_tags, record.tags.joinToString(" · "))
        }
    }
}

@Composable
private fun DetailFacts(details: RecordDetails) {
    when (details) {
        RecordDetails.Other, RecordDetails.LabPanel, is RecordDetails.SickLeave -> Unit
        is RecordDetails.Consultation -> {
            Fact(R.string.field_specialty, details.specialty)
            Fact(R.string.field_clinician, details.clinician)
        }
        is RecordDetails.Exam -> Fact(R.string.field_exam_kind, details.examKind)
        is RecordDetails.Vaccine -> {
            Fact(R.string.field_dose, details.doseLabel)
            Fact(R.string.field_lot, details.lotNumber)
        }
    }
}

@Composable
private fun Fact(label: Int, value: String?) {
    if (value == null) return
    Column {
        Text(stringResource(label), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun FilesHeader(state: RecordDetailUiState, onEvent: (RecordDetailEvent) -> Unit, actions: FileActions) {
    Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.record_files), style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = actions.pick,
                enabled = !state.importing,
                modifier = Modifier.weight(1f).heightIn(min = TouchTarget).testTag(RecordsTags.ADD_FILE),
            ) {
                Icon(Icons.Filled.UploadFile, contentDescription = null)
                Text(stringResource(R.string.record_add_file), modifier = Modifier.padding(start = 8.dp))
            }
            OutlinedButton(
                onClick = actions.photo,
                enabled = !state.importing,
                modifier = Modifier.weight(1f).heightIn(min = TouchTarget).testTag(RecordsTags.TAKE_PHOTO),
            ) {
                Icon(Icons.Filled.PhotoCamera, contentDescription = null)
                Text(stringResource(R.string.record_take_photo), modifier = Modifier.padding(start = 8.dp))
            }
        }
        if (state.importing) {
            LinearProgressIndicator(Modifier.fillMaxWidth().testTag(RecordsTags.IMPORTING))
        }
        state.notice?.let { Notice(it, onEvent) }
    }
}

@Composable
private fun Notice(notice: DetailNotice, onEvent: (RecordDetailEvent) -> Unit) {
    val failed = notice !is DetailNotice.Added
    val text = RecordsText.notice(notice)
    Surface(
        color = if (failed) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth().testTag(RecordsTags.NOTICE),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (text.arg == null) stringResource(text.id) else stringResource(text.id, text.arg),
                modifier = Modifier.weight(1f).padding(12.dp),
            )
            IconButton(onClick = { onEvent(RecordDetailEvent.DismissNotice) }, modifier = Modifier.testTag(RecordsTags.NOTICE_DISMISS)) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.action_dismiss))
            }
        }
    }
}

/** Open a file, or read its lab values. */
private class TileActions(val open: () -> Unit, val read: () -> Unit)

@Composable
private fun AttachmentTile(info: AttachmentInfo, thumbnail: Bitmap?, actions: TileActions, onRemove: () -> Unit) {
    val description = stringResource(if (info.mediaType.isImage) R.string.attachment_image_desc else R.string.attachment_pdf_desc)
    Card(Modifier.fillMaxWidth().clickable(onClick = actions.open).testTag(RecordsTags.attachment(info.id))) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) {
            if (thumbnail != null) {
                Image(
                    thumbnail.asImageBitmap(),
                    contentDescription = description,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    if (info.mediaType.isImage) Icons.Filled.Image else Icons.Filled.PictureAsPdf,
                    contentDescription = description,
                    modifier = Modifier.size(48.dp),
                )
            }
            TileButton(
                Icons.Filled.Close,
                R.string.attachment_remove,
                Modifier.align(Alignment.TopEnd).testTag(RecordsTags.removeAttachment(info.id)),
                onRemove,
            )
            TileButton(
                Icons.Filled.DocumentScanner,
                R.string.lab_read_values,
                Modifier.align(Alignment.TopStart).testTag(LabTags.read(info.id)),
                actions.read,
            )
        }
        Text(
            info.displayName ?: description,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(8.dp),
        )
    }
}

@Composable
private fun TileButton(icon: ImageVector, label: Int, modifier: Modifier, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = modifier) {
        Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)) {
            Icon(icon, contentDescription = stringResource(label), modifier = Modifier.padding(4.dp))
        }
    }
}

/** The appointment a visit record was made from: its date, and where a tap leads. Ids and a date only. */
class VisitLink(val date: LocalDate, val open: () -> Unit)

/** "From the appointment of <date>", the way back from a visit record to its appointment. */
@Composable
private fun VisitBackLink(link: VisitLink) {
    OutlinedButton(onClick = link.open, modifier = Modifier.heightIn(min = TouchTarget).testTag(AppointmentTags.RECORD_FROM)) {
        Text(stringResource(R.string.cal_record_from, AppointmentText.weekdayDate(link.date, currentLocale())))
    }
}
