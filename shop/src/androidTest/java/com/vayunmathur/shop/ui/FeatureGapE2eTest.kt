package com.vayunmathur.shop.ui

import android.app.UiAutomation
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.shop.network.BackendRawResponse
import com.vayunmathur.shop.network.ShopHttpBackend
import java.io.IOException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap e2e for shop: product detail, cart quantity, orders,
 * profile-edit validation, and the merchant deep link.
 *
 * Seam (same as ComprehensiveEffectE2eTest): `ShopHttpBackend.request`
 * is an `internal var` reachable from this module's androidTest. The
 * fake answers /search and /product with one fixed product and 404s
 * everything else, so no live merchant, checkout, or payment exists.
 *
 * Merchant deep link: the source manifest declares only `shop://cart`;
 * merchant https intent-filters are generated into the merged manifest
 * per release by scripts/shop/generate_merchant_links.py, so an
 * implicit VIEW could land in a browser on a dev build. This test
 * therefore delivers the product URL to MainActivity explicitly, which
 * exercises the same `ShopLaunchIntent` -> `MerchantLinks` ->
 * `getProductByHandle` path deterministically, and says so in its name.
 *
 * UiDevice polling, not compose-test (see FullE2eTest for why).
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {

    private val realRequest = ShopHttpBackend.request

    @After
    fun restoreTransport() {
        ShopHttpBackend.request = realRequest
    }

    private fun installSeededBackend() {
        ShopHttpBackend.request = { _, url, _ ->
            when {
                url.contains("/search") -> BackendRawResponse(200, SEEDED_SEARCH_JSON, emptyMap(), null)
                url.contains("/product") -> BackendRawResponse(200, SEEDED_PRODUCT_JSON, emptyMap(), null)
                else -> BackendRawResponse(404, "{}", emptyMap(), null)
            }
        }
    }

    @Test
    fun productDetail_seededBackend_showsSeededProduct() {
        installSeededBackend()
        val device = launch()
        reachSearch(device)
        searchForSeededProduct(device)
        clickText(device, SEEDED_PRODUCT_TITLE)
        // Detail effect: store, price, description and purchase actions
        // for the exact seeded variant, after the live refresh verifies
        // it against the fake /product response.
        waitText(device, SEEDED_PRODUCT_TITLE)
        waitText(device, STORE_NAME)
        waitText(device, PRICE_LABEL)
        waitText(device, SEEDED_PRICE)
        waitText(device, ADD_TO_CART_BUTTON)
        // Description sits below the buy box in the detail list; scroll
        // it into composition before asserting it.
        repeat(4) {
            if (device.findObject(By.text(SEEDED_DESCRIPTION)) != null) return@repeat
            device.swipe(500, 1200, 500, 400, 20)
            Thread.sleep(300)
        }
        waitText(device, SEEDED_DESCRIPTION)
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun cartQuantityChange_productDetailIncrease_reflectedInCart() {
        installSeededBackend()
        val device = launch()
        reachSearch(device)
        searchForSeededProduct(device)
        clickText(device, SEEDED_PRODUCT_TITLE)
        waitText(device, ADD_TO_CART_BUTTON)
        // Quantity lives on the product page (the cart itself only
        // removes lines; verified in CartContent). Raise it to 2.
        val increase = device.wait(Until.findObject(By.desc(INCREASE_QUANTITY_DESC)), TIMEOUT_MS)
        assertNotNull("increase-quantity control never appeared", increase)
        increase!!.click()
        Thread.sleep(300)
        val quantity = device.wait(Until.findObject(By.desc(QUANTITY_TWO_DESC)), TIMEOUT_MS)
        assertNotNull("quantity never became 2", quantity)
        clickEnabledText(device, ADD_TO_CART_BUTTON)
        device.pressBack()
        clickText(device, CART_TAB)
        // Cart effect: the seeded line at quantity 2 and its subtotal.
        waitText(device, SEEDED_PRODUCT_TITLE)
        waitText(device, CART_LINE_QUANTITY_TWO)
        waitText(device, CART_SUBTOTAL_TWO)
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun ordersScreen_noSeededOrders_showsHonestEmptyState() {
        // No androidTest seam can seed OrderStore (it is a prefs/Room
        // store inside the app process), and the fake backend has no
        // orders to track, so the honest state is the empty list.
        installSeededBackend()
        val device = launch()
        reachSearch(device)
        clickText(device, ORDERS_TAB)
        waitText(device, ORDERS_TITLE)
        waitText(device, NO_ORDERS_TEXT)
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun profileEdit_clearEmail_showsValidationError() {
        installSeededBackend()
        val device = launch()
        if (device.wait(Until.findObject(By.text(PROFILE_SETUP_HEADING)), SHORT_MS) != null) {
            // First-run gate: an incomplete profile must surface the
            // form's missing-fields error and the gate must stay.
            fillField(device, 0, FIRST_NAME_ONLY)
            waitAny(device, VALIDATION_MISSING, VALIDATION_EMAIL)
            assertNotNull(
                "profile gate dismissed with an incomplete profile",
                device.findObject(By.text(PROFILE_SETUP_HEADING)),
            )
        } else {
            // Saved profile: clearing the email (3rd field: first, last,
            // email) on the Profile tab must surface the email error.
            waitText(device, SEARCH_TAB)
            clickText(device, PROFILE_TAB)
            waitText(device, PROFILE_TITLE)
            val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), TIMEOUT_MS)
            assertNotNull("profile tab fields never appeared", fields)
            assertTrue("profile tab fields missing", fields!!.size > 2)
            fields[2].click()
            fields[2].setText(INVALID_EMAIL)
            waitAny(device, VALIDATION_EMAIL, VALIDATION_MISSING)
        }
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun merchantDeepLink_explicitComponentProductUrl_opensSeededProduct() {
        installSeededBackend()
        val device = launchMerchantLink()
        // While gated, Navigation leaves the link unconsumed; completing
        // the required profile lets the same request resolve. With a
        // saved profile it resolves immediately.
        if (device.wait(Until.findObject(By.text(PROFILE_SETUP_HEADING)), SHORT_MS) != null) {
            completeProfileGate(device)
        }
        // Link effect: /products/<handle> resolves via getProductByHandle
        // against the fake and opens the seeded product detail.
        waitText(device, SEEDED_PRODUCT_TITLE)
        waitText(device, SEEDED_PRICE)
        waitText(device, ADD_TO_CART_BUTTON)
        assertEquals(packageName(), device.currentPackageName)
    }

    // -- Journeys -----------------------------------------------------------

    private fun searchForSeededProduct(device: UiDevice) {
        val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), TIMEOUT_MS)
        assertNotNull("search field never appeared", fields)
        assertTrue("search field missing", fields!!.isNotEmpty())
        fields[0].click()
        fields[0].setText(SEARCH_TERM)
        device.pressEnter()
        waitText(device, SEEDED_PRODUCT_TITLE)
    }

    /** From either first-run state, end up on the Search tab. */
    private fun reachSearch(device: UiDevice) {
        if (device.wait(Until.findObject(By.text(PROFILE_SETUP_HEADING)), SHORT_MS) != null) {
            completeProfileGate(device)
        }
        waitText(device, SEARCH_TAB)
    }

    private fun completeProfileGate(device: UiDevice) {
        fillField(device, 0, PROFILE_FIRST_NAME)
        fillField(device, 1, PROFILE_LAST_NAME)
        fillField(device, 2, PROFILE_EMAIL)
        fillField(device, 3, PROFILE_PHONE)
        repeat(8) {
            if (device.findObject(By.text(CONTINUE_BUTTON)) != null) return@repeat
            device.swipe(500, 1200, 500, 400, 20)
            Thread.sleep(300)
        }
        clickText(device, CONTINUE_BUTTON)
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
        assertGateAbsent(device)
        return device
    }

    private fun launchMerchantLink(): UiDevice {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        // Explicit component: see the class doc for why an implicit
        // merchant VIEW is not deterministic on a dev build.
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(MERCHANT_PRODUCT_URL))
            .setComponent(ComponentName(packageName, MAIN_ACTIVITY))
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertGateAbsent(device)
        return device
    }

    private fun assertGateAbsent(device: UiDevice) {
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(GATE)), GATE_MS),
        )
    }

    private fun fillField(device: UiDevice, index: Int, value: String) {
        val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), TIMEOUT_MS)
        assertNotNull("edit fields never appeared", fields)
        assertTrue("missing field $index", fields!!.size > index)
        fields[index].click()
        fields[index].setText(value)
    }

    private fun waitText(device: UiDevice, text: String): UiObject2 {
        val obj = device.wait(Until.findObject(By.text(text)), TIMEOUT_MS)
        assertNotNull("never appeared: $text", obj)
        return obj!!
    }

    private fun waitAny(device: UiDevice, vararg texts: String): String {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            for (t in texts) {
                if (device.findObject(By.textContains(t)) != null) return t
            }
            Thread.sleep(250)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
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

    /** Clicks only once the button reports enabled (detail verified). */
    private fun clickEnabledText(device: UiDevice, text: String) {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            val obj = device.findObject(By.text(text))
            if (obj != null && obj.isEnabled) {
                val bounds = obj.visibleBounds
                device.click(bounds.centerX(), bounds.centerY())
                Thread.sleep(600)
                return
            }
            Thread.sleep(250)
        }
        throw AssertionError("never enabled: $text")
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
        const val TIMEOUT_MS = 25_000L
        const val SHORT_MS = 5_000L
        const val GATE_MS = 5_000L
        const val GATE = "Grant Required Permissions"
        const val EDIT_TEXT_CLASS = "android.widget.EditText"
        const val MAIN_ACTIVITY = "com.vayunmathur.shop.MainActivity"
        const val PROFILE_SETUP_HEADING = "Add your details to start shopping."
        const val SEARCH_TAB = "Search"
        const val CART_TAB = "Cart"
        const val ORDERS_TAB = "Orders"
        const val PROFILE_TAB = "Profile"
        const val ORDERS_TITLE = "Orders"
        const val PROFILE_TITLE = "Profile"
        const val CONTINUE_BUTTON = "Continue"
        const val SEARCH_TERM = "Trail Shoe"
        const val SEEDED_PRODUCT_TITLE = "Seeded Trail Shoe"
        const val SEEDED_DESCRIPTION = "Seeded for e2e"
        const val STORE_NAME = "Trail Store"
        const val PRICE_LABEL = "Price"
        const val SEEDED_PRICE = "$50.00"
        const val ADD_TO_CART_BUTTON = "Add to cart"
        const val INCREASE_QUANTITY_DESC = "Increase quantity"
        const val QUANTITY_TWO_DESC = "Quantity: 2"
        const val CART_LINE_QUANTITY_TWO = "$50.00 × 2"
        const val CART_SUBTOTAL_TWO = "$100.00"
        const val NO_ORDERS_TEXT = "No orders yet"
        const val FIRST_NAME_ONLY = "Feature"
        const val PROFILE_FIRST_NAME = "Feature"
        const val PROFILE_LAST_NAME = "Gap"
        const val PROFILE_EMAIL = "featuregap@example.com"
        const val PROFILE_PHONE = "+15551234567"
        const val INVALID_EMAIL = "not-an-email"
        const val VALIDATION_MISSING = "Enter name, email, and phone."
        const val VALIDATION_EMAIL = "Enter a valid email address."
        const val MERCHANT_PRODUCT_URL = "https://shop.example.com/products/seeded-trail-shoe"
        val SPECIAL = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
        // Fixed seeded catalog (ShopSearchResponse / ShopProductResponse
        // shapes from ShopDtos.kt; same fixture as the comprehensive test).
        const val SEEDED_SEARCH_JSON = """{"products":[{"id":"gid://shopify/Product/71","title":"Seeded Trail Shoe","description":"Seeded for e2e","descriptionHtml":"","priceRange":{"amount":5000,"currency":"USD"},"priceRangeMax":null,"url":"https://shop.example.com/products/seeded-trail-shoe","platformId":"shopify","shopDomain":"shop.example.com","images":[],"variants":[{"id":"v71","title":"Default","price":{"amount":5000,"currency":"USD"},"available":true,"optionValues":[],"storeName":"Trail Store","shopDomain":"shop.example.com","selectedOptions":[]}],"checkoutEligible":true,"storeName":"Trail Store"}]}"""
        const val SEEDED_PRODUCT_JSON = """{"product":{"id":"gid://shopify/Product/71","title":"Seeded Trail Shoe","description":"Seeded for e2e","descriptionHtml":"","priceRange":{"amount":5000,"currency":"USD"},"priceRangeMax":null,"url":"https://shop.example.com/products/seeded-trail-shoe","platformId":"shopify","shopDomain":"shop.example.com","images":[],"variants":[{"id":"v71","title":"Default","price":{"amount":5000,"currency":"USD"},"available":true,"optionValues":[],"storeName":"Trail Store","shopDomain":"shop.example.com","selectedOptions":[]}],"checkoutEligible":true,"storeName":"Trail Store"}}"""
    }
}
