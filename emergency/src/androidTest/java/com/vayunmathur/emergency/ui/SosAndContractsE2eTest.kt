package com.vayunmathur.emergency.ui

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.emergency.MainActivity
import com.vayunmathur.emergency.Navigation
import com.vayunmathur.emergency.Route
import com.vayunmathur.emergency.data.EmergencyKeys
import com.vayunmathur.emergency.data.EmergencyPrefs
import com.vayunmathur.emergency.intents.EmergencyIntents
import com.vayunmathur.emergency.notifications.SosActionReceiver
import com.vayunmathur.emergency.platform.ContactReader
import com.vayunmathur.emergency.platform.EmergencyNumberLookup
import com.vayunmathur.emergency.platform.EmergencyViewModel
import com.vayunmathur.emergency.platform.GestureProvider
import com.vayunmathur.emergency.platform.OwnerIdentityReader
import com.vayunmathur.emergency.platform.SosActions
import com.vayunmathur.emergency.platform.SosUiState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

/**
 * On-device E2E coverage for startup loading (`Route.Loading` -> `Route.ViewInfo`), lock-screen
 * read-only enforcement, `SosScreen` state transitions (loading / off / countdown / cancel),
 * preference corruption recovery, SOS override sanitization & clamping, and unprivileged IPC
 * boundaries.
 */
@RunWith(AndroidJUnit4::class)
class SosAndContractsE2eTest {
    @Before
    fun setUp() {
        EmergencyE2eHarness.resetEmergencyState()
    }

    @After
    fun tearDown() {
        EmergencyE2eHarness.resetEmergencyState()
    }

    @Test
    fun loadingScreenAndNavigation_resolvesToViewInfoAndEnforcesLockScreen() {
        val app = EmergencyE2eHarness.targetContext().applicationContext as Application
        val viewModel = EmergencyViewModel(app)
        var mode by mutableStateOf(NavTestMode.LoadingOnly)

        EmergencyE2eHarness.withComposeHost(
            content = {
                when (mode) {
                    NavTestMode.LoadingOnly -> EmergencyLoadingScreen()
                    NavTestMode.UnlockedView ->
                        Navigation(
                            viewModel = viewModel,
                            initialRoute = Route.ViewInfo,
                            deviceLocked = false,
                        )
                    NavTestMode.LockedEditAttempt ->
                        Navigation(
                            viewModel = viewModel,
                            initialRoute = Route.EditInfo,
                            externalRoute = Route.EditInfo,
                            deviceLocked = true,
                        )
                }
            },
        ) { device, _ ->
            // Route.Loading never flashes "No emergency info" prematurely.
            EmergencyE2eHarness.assertAbsentText(device, "No emergency info")

            // Navigation resolves from Route.Loading -> Route.ViewInfo once loaded.
            EmergencyE2eHarness.instrumentation().runOnMainSync {
                mode = NavTestMode.UnlockedView
            }
            EmergencyE2eHarness.waitText(device, "No emergency info")

            // Locked device strictly forces read-only Route.ViewInfo even when EditInfo is requested.
            EmergencyE2eHarness.instrumentation().runOnMainSync {
                mode = NavTestMode.LockedEditAttempt
            }
            EmergencyE2eHarness.waitText(device, "No emergency info")
            EmergencyE2eHarness.assertAbsentText(device, "Your identity")
            EmergencyE2eHarness.assertAbsentText(device, "Medical info")
        }

        val editEmergency = Intent(MainActivity.ACTION_EDIT_EMERGENCY_INFO)
        val editMedical = Intent(MainActivity.ACTION_EDIT_MEDICAL_INFO)
        val assistance = Intent(MainActivity.ACTION_EMERGENCY_ASSISTANCE)
        assertEquals(Route.EditInfo, EmergencyIntents.resolveMainRoute(editEmergency, isDeviceLocked = false))
        assertEquals(Route.EditInfo, EmergencyIntents.resolveMainRoute(editMedical, isDeviceLocked = false))
        assertEquals(Route.ViewInfo, EmergencyIntents.resolveMainRoute(assistance, isDeviceLocked = false))
        assertEquals(Route.ViewInfo, EmergencyIntents.resolveMainRoute(null, isDeviceLocked = false))
        assertEquals(Route.ViewInfo, EmergencyIntents.resolveMainRoute(editEmergency, isDeviceLocked = true))
        assertEquals(Route.ViewInfo, EmergencyIntents.resolveMainRoute(editMedical, isDeviceLocked = true))
    }

