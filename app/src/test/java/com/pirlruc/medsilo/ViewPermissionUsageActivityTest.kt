package com.pirlruc.medsilo

import android.app.Application
import android.content.Intent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** `Application::class` has no container: any access to `MedsiloApplication.container` would throw. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ViewPermissionUsageActivityTest {
    @Test
    fun showsTheStaticRationaleAndStartsNothing() {
        val intent = Intent("android.intent.action.VIEW_PERMISSION_USAGE").putExtra("person", "Someone")
        val controller = Robolectric.buildActivity(ViewPermissionUsageActivity::class.java, intent).setup()
        assertNull(shadowOf(controller.get()).nextStartedActivity)
        assertFalse(controller.get().isFinishing)
    }
}
