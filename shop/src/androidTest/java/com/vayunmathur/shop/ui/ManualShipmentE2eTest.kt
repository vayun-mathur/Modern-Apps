package com.vayunmathur.shop.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.shop.MainActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end tests for arbitrary manual shipment tracking ("Add order") on the Orders tab:
 * - Adding a manual shipment from the empty state with live carrier auto-detection (UPS).
 * - Editing title/notes, marking as delivered, verifying persistence across cold relaunch,
 *   and deleting back to the empty state.
 * - Coexistence with completed Shop orders (manual shipment editable/deletable while completed
 *   Shop order remains non-deletable).
 */
@RunWith(AndroidJUnit4::class)
class ManualShipmentE2eTest {
    @Before
    fun setUp() {
        ShopE2eHarness.installBackend()
    }

    @After
    fun tearDown() {
        ShopE2eHarness.restoreBackend()
    }

    @Test
    fun ordersTab_addEditMarkDeliveredPersistAndDeleteManualShipment() {
        ShopE2eHarness.resetState(profile = ShopE2eFixtures.VALID_PROFILE, orders = emptyList())
        val device = ShopE2eHarness.launchAction(MainActivity.ACTION_SHOW_ORDERS)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.NO_ORDERS_TEXT)

        // Open Add order dialog from empty state.
        ShopE2eHarness.clickText(device, ShopE2eFixtures.BUTTON_ADD_ORDER)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.DIALOG_TRACK_SHIPMENT)
        ShopE2eHarness.assertButtonDisabled(device, ShopE2eFixtures.BUTTON_SAVE)

        // Fill item name, sender, and UPS tracking number -> live carrier auto-detection chip appears.
        ShopE2eHarness.fillProfileField(device, 0, ShopE2eFixtures.FIELD_SHIPMENT_TITLE, "Studio Headphones")
        ShopE2eHarness.fillProfileField(device, 1, ShopE2eFixtures.FIELD_SHIPMENT_SENDER, "Audio Lab")
        ShopE2eHarness.fillProfileField(device, 2, ShopE2eFixtures.FIELD_TRACKING_NUMBER, "1Z999AA10123456784")
        ShopE2eHarness.waitText(device, "Detected: UPS")

        ShopE2eHarness.clickEnabledText(device, ShopE2eFixtures.BUTTON_SAVE)

        // Verify shipment renders cleanly on Orders tab.
        ShopE2eHarness.waitText(device, "Studio Headphones")
        ShopE2eHarness.waitText(device, "Audio Lab")
        ShopE2eHarness.waitText(device, "UPS")
        ShopE2eHarness.waitText(device, "1Z999AA10123456784")
        ShopE2eHarness.waitText(device, ShopE2eFixtures.STATUS_IN_TRANSIT)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.BUTTON_TRACK_PACKAGE)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.BUTTON_COPY_TRACKING)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.BUTTON_MARK_DELIVERED)

        // Edit the manual shipment.
        ShopE2eHarness.clickDesc(device, ShopE2eFixtures.DESC_EDIT)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.DIALOG_EDIT_SHIPMENT)
        ShopE2eHarness.fillProfileField(
            device,
            0,
            ShopE2eFixtures.FIELD_SHIPMENT_TITLE,
            "Studio Headphones Pro",
            currentValue = "Studio Headphones",
        )
        ShopE2eHarness.clickEnabledText(device, ShopE2eFixtures.BUTTON_SAVE)
        ShopE2eHarness.waitText(device, "Studio Headphones Pro")

        // Mark as delivered.
        ShopE2eHarness.clickText(device, ShopE2eFixtures.BUTTON_MARK_DELIVERED)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.STATUS_DELIVERED)
        ShopE2eHarness.waitGoneText(device, ShopE2eFixtures.BUTTON_MARK_DELIVERED)

        // Cold relaunch verifies persistence.
        ShopE2eHarness.relaunch(device)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.SEARCH_INITIAL_TITLE)
        ShopE2eHarness.clickTab(device, ShopE2eFixtures.TAB_ORDERS)
        ShopE2eHarness.waitText(device, "Studio Headphones Pro")
        ShopE2eHarness.waitText(device, ShopE2eFixtures.STATUS_DELIVERED)
        ShopE2eHarness.waitText(device, "1Z999AA10123456784")

        // Delete returns to empty state.
        ShopE2eHarness.clickDesc(device, ShopE2eFixtures.DESC_DELETE)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.NO_ORDERS_TEXT)
        ShopE2eHarness.assertForeground(device)
    }

    @Test
    fun ordersTab_manualShipmentAlongsideCompletedShopOrder_keepsShopOrderNonDeletable() {
        ShopE2eHarness.resetState(
            profile = ShopE2eFixtures.VALID_PROFILE,
            orders = listOf(ShopE2eFixtures.COMPLETED_ORDER),
        )
        val device = ShopE2eHarness.launchAction(MainActivity.ACTION_SHOW_ORDERS)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.STORE_KITCHEN)
        assertEquals(0, device.findObjects(By.desc(ShopE2eFixtures.DESC_DELETE)).size)

        // Add manual shipment via top-bar Add order action.
        ShopE2eHarness.clickText(device, ShopE2eFixtures.BUTTON_ADD_ORDER)
        ShopE2eHarness.waitText(device, ShopE2eFixtures.DIALOG_TRACK_SHIPMENT)
        ShopE2eHarness.fillProfileField(device, 0, ShopE2eFixtures.FIELD_SHIPMENT_TITLE, "Bike Helmet")
        ShopE2eHarness.fillProfileField(device, 2, ShopE2eFixtures.FIELD_TRACKING_NUMBER, "9400111899223333444455")
        ShopE2eHarness.waitText(device, "Detected: USPS")
        ShopE2eHarness.clickEnabledText(device, ShopE2eFixtures.BUTTON_SAVE)

        ShopE2eHarness.waitText(device, "Bike Helmet")
        ShopE2eHarness.waitText(device, "USPS")
        assertEquals(1, device.findObjects(By.desc(ShopE2eFixtures.DESC_DELETE)).size)

        // Deleting the manual shipment leaves the completed Shop order intact and non-deletable.
        ShopE2eHarness.clickDesc(device, ShopE2eFixtures.DESC_DELETE)
        ShopE2eHarness.waitGoneText(device, "Bike Helmet")
        ShopE2eHarness.waitText(device, ShopE2eFixtures.STORE_KITCHEN)
        assertNull(device.findObject(By.text("Bike Helmet")))
        assertEquals(0, device.findObjects(By.desc(ShopE2eFixtures.DESC_DELETE)).size)
        ShopE2eHarness.assertForeground(device)
    }
}
