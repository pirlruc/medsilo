package com.pirlruc.medsilo.ui.records

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.pirlruc.medsilo.R

/** P0 placeholder. Records and attachments arrive in a later phase. */
@Composable
fun RecordsScreen(personName: String, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TextButton(onClick = onBack) { Text(stringResource(R.string.action_back)) }
        Text(personName, style = MaterialTheme.typography.headlineSmall)
        Text(stringResource(R.string.records_coming_soon), style = MaterialTheme.typography.bodyLarge)
    }
}
