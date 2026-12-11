package com.pirlruc.medsilo

import android.app.Application
import android.content.pm.ComponentInfo
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        // The other two come from debug-only test and preview tooling and are absent from release.
        val expected =
            setOf(
                "com.pirlruc.medsilo.MainActivity",
                "androidx.profileinstaller.ProfileInstallReceiver",
                "androidx.activity.ComponentActivity",
                "androidx.compose.ui.tooling.PreviewActivity",
            )
        assertEquals(expected, exported.toSet())
    }
}
