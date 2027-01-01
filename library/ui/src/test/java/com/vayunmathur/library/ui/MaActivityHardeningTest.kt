package com.vayunmathur.library.ui

import android.Manifest
import android.view.Window
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Tests OS tapjacking (`setHideOverlayWindows`) and Recents privacy (`setRecentsScreenshotEnabled`) hardening. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MaActivityHardeningTest {
    class DefaultProbeActivity : MaActivity() {
        val recentsCalls = mutableListOf<Boolean>()

        override fun setRecentsScreenshotEnabled(enabled: Boolean) {
            recentsCalls += enabled
            super.setRecentsScreenshotEnabled(enabled)
        }

        @Composable
        override fun Content() {
            Text("default")
        }
    }

    class HardenedProbeActivity : MaActivity() {
        override val hideOverlayWindows: Boolean = true
        override val hideRecentsScreenshot: Boolean = true

        val recentsCalls = mutableListOf<Boolean>()
        var beforeContentRan = false

        override fun setRecentsScreenshotEnabled(enabled: Boolean) {
            recentsCalls += enabled
            super.setRecentsScreenshotEnabled(enabled)
        }

        override fun onCreateBeforeContent() {
            beforeContentRan = true
        }

        @Composable
        override fun Content() {
            Text("hardened")
        }
    }

    class HardenedFragmentProbeActivity : MaFragmentActivity() {
        override val autoSetContent: Boolean = false
        override val hideOverlayWindows: Boolean = true
        override val hideRecentsScreenshot: Boolean = true

        val recentsCalls = mutableListOf<Boolean>()
        var overlayHiddenBeforeContent = false

        override fun setRecentsScreenshotEnabled(enabled: Boolean) {
            recentsCalls += enabled
            super.setRecentsScreenshotEnabled(enabled)
        }

        override fun onCreateBeforeContent() {
            overlayHiddenBeforeContent = isHideOverlayWindowsFlagSet(window)
        }

        @Composable
        override fun Content() {
            Text("hardened-fragment")
        }
    }

    @Test
    fun defaultMaActivityLeavesOverlayAndRecentsUntouched() {
        shadowOf(RuntimeEnvironment.getApplication())
            .grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
        val controller = Robolectric.buildActivity(DefaultProbeActivity::class.java)
        val activity =
            controller
                .create()
                .start()
                .resume()
                .get()

        assertFalse(isHideOverlayWindowsFlagSet(activity.window))
        assertTrue(activity.recentsCalls.isEmpty())
        assertEquals(0, activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE)

        controller.pause().stop().destroy()
    }

    @Test
    fun hardenedMaActivityAppliesOverlayAndRecentsWithoutFlagSecure() {
        shadowOf(RuntimeEnvironment.getApplication())
            .grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
        val controller = Robolectric.buildActivity(HardenedProbeActivity::class.java)
        val activity =
            controller
                .create()
                .start()
                .resume()
                .get()

        assertTrue(activity.beforeContentRan)
        assertTrue(isHideOverlayWindowsFlagSet(activity.window))
        assertEquals(listOf(false), activity.recentsCalls)
        // setRecentsScreenshotEnabled(false) must NOT set FLAG_SECURE so normal screenshots still work.
        assertEquals(0, activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE)

        controller.pause().stop().destroy()
    }

    @Test
    fun hardenedMaActivityCatchesSecurityExceptionWhenPermissionMissing() {
        // HIDE_OVERLAY_WINDOWS is NOT granted in :library:ui's test application by default.
        val controller = Robolectric.buildActivity(HardenedProbeActivity::class.java)
        val activity =
            controller
                .create()
                .start()
                .resume()
                .get()

        assertTrue(activity.beforeContentRan)
        assertEquals(Lifecycle.State.RESUMED, activity.lifecycle.currentState)
        assertFalse(isHideOverlayWindowsFlagSet(activity.window))
        // Recents privacy still applies independently of HIDE_OVERLAY_WINDOWS.
        assertEquals(listOf(false), activity.recentsCalls)

        controller.pause().stop().destroy()
    }

    @Test
    @Config(sdk = [32])
    fun hardenedMaActivitySkipsRecentsApiBelowTiramisu() {
        shadowOf(RuntimeEnvironment.getApplication())
            .grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
        val controller = Robolectric.buildActivity(HardenedProbeActivity::class.java)
        val activity =
            controller
                .create()
                .start()
                .resume()
                .get()

        assertTrue(activity.beforeContentRan)
        assertTrue(isHideOverlayWindowsFlagSet(activity.window))
        assertTrue(activity.recentsCalls.isEmpty())

        controller.pause().stop().destroy()
    }

    @Test
    fun hardenedMaFragmentActivityAppliesBeforeDeferredContent() {
        shadowOf(RuntimeEnvironment.getApplication())
            .grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
        val controller = Robolectric.buildActivity(HardenedFragmentProbeActivity::class.java)
        val activity = controller.create().get()

        assertTrue(activity.overlayHiddenBeforeContent)
        assertTrue(isHideOverlayWindowsFlagSet(activity.window))
        assertEquals(listOf(false), activity.recentsCalls)

        controller
            .start()
            .resume()
            .pause()
            .stop()
            .destroy()
    }

    @Test
    fun overlayHardeningRefCountsEffectsAndRespectsPinnedActivity() {
        shadowOf(RuntimeEnvironment.getApplication())
            .grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
        val controller = Robolectric.buildActivity(DefaultProbeActivity::class.java)
        val activity = controller.create().get()
        val window = activity.window

        // Two nested effects: releasing inner keeps overlays hidden until outer releases.
        assertTrue(WindowOverlayHardening.acquireEffect(window))
        assertTrue(WindowOverlayHardening.acquireEffect(window))
        assertTrue(isHideOverlayWindowsFlagSet(window))

        WindowOverlayHardening.releaseEffect(window)
        assertTrue(isHideOverlayWindowsFlagSet(window))

        WindowOverlayHardening.releaseEffect(window)
        assertFalse(isHideOverlayWindowsFlagSet(window))

        // Activity-pinned window stays hidden even after a nested effect acquires and releases.
        assertTrue(WindowOverlayHardening.pinHidden(window))
        assertTrue(WindowOverlayHardening.acquireEffect(window))
        WindowOverlayHardening.releaseEffect(window)
        assertTrue(isHideOverlayWindowsFlagSet(window))

        controller.destroy()
    }

    @Test
    fun everyAppEnablingHideOverlayWindowsDeclaresManifestPermission() {
        val repoRoot = findRepoRoot()
        assertNotNull(repoRoot, "Could not locate repository root from ${System.getProperty("user.dir")}")

        val expectedOverlayApps =
            setOf("passwords", "securemail", "wallet", "globalesim", "travel", "openassistant")
        val expectedRecentsApps =
            setOf("passwords", "securemail", "wallet", "health", "globalesim", "travel", "email")
        val sensitiveApps = expectedOverlayApps + expectedRecentsApps

        val overlayOptInRegex = Regex("""hideOverlayWindows\s*(?::\s*Boolean\s*)?=\s*true""")
        val recentsOptInRegex = Regex("""hideRecentsScreenshot\s*(?::\s*Boolean\s*)?=\s*true""")

        val foundOverlayApps = mutableSetOf<String>()
        val foundRecentsApps = mutableSetOf<String>()

        for (app in sensitiveApps) {
            val srcMain = File(repoRoot, "$app/src/main/java")
            assertTrue(srcMain.isDirectory, "Missing source dir for $app")
            val kotlinFiles =
                srcMain
                    .walkTopDown()
                    .filter { it.isFile && it.extension == "kt" }
                    .toList()
            val usesOverlay = kotlinFiles.any { overlayOptInRegex.containsMatchIn(it.readText()) }
            val usesRecents = kotlinFiles.any { recentsOptInRegex.containsMatchIn(it.readText()) }

            if (usesOverlay) foundOverlayApps += app
            if (usesRecents) foundRecentsApps += app

            val manifest = File(repoRoot, "$app/src/main/AndroidManifest.xml")
            assertTrue(manifest.isFile, "Missing AndroidManifest.xml for $app")
            val manifestText = manifest.readText()
            val hasPermission = manifestText.contains("android.permission.HIDE_OVERLAY_WINDOWS")
            if (usesOverlay) {
                assertTrue(
                    hasPermission,
                    ":$app sets hideOverlayWindows = true but is missing HIDE_OVERLAY_WINDOWS in AndroidManifest.xml",
                )
            } else {
                assertFalse(
                    hasPermission,
                    ":$app does not set hideOverlayWindows = true and should not declare HIDE_OVERLAY_WINDOWS",
                )
            }
        }

        assertEquals(expectedOverlayApps, foundOverlayApps)
        assertEquals(expectedRecentsApps, foundRecentsApps)

        // :library:ui itself must NOT declare HIDE_OVERLAY_WINDOWS so non-sensitive apps don't inherit it.
        val libraryManifest = File(repoRoot, "library/ui/src/main/AndroidManifest.xml")
        if (libraryManifest.isFile) {
            assertFalse(
                libraryManifest.readText().contains("android.permission.HIDE_OVERLAY_WINDOWS"),
                ":library:ui must not declare HIDE_OVERLAY_WINDOWS in its library manifest",
            )
        }
    }

    private companion object {
        // WindowManager.LayoutParams.PRIVATE_FLAG_HIDE_NON_SYSTEM_OVERLAY_WINDOWS (hidden AOSP constant).
        private const val PRIVATE_FLAG_HIDE_NON_SYSTEM_OVERLAY_WINDOWS = 0x00080000

        fun isHideOverlayWindowsFlagSet(window: Window): Boolean {
            val field = WindowManager.LayoutParams::class.java.getDeclaredField("privateFlags")
            field.isAccessible = true
            val privateFlags = field.getInt(window.attributes)
            return (privateFlags and PRIVATE_FLAG_HIDE_NON_SYSTEM_OVERLAY_WINDOWS) != 0
        }

        fun findRepoRoot(): File? {
            var dir: File? = File(System.getProperty("user.dir") ?: ".").canonicalFile
            while (dir != null) {
                if (File(dir, "settings.gradle.kts").isFile) return dir
                dir = dir.parentFile
            }
            return null
        }
    }
}

