package com.pirlruc.medsilo.ui.health

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.pirlruc.medsilo.R

/**
 * What MedSilo does with Health Connect, as static text. It is shown by [HealthPermissionsRationaleActivity] and
 * inside the app's own "How this works" sheet, which renders it in `MainActivity` and never starts that activity.
 */
@Composable
fun HealthRationaleContent(onOpenPolicy: () -> Unit, modifier: Modifier = Modifier) {
    Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.safeDrawingPadding().padding(24.dp).verticalScroll(rememberScrollState())) {
            Text(stringResource(R.string.health_rationale_title), style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(16.dp))
            Text(stringResource(R.string.health_rationale_reads), style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.health_rationale_local), style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.health_rationale_revoke), style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(12.dp))
            TextButton(onClick = onOpenPolicy) { Text(stringResource(R.string.health_rationale_policy)) }
        }
    }
}

/**
 * Opens the fixed privacy policy address in the browser. That is another app's network, not this app's. Does
 * nothing when no app can open it.
 */
fun openPrivacyPolicy(context: Context) {
    val intent = Intent(Intent.ACTION_VIEW, context.getString(R.string.privacy_policy_url).toUri())
        .addCategory(Intent.CATEGORY_BROWSABLE)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        // No browser: the policy stays readable in the repository.
    }
}
