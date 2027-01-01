package com.vayunmathur.passwords.platform

import android.Manifest
import android.content.pm.PackageManager
import android.view.Window
import android.view.WindowManager
import com.vayunmathur.passwords.MainActivity
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MainActivityGateTest {
    @Before
    fun setUp() {
        FakeAndroidKeyStore.install()
        shadowOf(RuntimeEnvironment.getApplication())
            .grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
    }

    @Test
    fun mainActivityWaitsAtBiometricGate() {
        val controller = Robolectric.buildActivity(MainActivity::class.java)
        controller.create()
        val activity = controller.get()
        // Composition is deliberately held back (autoSetContent = false) until
        // the biometric gate passes: creating the activity must neither finish
        // it nor render the vault before unlock.
        assertEquals(false, activity.isFinishing)
        assertEquals(false, activity.isDestroyed)
        // FLAG_SECURE is applied before content so vault secrets cannot leak to Recents.
        assertTrue((activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0)
        // Tapjacking protection (HIDE_OVERLAY_WINDOWS) is applied alongside FLAG_SECURE.
        assertTrue(isHideOverlayWindowsFlagSet(activity.window))
        controller.pause().stop().destroy()
    }

    @Test
    fun manifestDeclaresHideOverlayWindowsPermission() {
        val app = RuntimeEnvironment.getApplication()
        val pkgInfo =
            app.packageManager.getPackageInfo(
                app.packageName,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong()),
            )
        val requested = pkgInfo.requestedPermissions?.toSet().orEmpty()
        assertTrue(
            Manifest.permission.HIDE_OVERLAY_WINDOWS in requested,
            ":passwords manifest must declare HIDE_OVERLAY_WINDOWS",
        )
    }

    private fun isHideOverlayWindowsFlagSet(window: Window): Boolean {
        val field = WindowManager.LayoutParams::class.java.getDeclaredField("privateFlags")
        field.isAccessible = true
        val privateFlags = field.getInt(window.attributes)
        return (privateFlags and PRIVATE_FLAG_HIDE_NON_SYSTEM_OVERLAY_WINDOWS) != 0
    }

    private companion object {
        const val PRIVATE_FLAG_HIDE_NON_SYSTEM_OVERLAY_WINDOWS = 0x00080000
    }
}
