package com.vayunmathur.travel.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Settings screen E2E: empty states, adding/persisting/removing frequent-flyer
 * accounts (using the offline `airlines.tsv` dropdown), and adding/persisting/
 * removing local booking profiles.
 */
@RunWith(AndroidJUnit4::class)
class TravelSettingsE2eTest {

    @Before
    fun setUp() = TravelE2eHarness.clearAllState()

    @After
    fun tearDown() = TravelE2eHarness.clearAllState()

    @Test
    fun settings_emptyState_displaysEmptyHintsAndDisabledSaveButtons() {
        val device = TravelE2eHarness.launchApp()
        TravelE2eHarness.openSettings(device)

        TravelE2eHarness.waitText(device, "Frequent flyer numbers")
        TravelE2eHarness.waitText(device, "No frequent flyer numbers yet.")
        TravelE2eHarness.assertButtonEnabled(device, "Save", expectedEnabled = false)

        TravelE2eHarness.scrollToText(device, "Booking profiles")
        TravelE2eHarness.waitText(device, "No profiles yet.")
        TravelE2eHarness.scrollToText(device, "Save profile")
        TravelE2eHarness.assertButtonEnabled(device, "Save profile", expectedEnabled = false)
        assertEquals(TravelE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun frequentFlyer_addPersistsAcrossReentry_andRemoveRestoresEmptyState() {
        val device = TravelE2eHarness.launchApp()
        TravelE2eHarness.openSettings(device)

        // Pick United Airlines from the offline airlines dropdown and save an account.
        TravelE2eHarness.fillLabeledField(device, "Airline", "United Airlines")
        TravelE2eHarness.clickText(device, "United Airlines (UA)")
        TravelE2eHarness.fillLabeledField(device, "Account number", "UA99887766")
        TravelE2eHarness.clickText(device, "Save")

        TravelE2eHarness.scrollToText(device, "United Airlines")
        TravelE2eHarness.waitText(device, "UA · UA99887766")
        assertNull(device.findObject(By.text("No frequent flyer numbers yet.")))

        // Navigate back to Home and re-open Settings to verify Room persistence.
        TravelE2eHarness.navigateBack(device)
        TravelE2eHarness.waitText(device, "Search flights")
        TravelE2eHarness.openSettings(device)
        TravelE2eHarness.waitText(device, "United Airlines")
        TravelE2eHarness.waitText(device, "UA · UA99887766")

        // Remove the saved account and verify empty state returns.
        TravelE2eHarness.clickDesc(device, "Remove United Airlines")
        TravelE2eHarness.waitText(device, "No frequent flyer numbers yet.")
        assertNull(device.findObject(By.text("UA · UA99887766")))
        assertEquals(TravelE2eHarness.packageName(), device.currentPackageName)
    }

    @Test
    fun bookingProfile_addPersistsAcrossReentry_andRemoveRestoresEmptyState() {
        val device = TravelE2eHarness.launchApp()
        TravelE2eHarness.openSettings(device)

        TravelE2eHarness.scrollToText(device, "Add a profile")
        TravelE2eHarness.fillLabeledField(device, "First name", "Dana")
        TravelE2eHarness.fillLabeledField(device, "Last name", "Patel")
        TravelE2eHarness.fillLabeledField(device, "Email", "dana@example.com")
        TravelE2eHarness.fillLabeledField(device, "Phone (optional)", "+14155550199")
        TravelE2eHarness.clickText(device, "Save profile")

        TravelE2eHarness.scrollToText(device, "Dana Patel")
        TravelE2eHarness.waitText(device, "dana@example.com")
        assertNull(device.findObject(By.text("No profiles yet.")))

        // Navigate back to Home and re-open Settings to verify Room persistence.
        TravelE2eHarness.navigateBack(device)
        TravelE2eHarness.waitText(device, "Search flights")
        TravelE2eHarness.openSettings(device)
        TravelE2eHarness.scrollToText(device, "Dana Patel")
        TravelE2eHarness.waitText(device, "dana@example.com")

        // Remove the profile and verify empty state returns.
        TravelE2eHarness.clickDesc(device, "Remove Dana Patel")
        TravelE2eHarness.waitText(device, "No profiles yet.")
        assertNull(device.findObject(By.text("dana@example.com")))
        assertEquals(TravelE2eHarness.packageName(), device.currentPackageName)
    }
}
