package com.pirlruc.medsilo.ui.health

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.pirlruc.medsilo.ui.theme.MedsiloTheme

/**
 * Static text for the system's Health Connect permission screen. Not exported: only the guarded alias reaches it.
 * It reads no intent extras or data, never touches the app container, never starts [com.pirlruc.medsilo.MainActivity],
 * and shows no person's name or value, so it needs no screen-capture protection.
 */
class HealthPermissionsRationaleActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MedsiloTheme {
                HealthRationaleContent(onOpenPolicy = { openPrivacyPolicy(this) })
            }
        }
    }
}
