package com.vayunmathur.setupwizard.ui

import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.setupwizard.Route
import com.vayunmathur.setupwizard.intents.SetupLaunchIntent
import com.vayunmathur.setupwizard.platform.SetupFlow
import com.vayunmathur.setupwizard.platform.SetupUiState
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.ACCESSIBILITY
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.CANCEL
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.CHOOSE_LANGUAGE
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.CONTINUE_UNLOCKED
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.DISABLE_OEM_UNLOCKING
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.DISABLE_OEM_UNLOCKING_DESC
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.EMERGENCY_CALL
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.FINISH_PRIMARY_SUBTITLE
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.FINISH_SECONDARY_SUBTITLE
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.FINISH_TITLE
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.GESTURES_DESC
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.GESTURES_TITLE
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.LOCATION_TITLE
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.NEXT
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.OEM_LOCK_GUIDE_INTRO
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.OEM_LOCK_TITLE
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.OEM_LOCK_URL
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.OEM_UNLOCKED_WARNING
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.OEM_UNLOCK_ACK_RISKS
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.OEM_UNLOCK_COUNTDOWN_READY
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.OEM_UNLOCK_DESC
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.REBOOT_TO_BOOTLOADER
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.RESTORE
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.RESTORE_DESC
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.RESTORE_TITLE
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.SHORT_TIMEOUT_MS
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.SKIP
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.START
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.TRY_IT
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.USE_LOCATION
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.USE_LOCATION_DESC
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.WELCOME_SECONDARY_SUBTITLE
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.WELCOME_TITLE
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.WIFI_SCANNING
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.WIFI_SCANNING_DESC
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.assertNoText
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.clickText
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.device
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.finishHosted
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.hostComposable
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.instrumentation
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.isEffectivelyChecked
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.isEffectivelyEnabled
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.waitButtonByText
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.waitForCondition
import com.vayunmathur.setupwizard.ui.SetupWizardE2eHarness.waitText
import com.vayunmathur.setupwizard.ui.dialogs.LanguagePickerDialog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * On-device Compose screen E2E tests covering platform-gated states that cannot
 * all be forced on an unprivileged single-user emulator: secondary-user profile
 * copy, unlocked-bootloader notice, OEM countdown/consent states, Location
 * Wi-Fi scanning dependency, Migration screen when backup is available,
 * Gestures actions, Finish OEM-unlocking opt-out variants, LanguagePickerDialog
 * locale selection without mutating global emulator locale, and HandoffScreen
 * unavailable auto-advance.
 *
 * Hosts composables in [androidx.activity.ComponentActivity] driven by
 * [androidx.test.uiautomator.UiDevice] polling so no Espresso `InputManager`
 * reflection is triggered on Android 16/17 emulators.
 */
@RunWith(AndroidJUnit4::class)
class SetupScreensE2eTest {
    @Test
    fun welcomeScreen_secondaryUserAndUnlockedBootloader_rendersAllControls() {
        val dev = device()
        val accessibilityClicks = AtomicInteger(0)
        val emergencyClicks = AtomicInteger(0)
        val pickerClicks = AtomicInteger(0)
        val nextClicks = AtomicInteger(0)

        val activity =
            hostComposable {
                WelcomeScreen(
                    state =
                        SetupUiState(
                            isPrimaryUser = false,
                            bootloaderUnlocked = true,
                            language = "",
                        ),
                    onAccessibility = { accessibilityClicks.incrementAndGet() },
                    onEmergencyCall = { emergencyClicks.incrementAndGet() },
                    onNext = { nextClicks.incrementAndGet() },
                    onOpenLanguagePicker = { pickerClicks.incrementAndGet() },
                )
            }
        try {
            waitText(dev, WELCOME_TITLE)
            waitText(dev, WELCOME_SECONDARY_SUBTITLE)
            waitText(dev, OEM_UNLOCKED_WARNING)
            waitText(dev, OEM_LOCK_GUIDE_INTRO)
            waitText(dev, OEM_LOCK_URL)

            // Blank language falls back to "English (United States)".
            clickText(dev, "English (United States)")
            clickText(dev, ACCESSIBILITY)
            clickText(dev, EMERGENCY_CALL)
            clickText(dev, NEXT)

            assertEquals(1, pickerClicks.get())
            assertEquals(1, accessibilityClicks.get())
            assertEquals(1, emergencyClicks.get())
            assertEquals(1, nextClicks.get())
        } finally {
            finishHosted(activity)
        }
    }

