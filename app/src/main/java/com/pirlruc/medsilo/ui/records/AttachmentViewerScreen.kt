package com.pirlruc.medsilo.ui.records

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.NavigateBefore
import androidx.compose.material.icons.automirrored.filled.NavigateNext
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.pirlruc.medsilo.R

@Composable
fun AttachmentViewerScreen(state: AttachmentViewerUiState, onEvent: (AttachmentViewerEvent) -> Unit, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().testTag(RecordsTags.VIEWER)) {
        Box(Modifier.padding(horizontal = 16.dp)) { RecordsTopBar(stringResource(R.string.viewer_title), onBack) }
        when (val content = state.content) {
            ViewerContent.Loading, ViewerContent.Closed -> LoadingState()
            ViewerContent.Missing -> MessageState(stringResource(R.string.viewer_missing), RecordsTags.MISSING)
            ViewerContent.Failed -> ErrorState(stringResource(R.string.viewer_failed)) { onEvent(AttachmentViewerEvent.Retry) }
            is ViewerContent.Image -> Image(
                content.bitmap.asImageBitmap(),
                contentDescription = stringResource(R.string.attachment_image_desc),
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().testTag(RecordsTags.VIEWER_IMAGE),
            )
            is ViewerContent.Pdf -> PdfPage(content, onEvent)
        }
    }
}

@Composable
private fun PdfPage(content: ViewerContent.Pdf, onEvent: (AttachmentViewerEvent) -> Unit) {
    val label = stringResource(R.string.viewer_page, content.page + 1, content.pageCount)
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = { onEvent(AttachmentViewerEvent.PreviousPage) },
                enabled = content.page > 0,
                modifier = Modifier.testTag(RecordsTags.VIEWER_PREV),
            ) { Icon(Icons.AutoMirrored.Filled.NavigateBefore, contentDescription = stringResource(R.string.viewer_previous)) }
            Text(label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f).testTag(RecordsTags.VIEWER_PAGE_LABEL))
            IconButton(
                onClick = { onEvent(AttachmentViewerEvent.NextPage) },
                enabled = content.page < content.pageCount - 1,
                modifier = Modifier.testTag(RecordsTags.VIEWER_NEXT),
            ) { Icon(Icons.AutoMirrored.Filled.NavigateNext, contentDescription = stringResource(R.string.viewer_next)) }
        }
        val bitmap = content.bitmap
        if (bitmap == null) {
            LoadingState()
        } else {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).background(Color.Gray.copy(alpha = 0.2f)).padding(8.dp),
                verticalArrangement = Arrangement.Top,
            ) {
                Image(
                    bitmap.asImageBitmap(),
                    contentDescription = label,
                    contentScale = ContentScale.FillWidth,
                    modifier = Modifier.fillMaxWidth().testTag(RecordsTags.VIEWER_PAGE),
                )
            }
        }
    }
}
