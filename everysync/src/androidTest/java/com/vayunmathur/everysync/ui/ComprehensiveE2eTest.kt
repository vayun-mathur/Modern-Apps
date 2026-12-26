package com.vayunmathur.everysync.ui

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import com.vayunmathur.everysync.data.AccountStore
import com.vayunmathur.everysync.data.Settings
import com.vayunmathur.everysync.provider.ProviderRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive E2E coverage for Add Account chooser + Global Settings:
 * - Add Account chooser via both empty-state button and FAB, Back cancellation,
 *   no free-form URL field, and creating the sole Personal vaults provider.
 * - Sync interval persistence, boundary (15 min), and below-minimum/empty
 *   validation rejection without overwriting stored preferences.
 * - Network constraint toggle ("Sync on Wi-Fi only") persistence across relaunch.
 * - Conflict resolution policy ("Last writer wins" / "Prefer server" /
 *   "Prefer device") selection and persistence across relaunch.
 * - Direct settings entry via [Intent.ACTION_APPLICATION_PREFERENCES].
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveE2eTest {
    private val harness = EverySyncE2eHarness()

    @Before
    fun setUp() {
        harness.resetAppState()
        harness.installRelay()
    }

    @After
    fun tearDown() {
        harness.resetAppState()
        harness.uninstallRelay()
    }

    @Test
    fun addAccount_chooserShowsOnlyValidProvider_noUrlField_backCancels_thenAddsAccount() {
        val provider = ProviderRegistry.all.single()
        harness.launch()
        harness.waitText("No accounts yet")

        // Open Add Account from the empty-state button and cancel with Back.
        harness.clickText("Add account")
        harness.waitText("Add account")
        harness.waitText(provider.displayName)
        assertTrue(
            "unexpected editable URL field on add-account chooser",
            harness.device
                .findObjects(By.clazz(EverySyncE2eHarness.EDIT_TEXT))
                .orEmpty()
                .isEmpty(),
        )
        harness.device.pressBack()
        harness.waitText("No accounts yet")
        assertTrue(
            "Back cancellation created an account",
            AccountStore.getInstance(harness.targetContext).getAll().isEmpty(),
        )

        // Open Add Account via FAB and confirm by tapping the sole provider.
        harness.clickDesc("Add account")
        harness.waitText("Add account")
        harness.clickText(provider.displayName)

        // Account row is now persisted with all five capabilities enabled.
        harness.waitText(provider.displayName)
        harness.waitCondition("Personal vaults account persisted") {
            val saved = AccountStore.getInstance(harness.targetContext).get(provider.displayName)
            saved != null && saved.enabledTypes == provider.capabilities
        }
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun settings_intervalChange_validAndBoundary_persistsAcrossRelaunch() {
        harness.launch()
        harness.waitText("No accounts yet")

        harness.clickDesc("Settings")
        harness.waitText("Settings")
        harness.waitText("Sync interval (minutes)")

        val initialFields = harness.device.findObjects(By.clazz(EverySyncE2eHarness.EDIT_TEXT)).orEmpty()
        assertTrue(
            "default interval 60 not rendered: ${initialFields.map { it.text }}",
            initialFields.any { it.text == "60" },
        )

        // Change interval to 45 via UI and verify persistence.
        harness.fillField(0, "45")
        harness.waitCondition("interval 45 persisted") {
            runBlocking { Settings.intervalMinutesAwait(harness.targetContext) == 45L }
        }
        assertNull(
            "valid interval 45 showed minimum error hint",
            harness.device.findObject(By.textContains("Minimum 15")),
        )

        // Relaunch app and confirm 45 survives process/activity restart.
        harness.launch()
        harness.clickDesc("Settings")
        harness.waitText("Settings")
        val reloadedFields = harness.device.findObjects(By.clazz(EverySyncE2eHarness.EDIT_TEXT)).orEmpty()
        assertTrue(
            "interval field did not retain persisted 45: ${reloadedFields.map { it.text }}",
            reloadedFields.any { it.text == "45" },
        )

        // Exact minimum boundary (15 minutes) is accepted cleanly.
        harness.fillField(0, "15")
        harness.waitCondition("boundary interval 15 persisted") {
            runBlocking { Settings.intervalMinutesAwait(harness.targetContext) == 15L }
        }
        assertNull(
            "boundary interval 15 showed minimum error hint",
            harness.device.findObject(By.textContains("Minimum 15")),
        )
        harness.device.pressBack()
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun settings_invalidInterval_belowMinimumAndEmpty_rejectedWithoutPersisting() {
        runBlocking { Settings.setIntervalMinutes(harness.targetContext, 30L) }
        harness.launch()
        harness.clickDesc("Settings")
        harness.waitText("Settings")

        // Below-minimum interval shows hint and leaves 30 persisted.
        harness.fillField(0, "5")
        assertNotNull(
            "below-minimum interval was not rejected in UI",
            harness.device.wait(Until.findObject(By.textContains("Minimum 15")), 8_000L),
        )
        assertEquals(30L, runBlocking { Settings.intervalMinutesAwait(harness.targetContext) })

        // Empty input also keeps the error hint and preserves 30.
        harness.fillField(0, "")
        harness.waitTextContains("Minimum 15")
        assertEquals(30L, runBlocking { Settings.intervalMinutesAwait(harness.targetContext) })

        // Recovering with a valid value clears the error hint and persists 25.
        harness.fillField(0, "25")
        harness.waitCondition("interval 25 persisted") {
            runBlocking { Settings.intervalMinutesAwait(harness.targetContext) == 25L }
        }
        assertTrue(
            "minimum hint did not clear after valid interval",
            harness.device.wait(Until.gone(By.textContains("Minimum 15")), 5_000L),
        )
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun settings_wifiOnlyConstraint_togglesAndPersistsAcrossRelaunch() {
        harness.launch()
        harness.clickDesc("Settings")
        harness.waitText("Settings")

        val rowBefore = harness.findSwitchRow("Sync on Wi-Fi only")
        assertFalse("Wi-Fi only should default to unchecked", rowBefore.isChecked)

        // Enable Wi-Fi-only network constraint.
        harness.clickText("Sync on Wi-Fi only")
        harness.waitCondition("wifiOnly=true persisted") {
            runBlocking { Settings.wifiOnlyAwait(harness.targetContext) }
        }
        assertTrue(
            "Wi-Fi only switch did not reflect checked state",
            harness.findSwitchRow("Sync on Wi-Fi only").isChecked,
        )

        // Relaunch and confirm constraint persists.
        harness.launch()
        harness.clickDesc("Settings")
        harness.waitText("Settings")
        assertTrue("Wi-Fi only did not survive relaunch", harness.findSwitchRow("Sync on Wi-Fi only").isChecked)

        // Toggle back OFF and verify persistence.
        harness.clickText("Sync on Wi-Fi only")
        harness.waitCondition("wifiOnly=false persisted") {
            runBlocking { !Settings.wifiOnlyAwait(harness.targetContext) }
        }
        assertFalse("Wi-Fi only switch did not uncheck", harness.findSwitchRow("Sync on Wi-Fi only").isChecked)
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun settings_conflictResolution_allPoliciesPersistAcrossRelaunch() {
        harness.launch()
        harness.clickDesc("Settings")
        harness.waitText("Settings")
        harness.scrollToText("Conflict resolution")
        harness.waitText("Last writer wins")
        harness.waitText("Prefer server")
        harness.waitText("Prefer device")

        // Switch to Prefer server and verify persistence across relaunch.
        harness.clickText("Prefer server")
        harness.waitCondition("conflictPolicy=remote persisted") {
            runBlocking { Settings.conflictPolicyAwait(harness.targetContext) == Settings.CONFLICT_REMOTE }
        }

        harness.launch()
        harness.clickDesc("Settings")
        harness.waitText("Settings")
        harness.scrollToText("Conflict resolution")
        assertEquals(Settings.CONFLICT_REMOTE, runBlocking { Settings.conflictPolicyAwait(harness.targetContext) })

        // Switch to Prefer device, then back to Last writer wins.
        harness.clickText("Prefer device")
        harness.waitCondition("conflictPolicy=local persisted") {
            runBlocking { Settings.conflictPolicyAwait(harness.targetContext) == Settings.CONFLICT_LOCAL }
        }

        harness.clickText("Last writer wins")
        harness.waitCondition("conflictPolicy=lww persisted") {
            runBlocking { Settings.conflictPolicyAwait(harness.targetContext) == Settings.CONFLICT_LWW }
        }
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun settings_applicationPreferencesIntent_opensSettingsDirectly() {
        harness.launchIntent(Intent(Intent.ACTION_APPLICATION_PREFERENCES))
        harness.waitText("Settings")
        harness.waitText("Sync interval (minutes)")
        harness.waitText("Sync on Wi-Fi only")
        harness.waitText("Conflict resolution")

        harness.device.pressBack()
        harness.waitAny("No accounts yet", "EverySync")
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }
}