/** Compose lifecycle test for [HideOverlayWindowsEffect]. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HideOverlayWindowsEffectComposeTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun effectTogglesOverlayProtectionWithComposition() {
        shadowOf(RuntimeEnvironment.getApplication())
            .grantPermissions(Manifest.permission.HIDE_OVERLAY_WINDOWS)
        var showSensitive by mutableStateOf(false)

        composeRule.setContent {
            if (showSensitive) {
                HideOverlayWindowsEffect()
            }
            Text("screen")
        }

        val window = composeRule.activity.window
        assertFalse(isHideOverlaySet(window))

        composeRule.runOnIdle { showSensitive = true }
        composeRule.waitForIdle()
        assertTrue(isHideOverlaySet(window))

        composeRule.runOnIdle { showSensitive = false }
        composeRule.waitForIdle()
        assertFalse(isHideOverlaySet(window))
    }

    @Test
    fun effectHandlesMissingPermissionWithoutCrashing() {
        var showSensitive by mutableStateOf(true)

        composeRule.setContent {
            if (showSensitive) {
                HideOverlayWindowsEffect()
            }
            Text("screen")
        }

        val window = composeRule.activity.window
        assertFalse(isHideOverlaySet(window))

        composeRule.runOnIdle { showSensitive = false }
        composeRule.waitForIdle()
        assertFalse(isHideOverlaySet(window))
    }

    private fun isHideOverlaySet(window: Window): Boolean {
        val field = WindowManager.LayoutParams::class.java.getDeclaredField("privateFlags")
        field.isAccessible = true
        val privateFlags = field.getInt(window.attributes)
        return (privateFlags and 0x00080000) != 0
    }
}