    @Test
    fun languagePickerDialog_selectsLocaleAndUpdatesWelcome_thenCancelKeepsSelection() {
        val dev = device()
        val locales = listOf(Locale.US, Locale.FRENCH, Locale.GERMAN)
        var selectedLocale by mutableStateOf(Locale.US)
        var showPicker by mutableStateOf(false)

        val activity =
            hostComposable {
                WelcomeScreen(
                    state =
                        SetupUiState(
                            isPrimaryUser = true,
                            language = selectedLocale.getDisplayName(selectedLocale),
                        ),
                    onAccessibility = {},
                    onEmergencyCall = null,
                    onNext = {},
                    onOpenLanguagePicker = { showPicker = true },
                )
                if (showPicker) {
                    LanguagePickerDialog(
                        languages = { locales },
                        onSelected = { locale ->
                            selectedLocale = locale
                            showPicker = false
                        },
                        onDismiss = { showPicker = false },
                        selectedLocale = selectedLocale,
                    )
                }
            }
        try {
            val usLabel = Locale.US.getDisplayName(Locale.US)
            val frenchLabel = Locale.FRENCH.getDisplayName(Locale.FRENCH)

            waitText(dev, WELCOME_TITLE)
            assertNoText(dev, EMERGENCY_CALL)
            clickText(dev, usLabel)
            waitText(dev, CHOOSE_LANGUAGE)
            clickText(dev, frenchLabel)

            assertNoText(dev, CHOOSE_LANGUAGE)
            waitText(dev, frenchLabel)
            assertEquals(Locale.FRENCH, selectedLocale)

            // Reopen and cancel: selection stays French.
            clickText(dev, frenchLabel)
            waitText(dev, CHOOSE_LANGUAGE)
            clickText(dev, CANCEL)
            assertNoText(dev, CHOOSE_LANGUAGE)
            waitText(dev, frenchLabel)
            assertEquals(Locale.FRENCH, selectedLocale)
        } finally {
            finishHosted(activity)
        }
    }

    @Test
    fun oemUnlockScreen_countdownAndConsentGateContinue_andRebootFires() {
        val dev = device()
        var uiState by mutableStateOf(
            SetupUiState(
                isPrimaryUser = true,
                bootloaderUnlocked = true,
                bootloaderAckSeconds = 5,
            ),
        )
        val timerStarted = AtomicInteger(0)
        val rebootClicks = AtomicInteger(0)
        val continueClicks = AtomicInteger(0)

        val activity =
            hostComposable {
                OemUnlockScreen(
                    state = uiState,
                    onStartAckTimer = { timerStarted.incrementAndGet() },
                    onRebootToBootloader = { rebootClicks.incrementAndGet() },
                    onContinue = { continueClicks.incrementAndGet() },
                )
            }
        try {
            waitText(dev, OEM_LOCK_TITLE)
            waitText(dev, OEM_UNLOCKED_WARNING)
            waitText(dev, OEM_UNLOCK_DESC)
            waitText(dev, OEM_LOCK_GUIDE_INTRO)
            waitText(dev, OEM_LOCK_URL)
            assertEquals(1, timerStarted.get())

            // During countdown, Continue is disabled even if the user ticks consent.
            val timerLabel = "Continue unlocked (5)"
            assertFalse("Continue must be disabled at 5s", isEffectivelyEnabled(waitText(dev, timerLabel)))
            clickText(dev, OEM_UNLOCK_ACK_RISKS)
            clickText(dev, timerLabel)
            assertEquals(0, continueClicks.get())

            // Untick and complete countdown: live-region prompt appears, Continue still disabled.
            clickText(dev, OEM_UNLOCK_ACK_RISKS)
            instrumentation().runOnMainSync {
                uiState = uiState.copy(bootloaderAckSeconds = 0)
            }
            waitText(dev, OEM_UNLOCK_COUNTDOWN_READY)
            val disabledReady = waitText(dev, CONTINUE_UNLOCKED)
            assertFalse("Continue must remain disabled while unticked at 0s", isEffectivelyEnabled(disabledReady))
            clickText(dev, CONTINUE_UNLOCKED)
            assertEquals(0, continueClicks.get())

            // Tick consent at 0s: prompt disappears and Continue fires.
            clickText(dev, OEM_UNLOCK_ACK_RISKS)
            assertNoText(dev, OEM_UNLOCK_COUNTDOWN_READY)
            assertTrue(
                "Continue must be enabled once ticked at 0s",
                isEffectivelyEnabled(waitText(dev, CONTINUE_UNLOCKED)),
            )
            clickText(dev, CONTINUE_UNLOCKED)
            assertEquals(1, continueClicks.get())

            clickText(dev, REBOOT_TO_BOOTLOADER)
            assertEquals(1, rebootClicks.get())
        } finally {
            finishHosted(activity)
        }
    }

