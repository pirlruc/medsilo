package com.pirlruc.medsilo.ui.appointments

import android.Manifest
import android.app.Application
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import com.pirlruc.medsilo.domain.appointment.PermissionAsk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The production calendar permission port: both permissions together, the refusal count, and the settings page. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class SystemCalendarAccessTest {
    private val context: Application = ApplicationProvider.getApplicationContext()

    @Test
    fun accessIsOnOnlyWithBothPermissions() {
        val access = SystemCalendarAccess(context)
        assertEquals(28, access.sdk)
        assertFalse(access.granted())
        shadowOf(context).grantPermissions(Manifest.permission.READ_CALENDAR)
        assertFalse(access.granted())
        shadowOf(context).grantPermissions(Manifest.permission.WRITE_CALENDAR)
        assertTrue(access.granted())
        assertEquals(PermissionAsk.ON, access.ask())
    }

    @Test
    fun twoRefusalsStopTheAskAndTheCountOutlivesThePort() {
        val access = SystemCalendarAccess(context, sdk = 36)
        assertEquals(0, access.denials())
        assertEquals(PermissionAsk.ASK, access.ask())
        access.markDenied()
        access.markDenied()
        assertEquals(2, SystemCalendarAccess(context).denials())
        assertEquals(PermissionAsk.BLOCKED, access.ask())
    }

    @Test
    fun theSettingsPageIsThisAppsPage() {
        val intent = CalendarPermissions.appSettings(context)
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, intent.action)
        assertEquals("package:${context.packageName}", intent.dataString)
        assertEquals(listOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR), CalendarPermissions.NAMES.toList())
    }

    @Test
    fun belowApi33RevokeIsNotOffered() {
        shadowOf(context).grantPermissions(*CalendarPermissions.NAMES)
        CalendarPermissions.revoke(context)
        assertTrue(SystemCalendarAccess(context).granted())
    }

    @Test
    @Config(sdk = [34])
    fun fromApi33RevokeAsksTheSystemToGiveThePermissionsBack() {
        shadowOf(context).grantPermissions(*CalendarPermissions.NAMES)
        CalendarPermissions.revoke(context)
        // The system takes them back only when the process ends; until then access stays on.
        assertTrue(SystemCalendarAccess(context).granted())
    }
}
