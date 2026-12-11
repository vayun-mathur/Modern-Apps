package com.vayunmathur.parentalcontrols

import android.app.Application
import android.content.Context
import android.content.Intent
import android.view.WindowManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.content.edit
import androidx.room3.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.util.databases
import com.vayunmathur.parentalcontrols.data.BedtimeSchedule
import com.vayunmathur.parentalcontrols.data.ParentPin
import com.vayunmathur.parentalcontrols.data.ParentalControlsDatabase
import com.vayunmathur.parentalcontrols.data.ParentalControlsPrefs
import com.vayunmathur.parentalcontrols.intents.ParentalControlsIntentContract
import com.vayunmathur.parentalcontrols.intents.ReceiverIntentCommand
import com.vayunmathur.parentalcontrols.platform.Enforcer
import com.vayunmathur.parentalcontrols.platform.FakeAndroidKeyStore
import com.vayunmathur.parentalcontrols.platform.SupervisionUiState
import com.vayunmathur.parentalcontrols.ui.BedtimeActions
import com.vayunmathur.parentalcontrols.ui.BedtimeScreen
import com.vayunmathur.parentalcontrols.ui.LockActions
import com.vayunmathur.parentalcontrols.ui.LockScreen
import com.vayunmathur.parentalcontrols.ui.PinGateActions
import com.vayunmathur.parentalcontrols.ui.PinGateActivity
import com.vayunmathur.parentalcontrols.ui.PinGateScreen
import com.vayunmathur.parentalcontrols.ui.dialogs.DailyLimitPickerDialog
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class AuditHardeningTest {
    @get:Rule
    val composeRule = createEmptyComposeRule()

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    private fun seedDatabase() {
        synchronized(databases) {
            if (databases[ParentalControlsDatabase::class] !is ParentalControlsDatabase) {
                databases[ParentalControlsDatabase::class] =
                    Room
                        .inMemoryDatabaseBuilder(app, ParentalControlsDatabase::class.java)
                        .allowMainThreadQueries()
                        .build()
            }
        }
    }

    @Test
    fun prefsRecoverFromCorruptTypesWithDocumentedDefaults() {
        val prefs = ParentalControlsPrefs.get(app)

        app.getSharedPreferences(ParentalControlsPrefs.PREFS_MASTER, Context.MODE_PRIVATE).edit {
            putString("controls_enabled", "not-a-boolean")
        }
        assertTrue(prefs.isControlsEnabled())

        app.getSharedPreferences(ParentalControlsPrefs.PREFS_WEB_FILTERS, Context.MODE_PRIVATE).edit {
            putInt("filter_explicit_sites", 42)
        }
        assertFalse(prefs.isWebFilterEnabled())

        app.getSharedPreferences(ParentalControlsPrefs.PREFS_OBSERVERS, Context.MODE_PRIVATE).edit {
            putBoolean("registered", true)
        }
        assertEquals(emptySet(), prefs.registeredObserverPackages())

        app.getSharedPreferences(ParentalControlsPrefs.PREFS_MANAGED, Context.MODE_PRIVATE).edit {
            putInt("blocked", 7)
        }
        assertEquals(emptySet(), prefs.replaceManagedBlockedPackages(setOf("com.example.game")))

        app.getSharedPreferences(ParentalControlsPrefs.PREFS_LIMITS, Context.MODE_PRIVATE).edit {
            putInt("day", 123)
            putBoolean("reached", true)
            putString("device_reached", "bad")
        }
        assertNull(prefs.limitDay())
        assertEquals(emptySet(), prefs.reachedPackages())
        assertFalse(prefs.isDeviceLimitReached())

        app.getSharedPreferences(ParentalControlsPrefs.PREFS_PIN, Context.MODE_PRIVATE).edit {
            putInt("salt_b64", 9)
            putString("attempts", "bad")
            putString("lockout_until", "bad")
        }
        assertNull(prefs.pinSaltB64())
        assertEquals(0, prefs.pinFailedAttempts())
        assertEquals(0L, prefs.pinLockoutUntilMillis())
    }

    @Test
    fun intentContractValidatesHostAndSetupIntents() {
        assertEquals(Route.Dashboard, ParentalControlsIntentContract.parseHostIntent(null))
        assertEquals(
            Route.Bedtime,
            ParentalControlsIntentContract.parseHostIntent(Intent(ParentalControlsIntentContract.ACTION_BEDTIME)),
        )
        assertEquals(
            Route.Bedtime,
            ParentalControlsIntentContract.parseHostIntent(
                Intent(ParentalControlsIntentContract.ACTION_MANAGE_SUPERVISION_APP_SETTINGS),
            ),
        )
        assertEquals(
            Route.AppLimits,
            ParentalControlsIntentContract.parseHostIntent(Intent(ParentalControlsIntentContract.ACTION_APP_LIMITS)),
        )
        assertEquals(
            Route.Dashboard,
            ParentalControlsIntentContract.parseHostIntent(Intent("com.evil.UNKNOWN_ACTION")),
        )
        assertEquals(
            Route.PinSetup,
            ParentalControlsIntentContract.parseHostIntent(
                Intent(ParentalControlsIntentContract.ACTION_DASHBOARD)
                    .putExtra(ParentalControlsIntentContract.EXTRA_PIN_SETUP, true),
            ),
        )

        assertTrue(ParentalControlsIntentContract.isValidSetupIntent(null))
        assertTrue(
            ParentalControlsIntentContract.isValidSetupIntent(
                Intent(ParentalControlsIntentContract.ACTION_INSTALL_SUPERVISION_APP),
            ),
        )
        assertFalse(ParentalControlsIntentContract.isValidSetupIntent(Intent("com.evil.HIJACK")))
    }

    @Test
    fun intentContractValidatesBroadcastAndPackageExtras() {
        assertNotNull(ParentalControlsIntentContract.parseBootIntent(Intent(Intent.ACTION_BOOT_COMPLETED)))
        assertNull(ParentalControlsIntentContract.parseBootIntent(Intent(Intent.ACTION_VIEW)))

        assertNotNull(
            ParentalControlsIntentContract.parsePackageReplacedIntent(Intent(Intent.ACTION_MY_PACKAGE_REPLACED)),
        )
        assertNull(ParentalControlsIntentContract.parsePackageReplacedIntent(Intent(Intent.ACTION_PACKAGE_REPLACED)))

        assertNotNull(ParentalControlsIntentContract.parseTimeChangedIntent(Intent(Intent.ACTION_TIME_CHANGED)))
        assertNotNull(ParentalControlsIntentContract.parseTimeChangedIntent(Intent(Intent.ACTION_TIMEZONE_CHANGED)))
        assertNotNull(ParentalControlsIntentContract.parseTimeChangedIntent(Intent(Intent.ACTION_DATE_CHANGED)))
        assertNull(ParentalControlsIntentContract.parseTimeChangedIntent(Intent(Intent.ACTION_VIEW)))

        assertEquals(
            ReceiverIntentCommand.LimitReached("com.example.game"),
            ParentalControlsIntentContract.parseLimitReachedIntent(
                Intent().putExtra(ParentalControlsIntentContract.EXTRA_PACKAGE_NAME, "com.example.game"),
            ),
        )
        assertNull(
            ParentalControlsIntentContract.parseLimitReachedIntent(
                Intent().putExtra(ParentalControlsIntentContract.EXTRA_PACKAGE_NAME, "bad\npkg"),
            ),
        )
        assertNull(
            ParentalControlsIntentContract.parseLimitReachedIntent(
                Intent().putExtra(ParentalControlsIntentContract.EXTRA_PACKAGE_NAME, "single"),
            ),
        )
        assertNull(
            ParentalControlsIntentContract.parseBlockedPackage(
                Intent().putExtra(ParentalControlsIntentContract.EXTRA_BLOCKED_PACKAGE, "../escape"),
            ),
        )
        assertEquals(
            "com.example.app",
            ParentalControlsIntentContract.parseBlockedPackage(
                Intent().putExtra(ParentalControlsIntentContract.EXTRA_BLOCKED_PACKAGE, "com.example.app"),
            ),
        )
    }

    @Test
    fun pinGateActivitySetsFlagSecure() {
        ActivityScenario.launch(PinGateActivity::class.java).use { scenario ->
            var secure = false
            scenario.onActivity { activity ->
                secure = (activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
            }
            assertTrue(secure, "PinGateActivity must set FLAG_SECURE")
        }
    }

    @Test
    fun hostAppliesFlagSecureOnlyWhilePinScreenIsActive() {
        seedDatabase()
        FakeAndroidKeyStore.install()
        ParentPin.get(app).set("1234")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            waitForText("Controls for this phone")
            var secureOnDashboard = true
            scenario.onActivity { activity ->
                secureOnDashboard =
                    (activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
            }
            assertFalse(secureOnDashboard, "Dashboard should not keep FLAG_SECURE")

            composeRule.onNodeWithText("Daily limit").performClick()
            waitForText("Parent PIN")
            var secureOnGate = false
            scenario.onActivity { activity ->
                secureOnGate =
                    (activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
            }
            assertTrue(secureOnGate, "MainActivity must set FLAG_SECURE while PinGate is active")

            composeRule.onNodeWithText("Cancel").performClick()
            waitForText("Controls for this phone")
            var secureAfterCancel = true
            scenario.onActivity { activity ->
                secureAfterCancel =
                    (activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
            }
            assertFalse(secureAfterCancel, "FLAG_SECURE should clear after leaving PinGate")
        }
    }

    @Test
    @Config(qualifiers = "w1000dp-h800dp")
    fun tabletLayoutShowsTwoPaneDashboardAndPlaceholderThenDetail() {
        seedDatabase()
        FakeAndroidKeyStore.install()
        ParentPin.get(app).set("1234")
        ActivityScenario.launch(MainActivity::class.java).use {
            waitForText("Controls for this phone")
            composeRule
                .onNodeWithText("Choose a control on the left to review or edit its settings.")
                .assertIsDisplayed()

            composeRule.onNodeWithText("Daily limit").performClick()
            waitForText("Parent PIN")
            // Both panes remain visible side by side on tablet width.
            composeRule.onNodeWithText("Controls for this phone").assertIsDisplayed()
            composeRule.onNodeWithText("Parent PIN").assertIsDisplayed()
        }
    }

    private fun waitForText(text: String) {
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            val found =
                runCatching {
                    composeRule.onNodeWithText(text).assertIsDisplayed()
                    true
                }.getOrDefault(false)
            if (found) return
            Thread.sleep(50)
        }
        composeRule.onNodeWithText(text).assertIsDisplayed()
    }
}

@RunWith(RobolectricTestRunner::class)
class AccessibilitySemanticsTest {
    @get:Rule
    val rule =
        androidx.compose.ui.test.junit4
            .createComposeRule()

    @Test
    fun bedtimeDayChipsExposeFullDayNamesAndCheckboxRole() {
        rule.setContent {
            DynamicTheme {
                BedtimeScreen(
                    state = SupervisionUiState(schedule = BedtimeSchedule(enabled = true), loading = false),
                    actions = BedtimeActions({}, { _, _ -> }, { _, _ -> }, {}, { _, _ -> }),
                )
            }
        }
        val expectedDays = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
        for (day in expectedDays) {
            rule
                .onNodeWithContentDescription(day)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
        }
    }

    @Test
    fun pinGateErrorAndLockHintExposeAssertiveLiveRegions() {
        rule.setContent {
            DynamicTheme {
                PinGateScreen(
                    error = "Wrong PIN. Try again.",
                    lockedOut = false,
                    actions = PinGateActions({ false }, {}),
                )
            }
        }
        rule
            .onNodeWithText("Wrong PIN. Try again.")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))
    }

    @Test
    fun lockScreenHintExposesAssertiveLiveRegion() {
        rule.setContent {
            DynamicTheme {
                LockScreen(
                    reason = Enforcer.BlockReason.Bedtime,
                    appLabel = "Video Tube",
                    actions = LockActions({}, {}),
                )
            }
        }
        rule
            .onNodeWithText("Unavailable during bedtime.")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))
    }

    @Test
    fun dailyLimitPickerRowsExposeRadioRoleAndSelectedState() {
        rule.setContent {
            DynamicTheme {
                DailyLimitPickerDialog(
                    onPick = {},
                    onDismiss = {},
                    currentMinutes = 120,
                )
            }
        }
        rule
            .onNodeWithText("2 h")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
        rule
            .onNodeWithText("No limit")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, false))
    }
}
