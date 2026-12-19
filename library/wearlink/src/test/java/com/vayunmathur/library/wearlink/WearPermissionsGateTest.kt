package com.vayunmathur.library.wearlink

import android.Manifest
import android.app.Application
import android.os.Build
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class WearPermissionsGateTest {
    @get:Rule
    val composeRule = createComposeRule()

    private class FakeLifecycleOwner : LifecycleOwner {
        val registry = LifecycleRegistry(this).apply { currentState = Lifecycle.State.RESUMED }

        override val lifecycle: Lifecycle
            get() = registry
    }

    @Test
    fun `runtime requirement checks all permissions and compares by array content`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val req = WearPermissionRequirement.foregroundLocation()
        val same = WearPermissionRequirement.foregroundLocation()
        val other = WearPermissionRequirement.microphone()

        assertEquals(req, same)
        assertEquals(req.hashCode(), same.hashCode())
        assertNotEquals(req, other)

        Shadows.shadowOf(app).denyPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        )
        assertFalse(req.isGranted(app))

        // Partial grant is not enough: both fine and coarse must be granted.
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
        assertFalse(req.isGranted(app))

        Shadows.shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        assertTrue(req.isGranted(app))
    }

    @Test
    fun `empty runtime requirement is always granted`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        assertTrue(WearPermissionRequirement.Runtime(emptyArray()).isGranted(app))
    }

    @Test
    @Config(sdk = [33])
    fun `notifications factory requests POST_NOTIFICATIONS on API 33+`() {
        val req = WearPermissionRequirement.notifications()
        assertEquals(listOf(Manifest.permission.POST_NOTIFICATIONS), req.permissions.toList())
    }

    @Test
    @Config(sdk = [31])
    fun `notifications factory is empty on API 31`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val req = WearPermissionRequirement.notifications()
        assertTrue(req.permissions.isEmpty())
        assertTrue(req.isGranted(app))
    }

    @Test
    @Config(sdk = [33])
    fun `full-screen intent is automatically satisfied below API 34`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        assertTrue(WearPermissionRequirement.FullScreenIntent.isGranted(app))
    }

    @Test
    @Config(sdk = [34])
    fun `special permission rows render in gate when not granted`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        assertFalse(WearPermissionRequirement.ExactAlarms.isGranted(app))
        assertFalse(WearPermissionRequirement.FullScreenIntent.isGranted(app))
        composeRule.setContent {
            MaterialTheme {
                WearPermissionsGate(
                    requirements =
                        listOf(
                            WearPermissionRequirement.InstallPackages,
                            WearPermissionRequirement.ExactAlarms,
                            WearPermissionRequirement.FullScreenIntent,
                        ),
                ) {
                    Text("Special App Content")
                }
            }
        }
        composeRule.onNodeWithText("Permissions").assertIsDisplayed()
        composeRule.onNodeWithText("Grant").assertIsDisplayed()
        composeRule.onNodeWithText("Special App Content").assertDoesNotExist()
    }

    @Test
    fun `label resolution covers every watch permission type and unknown fallback`() {
        assertEquals(
            listOf(R.string.wear_permission_name_bluetooth),
            wearPermissionLabelIds(WearPermissionRequirement.bluetooth()).nameResIds,
        )
        assertEquals(
            listOf(R.string.wear_permission_name_location),
            wearPermissionLabelIds(WearPermissionRequirement.foregroundLocation()).nameResIds,
        )
        assertEquals(
            listOf(R.string.wear_permission_name_background_location),
            wearPermissionLabelIds(WearPermissionRequirement.backgroundLocation()).nameResIds,
        )
        assertEquals(
            listOf(R.string.wear_permission_name_microphone),
            wearPermissionLabelIds(WearPermissionRequirement.microphone()).nameResIds,
        )
        assertEquals(
            listOf(R.string.wear_permission_name_ranging),
            wearPermissionLabelIds(WearPermissionRequirement.ranging()).nameResIds,
        )
        assertEquals(
            listOf(R.string.wear_permission_name_phone),
            wearPermissionLabelIds(WearPermissionRequirement.callPhone()).nameResIds,
        )
        assertEquals(
            listOf(R.string.wear_permission_name_install_packages),
            wearPermissionLabelIds(WearPermissionRequirement.InstallPackages).nameResIds,
        )
        assertEquals(
            listOf(R.string.wear_permission_name_exact_alarms),
            wearPermissionLabelIds(WearPermissionRequirement.ExactAlarms).nameResIds,
        )
        assertEquals(
            listOf(R.string.wear_permission_name_full_screen_intent),
            wearPermissionLabelIds(WearPermissionRequirement.FullScreenIntent).nameResIds,
        )
        assertEquals(
            listOf(R.string.wear_permission_name_other),
            wearPermissionLabelIds(WearPermissionRequirement.Runtime(arrayOf("android.permission.CUSTOM"))).nameResIds,
        )
    }

    @Test
    fun `progress ignores empty runtime placeholders`() {
        val requirements =
            listOf(
                WearPermissionRequirement.Runtime(emptyArray()),
                WearPermissionRequirement.microphone(),
                WearPermissionRequirement.InstallPackages,
            )
        assertEquals(WearPermissionProgress(1, 2), wearPermissionProgress(requirements, missingCount = 2))
        assertEquals(WearPermissionProgress(2, 2), wearPermissionProgress(requirements, missingCount = 1))
    }

    @Test
    fun `empty requirements pass straight through to content`() {
        var grantedCallbacks = 0
        composeRule.setContent {
            MaterialTheme {
                WearPermissionsGate(
                    requirements = emptyList(),
                    onAllGranted = { grantedCallbacks++ },
                ) {
                    Text("Watch App Content")
                }
            }
        }
        composeRule.onNodeWithText("Watch App Content").assertIsDisplayed()
        assertEquals(1, grantedCallbacks)
    }

    private fun FakeLifecycleOwner.resume() {
        composeRule.runOnUiThread {
            registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeRule.waitForIdle()
    }

    @Test
    fun `gate steps sequentially from foreground to background location and re-checks on resume`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Shadows.shadowOf(app).denyPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.ACCESS_BACKGROUND_LOCATION,
        )
        val owner = FakeLifecycleOwner()
        var grantedCallbacks = 0
        val requirements =
            listOf(
                WearPermissionRequirement.foregroundLocation(),
                WearPermissionRequirement.backgroundLocation(),
            )

        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                MaterialTheme {
                    WearPermissionsGate(
                        requirements = requirements,
                        onAllGranted = { grantedCallbacks++ },
                    ) {
                        Text("FindFamily Watch Content")
                    }
                }
            }
        }

        // Step 1: foreground location blocks app content.
        composeRule.onNodeWithText("Permissions").assertIsDisplayed()
        composeRule.onNodeWithText("Step 1 of 2").assertIsDisplayed()
        composeRule.onNodeWithText("Location").assertIsDisplayed()
        composeRule.onNodeWithText("Grant").assertIsDisplayed()
        composeRule.onNodeWithText("FindFamily Watch Content").assertDoesNotExist()
        assertEquals(0, grantedCallbacks)

        // Grant foreground location and resume -> advances to Step 2 (background location).
        Shadows.shadowOf(app).grantPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        )
        owner.resume()

        composeRule.onNodeWithText("Step 2 of 2").assertIsDisplayed()
        composeRule.onNodeWithText("Background location").assertIsDisplayed()
        composeRule.onNodeWithText("FindFamily Watch Content").assertDoesNotExist()
        assertEquals(0, grantedCallbacks)

        // Grant background location and resume -> unlocks app content.
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        owner.resume()

        composeRule.onNodeWithText("FindFamily Watch Content").assertIsDisplayed()
        assertEquals(1, grantedCallbacks)

        // Revoking a permission and resuming brings the gate back.
        Shadows.shadowOf(app).denyPermissions(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        owner.resume()

        composeRule.onNodeWithText("Background location").assertIsDisplayed()
        composeRule.onNodeWithText("FindFamily Watch Content").assertDoesNotExist()
    }

    @Test
    fun `single missing requirement omits step indicator`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Shadows.shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO)

        composeRule.setContent {
            MaterialTheme {
                WearPermissionsGate(
                    requirements = listOf(WearPermissionRequirement.microphone()),
                ) {
                    Text("Voice Content")
                }
            }
        }

        composeRule.onNodeWithText("Permissions").assertIsDisplayed()
        composeRule.onNodeWithText("Microphone").assertIsDisplayed()
        composeRule.onNodeWithText("Step 1 of 1").assertDoesNotExist()
        composeRule.onNodeWithText("Voice Content").assertDoesNotExist()
    }

    @Test
    fun `Build SDK check keeps test deterministic`() {
        assertTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
    }
}
