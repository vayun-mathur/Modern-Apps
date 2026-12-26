package com.vayunmathur.fooddelivery.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.fooddelivery.data.CartItem
import com.vayunmathur.fooddelivery.data.CartStore
import com.vayunmathur.fooddelivery.data.SelectedModifier
import com.vayunmathur.fooddelivery.network.BitesAuth
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Exhaustive Cancel + Confirm E2E coverage for all five dialog routes in
 * `ui/DialogEntries.kt`:
 * 1. `ModifierPickerDialog` (new add + Cart re-edit)
 * 2. `PendingCartDialog`
 * 3. `EditProfileDialog`
 * 4. `DeleteAccountDialog`
 * 5. `OrderFeedbackDialog`
 */
@RunWith(AndroidJUnit4::class)
class DialogsE2eTest {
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
    fun modifierPickerDialog_cancelAndConfirm_andCartReEdit() {
        val device = harness.launchDeepLink("fooddelivery://restaurant/1")
        harness.waitText("Burger")

        // Open dialog: required Spice Level blocks confirm until selected.
        harness.clickDesc("Customize Burger")
        harness.waitText("Spice Level")
        harness.waitText("Required")
        harness.waitText("Select up to 2")
        val disabledAdd = harness.waitText("Add $9.99")
        assertFalse(
            "confirm button must be disabled before required modifier is picked",
            disabledAdd.parent?.isEnabled == true && disabledAdd.isEnabled,
        )

        // Cancel path: pick options then Cancel -> Cart stays empty.
        harness.clickText("Mild")
        harness.clickText("Extra Cheese")
        harness.waitText("Add $10.99")
        harness.clickClickableText("Cancel")
        harness.waitGone("Spice Level")
        assertTrue(
            "Cancelling ModifierPickerDialog must not add to cart",
            runBlocking { CartStore.getAll(harness.context).isEmpty() },
        )

        // Confirm path: select Mild + Extra Cheese -> Add $10.99 -> appears in Cart.
        harness.clickDesc("Customize Burger")
        harness.clickText("Mild")
        harness.clickText("Extra Cheese")
        harness.clickClickableText("Add $10.99")
        harness.waitGone("Spice Level")

        harness.clickDesc("Back")
        harness.clickTab(FoodDeliveryE2eHarness.CART_TAB)
        harness.waitText("1x Burger")
        harness.waitText("Mild, Extra Cheese")

        // Re-edit from Cart: Cancel keeps Mild + Extra Cheese.
        harness.clickDesc("Customize Burger")
        harness.waitText("Save changes")
        harness.clickText("Bacon")
        harness.clickClickableText("Cancel")
        harness.waitGone("Save changes")
        harness.waitText("Mild, Extra Cheese")

        // Re-edit from Cart: Confirm (Save changes) adds Bacon (+$2.00 -> $12.99 subtotal).
        harness.clickDesc("Customize Burger")
        harness.clickText("Bacon")
        harness.clickClickableText("Save changes")
        harness.waitGone("Save changes")
        harness.waitText("Mild, Extra Cheese, Bacon")
        harness.waitText("$12.99")
        assertEquals(harness.packageName, device.currentPackageName)
    }

    @Test
    fun pendingCartDialog_cancelKeepsCartAndConfirmReplacesCart() {
        harness.seedCart(
            CartItem(
                menuItem = FoodDeliveryE2eFixtures.customBurger,
                quantity = 1,
                selectedModifiers =
                    listOf(
                        SelectedModifier(modifierGroupId = 1, modifierId = 101, name = "Mild", price = 0),
                    ),
                merchantId = 1,
                merchantName = "Burger Barn",
                lineId = "pending-line-1",
            ),
        )
        val device = harness.launchDeepLink("fooddelivery://restaurant/2")
        harness.waitText("Pasta Palace")
        harness.waitText("Pasta")

        // Adding from Pasta Palace while Burger Barn is in cart triggers PendingCartDialog.
        harness.clickDesc("Add Pasta to cart")
        harness.waitText("Start a new cart?")
        harness.waitText("Adding from Pasta Palace will clear your Burger Barn cart.")

        // Cancel path ("Keep cart"): Burger Barn remains in cart.
        harness.clickClickableText("Keep cart")
        harness.waitGone("Start a new cart?")
        val kept = runBlocking { CartStore.getAll(harness.context) }
        assertEquals(1, kept.size)
        assertEquals("Burger", kept.first().menuItem.name)

        // Confirm path ("Start new cart"): Pasta replaces Burger in cart.
        harness.clickDesc("Add Pasta to cart")
        harness.waitText("Start a new cart?")
        harness.clickClickableText("Start new cart")
        harness.waitGone("Start a new cart?")
        harness.clickDesc("Back")
        harness.clickTab(FoodDeliveryE2eHarness.CART_TAB)
        harness.waitText("1x Pasta")
        harness.waitText("$12.00")
        assertEquals(harness.packageName, device.currentPackageName)
    }