    @Test
    fun sosScreen_loadingOffActiveCountdownBackIgnoredAndCancelStops() {
        var sosState by mutableStateOf(SosUiState(loaded = false))
        val cancelCalls = AtomicInteger(0)
        val actions =
            object : SosActions {
                override fun cancel() {
                    cancelCalls.incrementAndGet()
                }
            }

        EmergencyE2eHarness.withComposeHost(
            content = { SosScreen(state = sosState, actions = actions) },
        ) { device, _ ->
            // Loading: blank scaffold, no off message, no cancel button.
            EmergencyE2eHarness.assertAbsentText(device, "Emergency SOS is off")
            EmergencyE2eHarness.assertAbsentText(device, "Cancel")

            // Gesture disabled: honest off state.
            EmergencyE2eHarness.instrumentation().runOnMainSync {
                sosState = SosUiState(loaded = true, gestureEnabled = false)
            }
            EmergencyE2eHarness.waitText(device, "Emergency SOS is off")
            EmergencyE2eHarness.assertAbsentText(device, "Cancel")

            // Active countdown (60s safe duration): Back ignored, Cancel stops cleanly.
            EmergencyE2eHarness.instrumentation().runOnMainSync {
                sosState =
                    SosUiState(
                        number = "911",
                        totalMillis = 60_000L,
                        gestureEnabled = true,
                        loaded = true,
                        sessionId = 1,
                    )
            }
            EmergencyE2eHarness.waitText(device, "Emergency SOS")
            EmergencyE2eHarness.waitTextContains(device, "Calling 911 in ")

            device.pressBack()
            device.waitForIdle()
            EmergencyE2eHarness.waitText(device, "Emergency SOS")
            assertEquals(0, cancelCalls.get())

            EmergencyE2eHarness.clickDesc(device, "Cancel emergency call to 911")
            EmergencyE2eHarness.waitUntilTrue(description = "SOS cancel action invoked") {
                cancelCalls.get() == 1
            }
        }
    }

