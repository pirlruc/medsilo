package com.pirlruc.medsilo.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pirlruc.medsilo.R
import com.pirlruc.medsilo.ui.lock.LockViewModel
import com.pirlruc.medsilo.ui.lock.SecuritySettingsCard

@Composable
fun SettingsRoute(lock: LockViewModel, onClose: () -> Unit) {
    val state by lock.state.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TextButton(onClick = onClose) { Text(stringResource(R.string.action_back)) }
        Text(stringResource(R.string.settings_title), style = MaterialTheme.typography.headlineSmall)
        SecuritySettingsCard(
            state = state,
            onToggleBiometric = lock::requestToggleBiometric,
            onRotateRecovery = lock::requestRotateRecovery,
            onDismissRecovery = lock::clearNewRecovery,
            onConfirmSensitive = lock::confirmSensitiveAction,
            onCancelSensitive = lock::cancelSensitiveAction,
            onPin = lock::setPin,
        )
        AboutCard()
    }
}

@Composable
internal fun AboutCard() {
    Card {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.about_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.about_disclaimer), style = MaterialTheme.typography.bodyMedium)
        }
    }
}
