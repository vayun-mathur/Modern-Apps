package com.vayunmathur.rageshake.service

import android.content.ComponentName
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.library.rageshake.RageshakeContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end package and manifest contract tests for the headless `:rageshake`
 * system service APK. Verifies the security and privacy invariants documented
 * in `rageshake/AGENTS.md` against the real installed package via [PackageManager].
 */
@RunWith(AndroidJUnit4::class)
class RageshakeManifestContractE2eTest {
    @Test
    fun packageIdentity_matchesApplicationIdAndHasNoLauncherActivity() {
        val context = RageshakeTestHarness.targetContext()
        val pm = context.packageManager
        val pkg = context.packageName

        assertEquals(EXPECTED_PACKAGE, pkg)
        assertNull("Headless rageshake app must have no launcher intent", pm.getLaunchIntentForPackage(pkg))

        val launcherIntent =
            Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setPackage(pkg)
        assertTrue(
            "Headless rageshake app must declare zero launcher activities",
            pm.queryIntentActivities(launcherIntent, 0).isEmpty(),
        )

        val pkgInfo = pm.getPackageInfo(pkg, PackageManager.GET_ACTIVITIES)
        val appOwnedActivities =
            pkgInfo.activities.orEmpty().filter { it.name.startsWith(EXPECTED_PACKAGE) }
        assertTrue(
            "Headless rageshake app must declare zero app activities, found: ${appOwnedActivities.map { it.name }}",
            appOwnedActivities.isEmpty(),
        )
    }

    @Test
    fun manifestPermissions_forbidsSensorsOptOutInternetAndPlatformPermissions() {
        val context = RageshakeTestHarness.targetContext()
        val pm = context.packageManager
        val pkg = context.packageName
        val requested =
            pm
                .getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
                .requestedPermissions
                .orEmpty()
                .toSet()

        for (forbidden in FORBIDDEN_PERMISSIONS) {
            assertFalse("Rageshake must never request $forbidden", forbidden in requested)
        }

        val allowedInternalPermissions = setOf("$pkg.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        val unexpected = requested - allowedInternalPermissions
        assertTrue(
            "Rageshake must declare zero extra permissions, found: $unexpected",
            unexpected.isEmpty(),
        )
    }

    @Test
    fun manifestApplication_disablesBackupAndSetsExpectedLabel() {
        val context = RageshakeTestHarness.targetContext()
        val pm = context.packageManager
        val appInfo = pm.getApplicationInfo(context.packageName, 0)

        assertEquals(
            "android:allowBackup must be false",
            0,
            appInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP,
        )
        assertEquals("Rageshake", pm.getApplicationLabel(appInfo).toString())
    }

    @Test
    fun manifestService_exportsRageshakeServiceWithExpectedActionAndNoPermissionGate() {
        val context = RageshakeTestHarness.targetContext()
        val pm = context.packageManager
        val pkg = context.packageName

        val intent = Intent(RageshakeContract.ACTION_RAGESHAKE_SERVICE).setPackage(pkg)
        val matches = pm.queryIntentServices(intent, 0)
        assertEquals("Expected exactly one service matching ACTION_RAGESHAKE_SERVICE", 1, matches.size)

        val serviceInfo = matches.single().serviceInfo
        assertEquals(EXPECTED_PACKAGE, serviceInfo.packageName)
        assertEquals(RageshakeService::class.java.name, serviceInfo.name)
        assertTrue("RageshakeService must be exported for foreground Modern Apps", serviceInfo.exported)
        assertTrue("RageshakeService must be enabled", serviceInfo.enabled)
        assertNull("RageshakeService must not require a custom bind permission", serviceInfo.permission)

        val pkgServices = pm.getPackageInfo(pkg, PackageManager.GET_SERVICES).services.orEmpty()
        val appServices = pkgServices.filter { it.name.startsWith(EXPECTED_PACKAGE) }
        assertEquals(listOf(RageshakeService::class.java.name), appServices.map { it.name })
    }

    @Test
    fun manifestProviders_areStrictlyNonExported() {
        val context = RageshakeTestHarness.targetContext()
        val pm = context.packageManager
        val providers = pm.getPackageInfo(context.packageName, PackageManager.GET_PROVIDERS).providers.orEmpty()

        for (provider in providers) {
            assertFalse("Merged provider ${provider.name} must not be exported", provider.exported)
        }
    }

    @Test
    fun resolveSystemService_enforcesMatchSystemOnlyInvariant() {
        val context = RageshakeTestHarness.targetContext()
        val pm = context.packageManager
        val pkg = context.packageName
        val appInfo = pm.getApplicationInfo(pkg, 0)
        val isSystemApp = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0

        val resolved = RageshakeContract.resolveSystemService(context)
        if (isSystemApp) {
            assertEquals(ComponentName(pkg, RageshakeService::class.java.name), resolved)
        } else if (resolved != null) {
            val resolvedInfo = pm.getApplicationInfo(resolved.packageName, 0)
            assertNotEquals(
                "Non-system rageshake APK must not be resolved by MATCH_SYSTEM_ONLY",
                pkg,
                resolved.packageName,
            )
            assertNotNull(resolvedInfo)
            assertTrue(
                "Any resolved provider must carry FLAG_SYSTEM",
                (resolvedInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
            )
        }
    }

    private companion object {
        const val EXPECTED_PACKAGE = "com.vayunmathur.rageshake"
        val FORBIDDEN_PERMISSIONS =
            listOf(
                "com.vayunmathur.permission.SENSORS_OPTOUT",
                "android.permission.INTERNET",
                "android.permission.ACCESS_NETWORK_STATE",
                "android.permission.READ_LOGS",
                "android.permission.ACCESS_FINE_LOCATION",
                "android.permission.ACCESS_COARSE_LOCATION",
                "android.permission.CAMERA",
                "android.permission.RECORD_AUDIO",
                "android.permission.READ_CONTACTS",
                "android.permission.READ_EXTERNAL_STORAGE",
                "android.permission.WRITE_EXTERNAL_STORAGE",
            )
    }
}
