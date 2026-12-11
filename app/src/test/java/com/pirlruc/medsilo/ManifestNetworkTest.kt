package com.pirlruc.medsilo

import android.app.Application
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ComponentInfo
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The merged manifest must stay network-free: ML Kit's telemetry transport declares INTERNET and
 * ACCESS_NETWORK_STATE, and the app strips both with `tools:node="remove"`. Robolectric reads the
 * merged manifest because `isIncludeAndroidResources` is on.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ManifestNetworkTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()

    private fun packageInfo(flags: Int) = context.packageManager.getPackageInfo(context.packageName, flags)

    @Test
    fun internetAndNetworkStateAreAbsent() {
        val requested = packageInfo(PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty().toList()
        assertFalse(requested.contains("android.permission.INTERNET"))
        assertFalse(requested.contains("android.permission.ACCESS_NETWORK_STATE"))
    }

    @Test
    fun requestedPermissionsAreExactlyTheAllowList() {
        val requested = packageInfo(PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty().toSet()
        // USE_FINGERPRINT comes from androidx.biometric; the DYNAMIC_RECEIVER one is androidx.core's
        // own signature permission. Neither gives network access.
        val expected =
            setOf(
                "android.permission.USE_BIOMETRIC",
                "android.permission.USE_FINGERPRINT",
                "android.permission.health.READ_BLOOD_GLUCOSE",
                "android.permission.health.READ_BLOOD_PRESSURE",
                "android.permission.health.READ_WEIGHT",
                "com.pirlruc.medsilo.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
            )
        assertEquals(expected, requested)
    }

    @Test
    fun exportedComponentsAreTheKnownSet() {
        val info =
            packageInfo(
                PackageManager.GET_ACTIVITIES or
                    PackageManager.GET_SERVICES or
                    PackageManager.GET_RECEIVERS or
                    PackageManager.GET_PROVIDERS,
            )
        val components: List<ComponentInfo> =
            info.activities.orEmpty().toList() +
                info.services.orEmpty().toList() +
                info.receivers.orEmpty().toList() +
                info.providers.orEmpty().toList()
        val exported = components.filter { it.exported }.map { it.name }
        // ProfileInstallReceiver is androidx.profileinstaller (guarded by the system DUMP permission).
        // The next two come from debug-only test and preview tooling and are absent from release.
        // ViewPermissionUsageActivity is the guarded, hardened entry to the Health Connect rationale (see the rationale test).
        val expected =
            setOf(
                "com.pirlruc.medsilo.MainActivity",
                "com.pirlruc.medsilo.ViewPermissionUsageActivity",
                "androidx.profileinstaller.ProfileInstallReceiver",
                "androidx.activity.ComponentActivity",
                "androidx.compose.ui.tooling.PreviewActivity",
            )
        assertEquals(expected, exported.toSet())
    }

    @Test
    fun healthPermissionsAreReadOnly() {
        val health = packageInfo(PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty().filter { it.startsWith("android.permission.health.") }
        assertEquals(
            setOf("READ_BLOOD_GLUCOSE", "READ_BLOOD_PRESSURE", "READ_WEIGHT"),
            health.map { it.removePrefix("android.permission.health.") }.toSet(),
        )
        assertFalse(health.any { it.contains("WRITE_") })
    }

    @Test
    fun rationaleIsReachableOnlyThroughTheGuardedActivity() {
        val rationale = "com.pirlruc.medsilo.ui.health.HealthPermissionsRationaleActivity"
        val activities = packageInfo(PackageManager.GET_ACTIVITIES).activities.orEmpty()
        assertFalse(activities.single { it.name == rationale }.exported)
        val probe =
            Intent("android.intent.action.VIEW_PERMISSION_USAGE")
                .addCategory("android.intent.category.HEALTH_PERMISSIONS")
                .setPackage(context.packageName)
        val entry = context.packageManager.queryIntentActivities(probe, 0).single().activityInfo
        assertEquals("com.pirlruc.medsilo.ViewPermissionUsageActivity", entry.name)
        assertTrue(entry.exported)
        assertEquals("android.permission.START_VIEW_PERMISSION_USAGE", entry.permission)
        assertEquals(ActivityInfo.LAUNCH_SINGLE_INSTANCE, entry.launchMode)
        assertTrue(entry.taskAffinity.isNullOrEmpty())
    }

    @Test
    fun healthSdkServiceIsRemoved() {
        val services = packageInfo(PackageManager.GET_SERVICES).services.orEmpty().map { it.name }
        assertFalse(services.any { it.endsWith("HealthDataSdkService") })
    }
}
