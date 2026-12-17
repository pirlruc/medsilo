package com.pirlruc.medsilo.ui.reminders

import android.app.Activity
import android.content.Intent
import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.pirlruc.medsilo.ui.records.launchExternal

/**
 * Holds the [ReminderAccess] on screen. It is read again on every resume, because the person comes back from the
 * system settings or the permission dialog; every resume after the first also calls [rearm], so a grant made there
 * takes effect at once (review F18) instead of at the next alarm or start.
 */
class ReminderAccessHolder(private val read: () -> ReminderAccess, private val rearm: () -> Unit) {
    /** What the screen shows. */
    var access: ReminderAccess by mutableStateOf(read())
        private set

    private var resumed = false

    /** Called on every ON_RESUME. */
    fun onResume() {
        access = read()
        if (resumed) rearm()
        resumed = true
    }

    /** Reads again without re-arming, after a dialog or system screen returned a result. */
    fun refresh() {
        access = read()
    }
}

/** The reminder settings state and what each event does. */
class ReminderSettingsController internal constructor(
    private val holder: ReminderAccessHolder,
    private val handle: (ReminderSettingsEvent) -> Unit,
) {
    val access: ReminderAccess get() = holder.access

    fun onEvent(event: ReminderSettingsEvent) {
        handle(event)
    }
}

/**
 * Remembers the reminder settings over [port]. [externalUi] is told while the permission dialog or a system settings
 * screen covers the app, so leaving for it does not lock the app mid-grant.
 */
@Composable
fun rememberReminderSettings(port: ReminderAccessPort, externalUi: (Boolean) -> Unit): ReminderSettingsController {
    val activity = LocalActivity.current
    val context = LocalContext.current
    val holder = remember(port) { ReminderAccessHolder({ ReminderAccessRules.read(port, rationale(activity)) }, port::rearm) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { holder.onResume() }
    val back = { _: Any? ->
        externalUi(false)
        holder.refresh()
    }
    val screens = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult(), back)
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission(), back)
    val open = { intent: Intent? ->
        if (intent != null) launchExternal(externalUi, { screens.launch(intent) }) { holder.refresh() }
    }
    return ReminderSettingsController(holder) { event ->
        when (event) {
            ReminderSettingsEvent.AllowNotifications -> ReminderSettingsIntents.notificationPermission()?.let { name ->
                port.markAsked()
                launchExternal(externalUi, { permission.launch(name) }) { holder.refresh() }
            }
            ReminderSettingsEvent.OpenNotificationSettings -> open(ReminderSettingsIntents.appNotifications(context))
            ReminderSettingsEvent.AllowExact -> open(ReminderSettingsIntents.exactAlarms(context))
            ReminderSettingsEvent.OpenChannel -> {
                port.prepareChannels()
                open(ReminderSettingsIntents.doseChannel(context))
            }
        }
    }
}

/** The reminder settings screen of the person scope: permission rows only, no medicine names. */
@Composable
fun ReminderSettingsRoute(port: ReminderAccessPort, externalUi: (Boolean) -> Unit, onBack: () -> Unit) {
    val settings = rememberReminderSettings(port, externalUi)
    ReminderSettingsScreen(settings.access, settings::onEvent, onBack)
}

/** The reminder access for a row elsewhere (Today): read on every resume, never re-arming. */
@Composable
fun rememberReminderAccess(port: ReminderAccessPort): ReminderAccess {
    val activity = LocalActivity.current
    val holder = remember(port) { ReminderAccessHolder({ ReminderAccessRules.read(port, rationale(activity)) }) {} }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { holder.onResume() }
    return holder.access
}

private fun rationale(activity: Activity?): Boolean {
    val name = ReminderSettingsIntents.notificationPermission() ?: return false
    return activity != null &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ActivityCompat.shouldShowRequestPermissionRationale(activity, name)
}
