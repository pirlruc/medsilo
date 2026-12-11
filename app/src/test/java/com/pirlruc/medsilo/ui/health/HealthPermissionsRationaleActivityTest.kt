package com.pirlruc.medsilo.ui.health

import android.app.Application
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** `Application::class` has no container: any access to `MedsiloApplication.container` would throw. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class HealthPermissionsRationaleActivityTest {
    private val policy = "https://github.com/pirlruc/medsilo/blob/main/docs/privacy-policy.md"

    @Test
    fun launchesWithArbitraryExtrasAndStartsNothing() {
        val intent = Intent().putExtra("person", "Someone").putExtra("value", 123).setData(android.net.Uri.parse("content://x/y"))
        val controller = Robolectric.buildActivity(HealthPermissionsRationaleActivity::class.java, intent).setup()
        assertNull(shadowOf(controller.get()).nextStartedActivity)
        assertTrue(!controller.get().isFinishing)
    }

    @Test
    fun openPrivacyPolicyStartsOneViewIntentWithTheFixedUrlAndNoExtras() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        openPrivacyPolicy(context)
        val started = shadowOf(context).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, started.action)
        assertEquals(policy, started.dataString)
        assertTrue(started.categories.contains(Intent.CATEGORY_BROWSABLE))
        assertNull(started.extras)
    }

    @Test
    fun noBrowserIsNotACrash() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(context).checkActivities(true)
        openPrivacyPolicy(context)
        assertNull(shadowOf(context).nextStartedActivity)
    }
}
