package com.vayunmathur.fooddelivery.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.fooddelivery.data.AddressStore
import com.vayunmathur.fooddelivery.data.AuthToken
import com.vayunmathur.fooddelivery.data.CartStore
import com.vayunmathur.fooddelivery.data.SavedAddress
import com.vayunmathur.fooddelivery.network.BitesAuth
import com.vayunmathur.fooddelivery.network.BitesCore
import com.vayunmathur.fooddelivery.platform.AppInit
import com.vayunmathur.library.network.SimpleResponse
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap e2e for fooddelivery: Deals, Orders, address validation,
 * modifier pricing, and order feedback.
 *
 * Seam (same as ComprehensiveEffectE2eTest): `BitesCore.transport` is an
 * `internal var` reachable from this module's androidTest, so the fake
 * below makes every Bites call deterministic. A fixed in-memory token
 * (`BitesAuth.setToken`) makes Orders treat the session as signed in;
 * no real account, network, or payment is involved. The fake answers
 * only the endpoints these tests exercise; everything else is a 404,
 * which the app maps to its normal empty/error states.
 *
 * UiDevice polling, not compose-test (see FullE2eTest for why).
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {

    private val realTransport = BitesCore.transport

    @After
    fun restoreTransport() {
        BitesCore.transport = realTransport
        BitesAuth.clearToken()
    }

    private fun installFakeTransport() {
        BitesCore.transport = { url, _, _, _ ->
            when {
                url.contains("/orders/past/all") -> SimpleResponse(
                    200, "",
                    """{"data":[{"id":7,"uuid":"order-uuid-7","createdAt":"2026-01-02T12:00:00","channel":"ORDER_CHANNEL_STOREFRONT_DELIVERY","merchant":{"id":1,"name":"Burger Barn"},"orderItems":[{"id":1,"name":"Burger","quantity":1,"price":999}],"orderTotal":1089,"deliveredAt":"2026-01-02T13:00:00"}]}""",
                    emptyMap(), url,
                )
                url.contains("/feedback") -> SimpleResponse(200, "", "{}", emptyMap(), url)
                url.contains("/deals/42/progress") -> SimpleResponse(
                    200, "",
                    """{"data":{"ordersCount":0,"isComplete":false}}""",
                    emptyMap(), url,
                )
                url.contains("/deals") -> SimpleResponse(
                    200, "",
                    """{"data":[{"id":42,"title":"Seeded Five Dollar Deal","description":"Feature-gap seeded deal","merchantId":1,"merchantName":"Burger Barn","discountAmount":500,"discountPercent":0,"isActive":true,"minOrderCount":0}]}""",
                    emptyMap(), url,
                )
                url.contains("/merchants/all/stores") -> SimpleResponse(
                    200, "",
                    """{"data":{"merchants":[{"id":1,"name":"Burger Barn","latitude":37.5,"longitude":-122.3,"averageRating":4.5}]}}""",
                    emptyMap(), url,
                )
                url.contains("/merchants/1") -> SimpleResponse(
                    200, "",
                    """{"data":{"id":1,"name":"Burger Barn","categories":[{"id":1,"name":"Mains","itemIds":[10]}],"items":[{"id":10,"name":"Burger","description":"Tasty","price":999,"merchantId":1,"modifierGroups":[{"id":1,"name":"Extras","required":false,"minSelections":0,"maxSelections":2,"modifiers":[{"id":11,"name":"Extra Cheese","price":100},{"id":12,"name":"Bacon","price":200}]}]}]}}""",
                    emptyMap(), url,
                )
                else -> SimpleResponse(404, "", "{}", emptyMap(), url)
            }
        }
    }

    private fun seedSignedInSession() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        installFakeTransport()
        AppInit.start(context)
        runBlocking { AppInit.awaitReady() }
        // Fixed deterministic token; the fake transport accepts any bearer.
        BitesAuth.setToken(AuthToken("feature-gap-access", "feature-gap-refresh", "Bearer", 3600))
    }

    private fun seedDefaultAddressAndEmptyCart() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        runBlocking {
            AddressStore.save(
                context,
                SavedAddress(
                    id = "feature-gap-home", label = "Home",
                    addressStreet = "1 Main Street", addressCity = "Springfield",
                    addressState = "IL", addressZip = "62701",
                    latitude = 37.5, longitude = -122.3, isDefault = true,
                ),
            )
            CartStore.save(context, emptyList())
        }
    }

    @Test
    fun dealsTab_seededFakeTransport_showsSeededDeal() {
        seedSignedInSession()
        val device = launch()
        clickText(device, DEALS_TAB)
        waitText(device, DEAL_TITLE)
        waitText(device, DEAL_SAVINGS)
        waitText(device, RESTAURANT_NAME)
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun ordersList_seededFakeTransport_showsSeededOrder() {
        seedSignedInSession()
        val device = launch()
        clickText(device, ORDERS_TAB)
        waitText(device, RESTAURANT_NAME)
        waitTextContains(device, CART_ITEM_TEXT)
        waitText(device, DELIVERED_STATUS)
        waitText(device, ORDER_TOTAL)
        waitText(device, RATE_ORDER_BUTTON)
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun accountAddresses_addForm_emptySaveShowsRequired() {
        val device = launch()
        clickText(device, ACCOUNT_TAB)
        val addAddress = waitDesc(device, ADD_ADDRESS_DESC)
        addAddress.click()
        Thread.sleep(600)
        waitText(device, ADD_ADDRESS_TITLE)
        clickText(device, SAVE_BUTTON)
        waitText(device, REQUIRED_TEXT)
        assertNotNull(
            "address form closed after an empty submit",
            device.findObject(By.text(ADD_ADDRESS_TITLE)),
        )
        clickText(device, CANCEL_BUTTON)
        assertNull(
            "address form must close on Cancel",
            device.wait(Until.findObject(By.text(ADD_ADDRESS_TITLE)), SHORT_MS),
        )
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun modifierPicker_addExtraCheese_changesCartTotal() {
        seedSignedInSession()
        seedDefaultAddressAndEmptyCart()
        val device = launch()
        clickText(device, RESTAURANT_NAME)
        waitText(device, ITEM_NAME)
        // The Burger has modifier groups, so tapping it opens the picker
        // instead of adding it directly (RestaurantContent).
        clickText(device, ITEM_NAME)
        waitText(device, MODIFIER_GROUP)
        waitText(device, MODIFIER_NAME)
        // Before the pick the confirm button prices the plain Burger.
        waitText(device, ADD_PLAIN_LABEL)
        clickText(device, MODIFIER_NAME)
        // Effect: the confirm label reprices to Burger + Extra Cheese.
        waitText(device, ADD_WITH_MODIFIER_LABEL)
        clickText(device, ADD_WITH_MODIFIER_LABEL)
        clickText(device, CART_TAB)
        waitTextContains(device, CART_ITEM_TEXT)
        waitText(device, MODIFIER_NAME)
        // Line/subtotal $10.99, tax 9%, total $11.98 (CartScreen math).
        waitText(device, MODIFIER_LINE_TOTAL)
        waitText(device, MODIFIER_CART_TOTAL)
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun orderFeedbackDialog_seededDeliveredOrder_submitDismissesDialog() {
        seedSignedInSession()
        val device = launch()
        clickText(device, ORDERS_TAB)
        waitText(device, RATE_ORDER_BUTTON)
        clickText(device, RATE_ORDER_BUTTON)
        waitText(device, FEEDBACK_TITLE)
        waitText(device, FEEDBACK_FIELD_LABEL)
        val star = device.wait(Until.findObject(By.desc(STAR_DESC)), TIMEOUT_MS)
        assertNotNull("feedback star rating never appeared", star)
        star!!.click()
        Thread.sleep(300)
        clickText(device, SUBMIT_BUTTON)
        // The host only dismisses on a successful submit; the fake
        // answers 200 for /feedback, so the dialog must be gone and the
        // orders list must still be showing.
        assertNull(
            "feedback dialog must dismiss after a successful submit",
            device.wait(Until.findObject(By.text(FEEDBACK_TITLE)), SHORT_MS),
        )
        waitText(device, RESTAURANT_NAME)
        assertEquals(packageName(), device.currentPackageName)
    }

    // -- Launch / helpers (UiAutomator pattern copied from FullE2eTest) --

    private fun packageName(): String =
        InstrumentationRegistry.getInstrumentation().targetContext.packageName

    private fun launch(): UiDevice {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(GATE)), GATE_MS),
        )
        waitText(device, HOME_TAB)
        return device
    }

    private fun waitText(device: UiDevice, text: String): UiObject2 {
        val obj = device.wait(Until.findObject(By.text(text)), TIMEOUT_MS)
        assertNotNull("never appeared: $text", obj)
        return obj!!
    }

    private fun waitTextContains(device: UiDevice, snippet: String): UiObject2 {
        val obj = device.wait(Until.findObject(By.textContains(snippet)), TIMEOUT_MS)
        assertNotNull("never appeared (contains): $snippet", obj)
        return obj!!
    }

    private fun waitDesc(device: UiDevice, desc: String): UiObject2 {
        // The Add-address action sits below the account auth card; scroll
        // the account column until its content description appears.
        repeat(8) {
            device.wait(Until.findObject(By.desc(desc)), SHORT_MS)?.let { return it }
            device.swipe(500, 1200, 500, 400, 20)
            Thread.sleep(300)
        }
        throw AssertionError("never appeared (desc): $desc")
    }

    private fun clickText(device: UiDevice, text: String) {
        val obj = waitText(device, text)
        val clickable = device.wait(
            Until.findObject(By.clickable(true).hasDescendant(By.text(text))),
            SHORT_MS,
        )
        if (clickable != null) {
            clickable.click()
        } else {
            val bounds = obj.visibleBounds
            device.click(bounds.centerX(), bounds.centerY())
        }
        Thread.sleep(600)
    }

    private fun grantAll(uiAutomation: UiAutomation, pm: PackageManager, pkg: String) {
        val info = try {
            pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        } catch (e: PackageManager.NameNotFoundException) {
            throw AssertionError("package $pkg not installed", e)
        }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $pkg $permission").close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
        for (command in SPECIAL) {
            try {
                uiAutomation.executeShellCommand(command.format(pkg)).close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val SHORT_MS = 3_000L
        const val GATE_MS = 5_000L
        const val GATE = "Grant Required Permissions"
        const val HOME_TAB = "Home"
        const val CART_TAB = "Cart"
        const val DEALS_TAB = "Deals"
        const val ORDERS_TAB = "Orders"
        const val ACCOUNT_TAB = "Account"
        const val RESTAURANT_NAME = "Burger Barn"
        const val ITEM_NAME = "Burger"
        const val CART_ITEM_TEXT = "1x Burger"
        const val DEAL_TITLE = "Seeded Five Dollar Deal"
        const val DEAL_SAVINGS = "$5.00 off"
        const val DELIVERED_STATUS = "Delivered"
        const val ORDER_TOTAL = "$10.89"
        const val RATE_ORDER_BUTTON = "Rate order"
        const val FEEDBACK_TITLE = "Rate your order"
        const val FEEDBACK_FIELD_LABEL = "Feedback (optional)"
        const val STAR_DESC = "5 out of 5 stars"
        const val SUBMIT_BUTTON = "Submit"
        const val MODIFIER_GROUP = "Extras"
        const val MODIFIER_NAME = "Extra Cheese"
        const val ADD_PLAIN_LABEL = "Add $9.99"
        const val ADD_WITH_MODIFIER_LABEL = "Add $10.99"
        const val MODIFIER_LINE_TOTAL = "$10.99"
        const val MODIFIER_CART_TOTAL = "$11.98"
        const val ADD_ADDRESS_DESC = "Add address"
        const val ADD_ADDRESS_TITLE = "Add Address"
        const val SAVE_BUTTON = "Save"
        const val CANCEL_BUTTON = "Cancel"
        const val REQUIRED_TEXT = "Required"
        val SPECIAL = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