    @Test
    fun locationScreen_primaryTogglesWifiDependency_andSecondaryHidesWifiScanning() {
        val dev = device()
        var uiState by mutableStateOf(
            SetupUiState(
                isPrimaryUser = true,
                locationEnabled = false,
                wifiScanningEnabled = false,
            ),
        )
        val wifiCallbacks = AtomicInteger(0)
        val nextClicks = AtomicInteger(0)

        val activity =
            hostComposable {
                LocationScreen(
                    state = uiState,
                    onLocationEnabled = { enabled ->
                        uiState = uiState.copy(locationEnabled = enabled)
                    },
                    onWifiScanningEnabled = { enabled ->
                        wifiCallbacks.incrementAndGet()
                        uiState = uiState.copy(wifiScanningEnabled = enabled)
                    },
                    onNext = { nextClicks.incrementAndGet() },
                )
            }
        try {
            waitText(dev, LOCATION_TITLE)
            waitText(dev, USE_LOCATION_DESC)
            waitText(dev, WIFI_SCANNING_DESC)

            // Wi-Fi scanning is disabled while location is off.
            assertFalse(
                "Wi-Fi scanning must be disabled while location is off",
                isEffectivelyEnabled(waitText(dev, WIFI_SCANNING)),
            )
            clickText(dev, WIFI_SCANNING)
            assertEquals(0, wifiCallbacks.get())

            // Enable location -> Wi-Fi scanning enables and toggles cleanly.
            clickText(dev, USE_LOCATION)
            assertTrue("Use location should be checked", uiState.locationEnabled)
            assertEquals(true, isEffectivelyChecked(waitText(dev, USE_LOCATION)))
            assertTrue(
                "Wi-Fi scanning must be enabled when location is on",
                isEffectivelyEnabled(waitText(dev, WIFI_SCANNING)),
            )
            clickText(dev, WIFI_SCANNING)
            assertEquals(1, wifiCallbacks.get())
            assertTrue("Wi-Fi scanning should be checked", uiState.wifiScanningEnabled)
            assertEquals(true, isEffectivelyChecked(waitText(dev, WIFI_SCANNING)))

            // Turning location back off disables Wi-Fi scanning again.
            clickText(dev, USE_LOCATION)
            assertFalse("Use location should be unchecked", uiState.locationEnabled)
            assertFalse(
                "Wi-Fi scanning must disable when location turns off",
                isEffectivelyEnabled(waitText(dev, WIFI_SCANNING)),
            )

            clickText(dev, NEXT)
            assertEquals(1, nextClicks.get())

            // Secondary user must not see device-wide Wi-Fi scanning.
            instrumentation().runOnMainSync {
                uiState = uiState.copy(isPrimaryUser = false, locationEnabled = true)
            }
            waitText(dev, USE_LOCATION)
            assertNoText(dev, WIFI_SCANNING)
        } finally {
            finishHosted(activity)
        }
    }

    @Test
    fun migrationScreen_andGesturesScreen_actionsFireCleanly() {
        val dev = device()
        val restoreClicks = AtomicInteger(0)
        val migrationSkips = AtomicInteger(0)
        val tryItClicks = AtomicInteger(0)
        val gestureSkips = AtomicInteger(0)
        var showGestures by mutableStateOf(false)

        val activity =
            hostComposable {
                if (!showGestures) {
                    MigrationScreen(
                        onRestore = { restoreClicks.incrementAndGet() },
                        onSkip = { migrationSkips.incrementAndGet() },
                    )
                } else {
                    GesturesScreen(
                        onTryIt = { tryItClicks.incrementAndGet() },
                        onSkip = { gestureSkips.incrementAndGet() },
                    )
                }
            }
        try {
            waitText(dev, RESTORE_TITLE)
            waitText(dev, RESTORE_DESC)
            clickText(dev, RESTORE)
            clickText(dev, SKIP)
            assertEquals(1, restoreClicks.get())
            assertEquals(1, migrationSkips.get())

            instrumentation().runOnMainSync { showGestures = true }
            waitText(dev, GESTURES_TITLE)
            waitText(dev, GESTURES_DESC)
            clickText(dev, TRY_IT)
            clickText(dev, SKIP)
            assertEquals(1, tryItClicks.get())
            assertEquals(1, gestureSkips.get())
        } finally {
            finishHosted(activity)
        }
    }

