package com.vayunmathur.fooddelivery.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.fooddelivery.data.AddressStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Address & location setup E2E tests: empty state, `AddressFormCard` entry +
 * validation + geocode error + save, editing an address, switching active
 * default address, deleting addresses, and persistence via [AddressStore].
 */
@RunWith(AndroidJUnit4::class)
class AddressManagementE2eTest {
    private val harness = FoodDeliveryE2eHarness()

    @Before
    fun setUp() {
        harness.setUp()
    }

    @After
    fun tearDown() {
        harness.tearDown()
    }

    @Test
    fun addressForm_validationGeocodeErrorSaveAndPersistUnlocksHome() {
        val device = harness.launchApp()
        harness.waitText("Set your address")

        // Account shows empty saved-addresses state.
        harness.clickTab(FoodDeliveryE2eHarness.ACCOUNT_TAB)
        harness.scrollToText("No saved addresses")

        // Open Add Address form, verify required validation on empty submit.
        harness.clickDesc("Add address")
        harness.waitText("Add Address")
        harness.clickText("Save")
        harness.scrollToText("Required")

        // Fill all fields, first with failing geocoder to verify offline error handling.
        geocoderForTest = { _, _ -> null }
        harness.scrollToTop()
        harness.enterTextByLabel("Label (e.g. Home, Work)", "Loft")
        harness.enterTextByLabel("Street address *", "742 Evergreen Terrace")
        harness.enterTextByLabel("City *", "Springfield")
        harness.enterTextByLabel("State *", "IL")
        harness.enterTextByLabel("Zip code *", "62704")
        harness.enterTextByLabel("Apt / Unit", "3A")
        harness.enterTextByLabel("Gate code", "#4321")
        harness.enterTextByLabel("Delivery instructions (optional)", "Ring twice")
        harness.clickText("Save")
        harness.scrollToText("Couldn't verify this address")

        // Now supply deterministic coordinates and save cleanly.
        geocoderForTest = { _, _ -> 37.5 to -122.3 }
        harness.clickText("Save")
        harness.waitGone("Add Address")
        harness.scrollToText("Loft")
        harness.waitText("Default")
        harness.waitText("742 Evergreen Terrace")
        harness.waitText("Springfield, IL 62704")

        // Verify persisted in AddressStore and survives relaunch + unlocks Home merchants.
        val saved = runBlocking { AddressStore.getAll(harness.context) }
        assertEquals(1, saved.size)
        assertEquals("Loft", saved.first().label)
        assertTrue(saved.first().isDefault)

        harness.launchApp()
        harness.waitText("Burger Barn")
        assertEquals(harness.packageName, device.currentPackageName)
    }

    @Test
    fun editSwitchDefaultAndDeleteAddresses_persistAcrossRelaunch() {
        harness.seedAddresses(
            FoodDeliveryE2eFixtures.homeAddress,
            FoodDeliveryE2eFixtures.workAddress,
        )
        val device = harness.launchApp()
        harness.clickTab(FoodDeliveryE2eHarness.ACCOUNT_TAB)
        harness.scrollToText("Apartment")
        harness.waitText("Default")
        harness.scrollToText("Office")
        harness.waitText("Set Default")

        // Edit first address: Cancel preserves original; Save persists update.
        harness.scrollToTop()
        harness.clickClickableText("Edit")
        harness.waitText("Edit Address")
        harness.enterTextByLabel("Label (e.g. Home, Work)", "Temporary")
        harness.clickText("Cancel")
        harness.waitGone("Edit Address")
        harness.scrollToText("Apartment")

        harness.clickClickableText("Edit")
        harness.waitText("Edit Address")
        harness.enterTextByLabel("Label (e.g. Home, Work)", "Main Apt")
        harness.clickText("Save")
        harness.waitGone("Edit Address")
        harness.scrollToText("Main Apt")

        // Switch default to Office and verify persistence after relaunch.
        harness.scrollToText("Set Default")
        harness.clickClickableText("Set Default")
        val afterDefault = runBlocking { AddressStore.getDefault(harness.context) }
        assertEquals("Office", afterDefault?.label)

        harness.launchApp()
        harness.clickTab(FoodDeliveryE2eHarness.ACCOUNT_TAB)
        harness.scrollToText("Main Apt")
        harness.scrollToText("Office")

        // Delete Office, then delete Main Apt -> empty state on Account & Home.
        harness.clickDesc("Delete Office")
        harness.waitGone("Office")
        harness.clickDesc("Delete Main Apt")
        harness.waitGone("Main Apt")
        harness.scrollToText("No saved addresses")
        assertNull(runBlocking { AddressStore.getDefault(harness.context) })

        harness.clickTab(FoodDeliveryE2eHarness.HOME_TAB)
        harness.waitText("Set your address")
        assertEquals(harness.packageName, device.currentPackageName)
    }
}
