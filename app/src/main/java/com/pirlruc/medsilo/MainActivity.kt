package com.pirlruc.medsilo

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.fragment.app.FragmentActivity
import com.pirlruc.medsilo.reminder.ReminderTaps
import com.pirlruc.medsilo.ui.MedsiloApp
import com.pirlruc.medsilo.ui.theme.MedsiloTheme

class MainActivity : FragmentActivity() {
    /** Aliases from reminder taps, newest wins; they wait here until the app's lock state is collecting them. */
    private val reminderTaps = ReminderTaps()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE,
        )
        window.decorView.filterTouchesWhenObscured = true
        window.decorView.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        enableEdgeToEdge()
        // A recreated activity (rotation) still holds the launching intent: only a fresh start counts as a tap.
        if (savedInstanceState == null) reminderTaps.offer(intent)
        val container = (application as MedsiloApplication).container
        setContent {
            MedsiloTheme {
                MedsiloApp(container, reminderTaps.aliases)
            }
        }
    }

    /** Plaintext export files that are too old go on every start of the activity, locked or not, on IO. */
    override fun onStart() {
        super.onStart()
        (application as MedsiloApplication).container.sweepExports()
    }

    /**
     * A reminder tap reaches the single-instance activity here. Only the person's alias is read from the intent (no
     * other extra, not the data); the app parks it in memory and acts on it after unlock, never while locked.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        reminderTaps.offer(intent)
    }
}