    @Test
    fun editProfileDialog_cancelLeavesProfileUnchangedAndConfirmSaves() {
        harness.seedSignedIn()
        val device = harness.launchApp()
        harness.clickTab(FoodDeliveryE2eHarness.ACCOUNT_TAB)
        harness.waitText("Sam Rivera")

        // Cancel path: edit First name then tap Cancel -> no POST and original name stays.
        harness.clickClickableText("Edit")
        harness.waitText("Edit profile")
        harness.enterTextByLabel("First name", "Canceled")
        harness.clickClickableText("Cancel")
        harness.waitGone("Edit profile")
        harness.waitText("Sam Rivera")
        assertEquals(0, harness.backend.profileUpdateCount)

        // Confirm path: update First name + Email and tap Save changes -> profile updates.
        harness.clickClickableText("Edit")
        harness.waitText("Edit profile")
        harness.enterTextByLabel("First name", "Taylor")
        harness.enterTextByLabel("Email", "taylor@example.com")
        harness.clickClickableText("Save changes")
        harness.waitGone("Edit profile")
        harness.waitText("Taylor Rivera")
        harness.waitText("taylor@example.com")
        harness.scrollToText("Profile updated")
        assertEquals(1, harness.backend.profileUpdateCount)
        assertEquals(harness.packageName, device.currentPackageName)
    }

    @Test
    fun deleteAccountDialog_cancelKeepsSessionAndConfirmDeletesAccount() {
        harness.seedSignedIn()
        val device = harness.launchApp()
        harness.clickTab(FoodDeliveryE2eHarness.ACCOUNT_TAB)
        harness.waitText("Sam Rivera")

        // Cancel path: opens warning dialog, Cancel keeps session signed in.
        harness.scrollToText("Delete account")
        harness.clickClickableText("Delete account")
        harness.waitText("Permanently deletes your account and order history.")
        harness.clickClickableText("Cancel")
        harness.waitGone("Permanently deletes your account and order history.")
        assertTrue("Cancel must preserve signed-in session", BitesAuth.isLoggedIn())
        assertEquals(0, harness.backend.deleteAccountCount)

        // Confirm path: tapping clickable confirm button sends DELETE and signs out.
        harness.scrollToText("Delete account")
        harness.clickClickableText("Delete account")
        harness.waitText("Permanently deletes your account and order history.")
        // Title and confirm button share the label "Delete account"; pick the dialog button.
        val confirmButtons = device.findObjects(By.clickable(true).hasDescendant(By.text("Delete account")))
        assertTrue("expected Delete account confirm button", confirmButtons.isNotEmpty())
        confirmButtons.last().click()
        Thread.sleep(FoodDeliveryE2eHarness.SETTLE_MS)

        harness.waitGone("Permanently deletes your account and order history.")
        harness.scrollToTop()
        harness.waitText("Sign in to Food Delivery")
        assertEquals(1, harness.backend.deleteAccountCount)
        assertFalse("Confirm delete must clear auth token", BitesAuth.isLoggedIn())
        assertEquals(harness.packageName, device.currentPackageName)
    }

    @Test
    fun orderFeedbackDialog_cancelSkipsSubmitAndConfirmPostsRatingNoteAndTip() {
        harness.seedSignedIn()
        val device = harness.launchApp()
        harness.clickTab(FoodDeliveryE2eHarness.ORDERS_TAB)
        harness.waitText("Rate order")

        // Cancel path: interact with stars and note, then Cancel -> zero POSTs.
        harness.clickClickableText("Rate order")
        harness.waitText("Rate your order")
        harness.clickDesc("3 out of 5 stars")
        harness.enterTextByLabel("Feedback (optional)", "Draft note")
        harness.clickClickableText("Cancel")
        harness.waitGone("Rate your order")
        assertTrue("Cancel must not post feedback", harness.backend.recordedFeedback.isEmpty())

        // Confirm path: pick 4 stars, type comment, select $2.00 extra tip, tap Submit.
        harness.clickClickableText("Rate order")
        harness.waitText("Rate your order")
        harness.clickDesc("4 out of 5 stars")
        harness.enterTextByLabel("Feedback (optional)", "Hot and fresh")
        harness.clickText("$2.00")
        harness.clickClickableText("Submit")
        harness.waitGone("Rate your order")

        assertEquals(1, harness.backend.recordedFeedback.size)
        val submitted = harness.backend.recordedFeedback.first()
        assertEquals(FoodDeliveryE2eFixtures.deliveredOrder.id, submitted.orderId)
        assertEquals(4, submitted.rating)
        assertEquals("Hot and fresh", submitted.feedback)
        assertEquals(200, submitted.tips)
        harness.waitText("Burger Barn")
        assertEquals(harness.packageName, device.currentPackageName)
    }
}