    @Test
    fun finishScreen_oemCheckboxVariants_secondaryUser_andFinishingState() {
        val dev = device()
        var uiState by mutableStateOf(
            SetupUiState(
                isPrimaryUser = true,
                bootloaderUnlocked = false,
                oemUnlockingEnabled = true,
                disableOemUnlockingChecked = true,
                isFinishing = false,
            ),
        )
        val lastDisableArg = AtomicReference<Boolean?>(null)
        val finishClicks = AtomicInteger(0)

        val activity =
            hostComposable {
                FinishScreen(
                    state = uiState,
                    onFinish = { disableOem ->
                        lastDisableArg.set(disableOem)
                        finishClicks.incrementAndGet()
                    },
                )
            }
        try {
            // Primary user + locked bootloader + OEM unlocking on: checkbox shown & checked.
            waitText(dev, FINISH_TITLE)
            waitText(dev, FINISH_PRIMARY_SUBTITLE)
            waitText(dev, DISABLE_OEM_UNLOCKING_DESC)
            assertEquals(true, isEffectivelyChecked(waitText(dev, DISABLE_OEM_UNLOCKING)))

            clickText(dev, START)
            assertEquals(true, lastDisableArg.get())
            assertEquals(1, finishClicks.get())

            // Unticking checkbox passes disableOemUnlocking = false.
            clickText(dev, DISABLE_OEM_UNLOCKING)
            assertEquals(false, isEffectivelyChecked(waitText(dev, DISABLE_OEM_UNLOCKING)))
            clickText(dev, START)
            assertEquals(false, lastDisableArg.get())
            assertEquals(2, finishClicks.get())

            // Unlocked bootloader hides the checkbox and passes false.
            instrumentation().runOnMainSync {
                uiState = uiState.copy(bootloaderUnlocked = true)
            }
            assertNoText(dev, DISABLE_OEM_UNLOCKING)
            clickText(dev, START)
            assertEquals(false, lastDisableArg.get())
            assertEquals(3, finishClicks.get())

            // Secondary user sees profile subtitle and never sees OEM checkbox.
            instrumentation().runOnMainSync {
                uiState = uiState.copy(isPrimaryUser = false, bootloaderUnlocked = false)
            }
            waitText(dev, FINISH_SECONDARY_SUBTITLE)
            assertNoText(dev, DISABLE_OEM_UNLOCKING)
            clickText(dev, START)
            assertEquals(false, lastDisableArg.get())
            assertEquals(4, finishClicks.get())

            // isFinishing disables Start so double-taps are ignored.
            instrumentation().runOnMainSync {
                uiState = uiState.copy(isFinishing = true)
            }
            assertTrue(
                "Start must be disabled while finishing",
                waitForCondition(SHORT_TIMEOUT_MS) {
                    !waitButtonByText(dev, START, SHORT_TIMEOUT_MS).isEnabled
                },
            )
            clickText(dev, START)
            assertEquals(4, finishClicks.get())
        } finally {
            finishHosted(activity)
        }
    }

    @Test
    fun handoffScreen_nullIntent_callsOnUnavailableImmediately() {
        val unavailableLatch = CountDownLatch(1)
        val cancelled = AtomicBoolean(false)
        val completed = AtomicBoolean(false)

        val activity =
            hostComposable {
                HandoffScreen(
                    intent = { null },
                    onCancelled = { cancelled.set(true) },
                    onCompleted = { completed.set(true) },
                    onUnavailable = { unavailableLatch.countDown() },
                )
            }
        try {
            assertTrue(
                "HandoffScreen with null intent must invoke onUnavailable",
                unavailableLatch.await(5, TimeUnit.SECONDS),
            )
            assertFalse(cancelled.get())
            assertFalse(completed.get())
        } finally {
            finishHosted(activity)
        }
    }

    @Test
    fun setupFlowAndLaunchIntent_contractsHoldOnDevice() {
        assertEquals(
            listOf(
                Route.Welcome,
                Route.Wifi,
                Route.Location,
                Route.Security,
                Route.Migration,
                Route.Gestures,
                Route.Finish,
            ),
            SetupFlow.steps(isPrimaryUser = true),
        )
        assertEquals(
            listOf(
                Route.Welcome,
                Route.Location,
                Route.Security,
                Route.Migration,
                Route.Finish,
            ),
            SetupFlow.steps(isPrimaryUser = false),
        )
        assertNull(SetupFlow.next(isPrimaryUser = true, current = Route.Finish))
        assertNull(SetupFlow.next(isPrimaryUser = true, current = Route.OemUnlock))

        assertEquals(
            listOf(Route.Welcome, Route.OemUnlock),
            SetupFlow.decodeStack(isPrimaryUser = true, encoded = "welcome,oem-unlock"),
        )
        assertEquals(
            listOf(Route.Welcome),
            SetupFlow.decodeStack(isPrimaryUser = false, encoded = "welcome,oem-unlock"),
        )
        assertEquals(
            listOf(Route.Welcome, Route.Location),
            SetupFlow.decodeStack(isPrimaryUser = false, encoded = "welcome,location,gestures,finish"),
        )

        val spoofed = SetupLaunchIntent.parse(Intent("com.evil.SPOOF").putExtra("skip", true))
        assertNull(spoofed.action)
        assertFalse(spoofed.isSetupWizardLaunch)

        val valid =
            SetupLaunchIntent.parse(
                Intent(Intent.ACTION_MAIN).addCategory("android.intent.category.SETUP_WIZARD"),
            )
        assertEquals(Intent.ACTION_MAIN, valid.action)
        assertTrue(valid.isSetupWizardLaunch)
    }
}