    @Test
    fun prefsIntentsAndUnprivilegedProviders_recoverySanitizationClampingAndHonestBounds() {
        val ctx = EmergencyE2eHarness.targetContext()
        val deviceContext = ctx.applicationContext.createDeviceProtectedStorageContext()
        val rawInfoPrefs = deviceContext.getSharedPreferences(EmergencyPrefs.INFO_PREFS_NAME, Context.MODE_PRIVATE)
        val rawOverridePrefs =
            deviceContext.getSharedPreferences(EmergencyPrefs.OVERRIDE_PREFS_NAME, Context.MODE_PRIVATE)

        // 1. Corrupt preference types recover cleanly to documented defaults.
        rawInfoPrefs
            .edit()
            .putInt(EmergencyKeys.NAME, 42)
            .putBoolean(EmergencyKeys.ADDRESS, true)
            .putFloat(EmergencyKeys.BLOOD_TYPE, 3.14f)
            .putLong(EmergencyKeys.ORGAN_DONOR, 99L)
            .putStringSet(EmergencyKeys.CONTACTS, setOf("legacy"))
            .commit()
        rawOverridePrefs
            .edit()
            .putInt(EmergencyPrefs.EXTRA_CALL_NUMBER, 911)
            .commit()

        val prefs = EmergencyPrefs(ctx)
        assertEquals("", prefs.readName())
        assertEquals("", prefs.readAddress())
        assertEquals("", prefs.readBloodType())
        assertEquals("", prefs.readOrganDonor())
        assertEquals("", prefs.readContactsRaw())
        assertNull(prefs.readNumberOverride())

        // 2. Number override sanitization, boundary length, invalid input rejection & clearing.
        prefs.saveNumberOverride(" 999 ")
        assertEquals("999", prefs.readNumberOverride())
        prefs.saveNumberOverride("+1 (555) 010-2030")
        assertEquals("+1 (555) 010-2030", prefs.readNumberOverride())
        prefs.saveNumberOverride("911\n123")
        assertNull(prefs.readNumberOverride())
        prefs.saveNumberOverride("abc")
        assertNull(prefs.readNumberOverride())
        prefs.saveNumberOverride("9".repeat(EmergencyIntents.MAX_NUMBER_OVERRIDE_LENGTH + 1))
        assertNull(prefs.readNumberOverride())
        prefs.saveNumberOverride("---")
        assertNull(prefs.readNumberOverride())
        prefs.saveNumberOverride("   ")
        assertNull(prefs.readNumberOverride())

        // 3. SOS duration clamping & deadline parsing using deterministic FIXED_NOW_MILLIS.
        val hugeDuration = Intent().putExtra(EmergencyIntents.EXTRA_REMAINING_MS, Long.MAX_VALUE)
        assertEquals(
            EmergencyIntents.MAX_SOS_COUNTDOWN_MS,
            EmergencyIntents.parseSosRemainingMillis(hugeDuration, EmergencyE2eHarness.FIXED_NOW_MILLIS),
        )
        val negativeDuration = Intent().putExtra(EmergencyIntents.EXTRA_REMAINING_MS, -100L)
        assertEquals(
            -1L,
            EmergencyIntents.parseSosRemainingMillis(negativeDuration, EmergencyE2eHarness.FIXED_NOW_MILLIS),
        )
        val futureDeadline =
            SosActivity.intentForDeadline(ctx, EmergencyE2eHarness.FIXED_NOW_MILLIS + 12_000L)
        assertEquals(
            12_000L,
            EmergencyIntents.parseSosRemainingMillis(futureDeadline, EmergencyE2eHarness.FIXED_NOW_MILLIS),
        )
        val elapsedDeadline =
            SosActivity.intentForDeadline(ctx, EmergencyE2eHarness.FIXED_NOW_MILLIS - 5_000L)
        assertEquals(
            0L,
            EmergencyIntents.parseSosRemainingMillis(elapsedDeadline, EmergencyE2eHarness.FIXED_NOW_MILLIS),
        )

        // 4. Binary toggle parsing, contacts URI authority checks & broadcast allowlist.
        assertNull(EmergencyIntents.parseBinarySetting(null, GestureProvider.EXTRA_VALUE))
        assertNull(EmergencyIntents.parseBinarySetting(Bundle(), GestureProvider.EXTRA_VALUE))
        assertEquals(
            EmergencyIntents.SETTING_ON,
            EmergencyIntents.parseBinarySetting(
                Bundle().apply { putInt(GestureProvider.EXTRA_VALUE, 1) },
                GestureProvider.EXTRA_VALUE,
            ),
        )
        assertEquals(
            EmergencyIntents.SETTING_OFF,
            EmergencyIntents.parseBinarySetting(
                Bundle().apply { putInt(GestureProvider.EXTRA_VALUE, 0) },
                GestureProvider.EXTRA_VALUE,
            ),
        )
        assertTrue(EmergencyIntents.isValidContactsUri("content://com.android.contacts/data/1".toUri()))
        assertFalse(EmergencyIntents.isValidContactsUri("file:///etc/passwd".toUri()))
        assertFalse(EmergencyIntents.isValidContactsUri("content://com.example.other/data/1".toUri()))
        assertTrue(EmergencyIntents.isAllowedSosBroadcastAction(SosActionReceiver.ACTION_MAKE_CALL))
        assertTrue(EmergencyIntents.isAllowedSosBroadcastAction(SosActionReceiver.ACTION_CANCEL_COUNTDOWN))
        assertFalse(EmergencyIntents.isAllowedSosBroadcastAction("com.example.UNTRUSTED"))

        // 5. Honest unprivileged checks: fallback lookup, non-contacts rejection & GestureProvider.
        val lookup = EmergencyNumberLookup(ctx)
        assertEquals("999", lookup.policeNumber("999"))
        assertTrue(
            "unprivileged default emergency number must resolve cleanly",
            lookup.defaultPoliceNumber().isNotBlank(),
        )
        val nonContactsUri = "content://com.example.evil/secret/1".toUri()
        assertNull(ContactReader(ctx.contentResolver, ctx.resources).read(nonContactsUri))
        assertFalse(ContactReader(ctx.contentResolver, ctx.resources).isValid(nonContactsUri))
        assertNull(OwnerIdentityReader(ctx).read(nonContactsUri))

        // GestureProvider is guarded by CALL_PRIVILEGED externally; when invoked from the app's own
        // UID, Secure writes succeed when WRITE_SECURE_SETTINGS is granted (returning an empty
        // Bundle and persisting the value) and honestly report SETTING_OFF otherwise, while
        // override writes sanitize via EmergencyPrefs.
        val gestureUri = "content://com.vayunmathur.emergency.gesture".toUri()
        val hasWriteSecure =
            ctx.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) ==
                PackageManager.PERMISSION_GRANTED
        val previousGestureSetting =
            EmergencyE2eHarness.readSecureSetting(
                EmergencyE2eHarness.instrumentation().uiAutomation,
                EmergencyE2eHarness.SECURE_KEY_GESTURE_ENABLED,
            )
        try {
            val setGestureResult =
                ctx.contentResolver.call(
                    gestureUri,
                    GestureProvider.METHOD_SET_GESTURE,
                    null,
                    Bundle().apply { putInt(GestureProvider.EXTRA_VALUE, GestureProvider.SETTING_ON) },
                )
            if (hasWriteSecure) {
                assertTrue(
                    "privileged SET_EMERGENCY_GESTURE should return an empty acknowledgement bundle",
                    setGestureResult != null && !setGestureResult.containsKey(GestureProvider.EXTRA_VALUE),
                )
                assertEquals(
                    "1",
                    EmergencyE2eHarness.readSecureSetting(
                        EmergencyE2eHarness.instrumentation().uiAutomation,
                        EmergencyE2eHarness.SECURE_KEY_GESTURE_ENABLED,
                    ),
                )
                val getGesture =
                    ctx.contentResolver.call(
                        gestureUri,
                        GestureProvider.METHOD_GET_GESTURE_ENABLED,
                        null,
                        null,
                    )
                val readValue = getGesture?.getInt(GestureProvider.EXTRA_VALUE, -1)
                assertTrue(
                    "GET_EMERGENCY_GESTURE must return a valid binary setting (0 fallback for non-system @hide key, 1 on system app); got $readValue",
                    readValue == GestureProvider.SETTING_OFF || readValue == GestureProvider.SETTING_ON,
                )
            } else {
                assertEquals(
                    GestureProvider.SETTING_OFF,
                    setGestureResult?.getInt(GestureProvider.EXTRA_VALUE, -1),
                )
            }
            ctx.contentResolver.call(
                gestureUri,
                GestureProvider.METHOD_SET_NUMBER_OVERRIDE,
                null,
                Bundle().apply { putString(GestureProvider.EXTRA_CALL_NUMBER, " 999 ") },
            )
            val getOverride =
                ctx.contentResolver.call(
                    gestureUri,
                    GestureProvider.METHOD_GET_NUMBER_OVERRIDE,
                    null,
                    null,
                )
            assertEquals("999", getOverride?.getString(GestureProvider.EXTRA_CALL_NUMBER))
            assertNull(ctx.contentResolver.call(gestureUri, "UNKNOWN_METHOD", null, null))
        } catch (_: SecurityException) {
            // Also valid if the platform enforces CALL_PRIVILEGED on same-UID calls.
        } finally {
            if (hasWriteSecure) {
                val uiAutomation = EmergencyE2eHarness.instrumentation().uiAutomation
                val restoreCmd =
                    if (previousGestureSetting == null || previousGestureSetting == "null") {
                        "settings delete secure ${EmergencyE2eHarness.SECURE_KEY_GESTURE_ENABLED}"
                    } else {
                        "settings put secure ${EmergencyE2eHarness.SECURE_KEY_GESTURE_ENABLED} $previousGestureSetting"
                    }
                runCatching { uiAutomation.executeShellCommand(restoreCmd).close() }
            }
        }
    }

    private enum class NavTestMode {
        LoadingOnly,
        UnlockedView,
        LockedEditAttempt,
    }
}
