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
import com.vayunmathur.fooddelivery.data.CartStore
import com.vayunmathur.fooddelivery.data.SavedAddress
import com.vayunmathur.fooddelivery.network.BitesCore
import com.vayunmathur.fooddelivery.platform.AppInit
import com.vayunmathur.library.network.SimpleResponse
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive effect e2e for fooddelivery.
 *
 * Seam finding (critical): `network/BitesCore.kt` declares
 * `internal var transport` — "every HTTP call goes through this
 * transport; tests install a fake". It IS reachable from androidTest
 * (the existing FoodDeliveryDeviceTest installs it the same way), so
 * the full browse -> restaurant -> add -> cart -> checkout flow runs
 * deterministically against a seeded Burger Barn / Burger catalog.
 *
 * Flows:
 * 1. Address-form validation (Account -> Add address -> empty Save
 *    surfaces "Required"), then the seeded full flow: home lists the
 *    seeded restaurant (a fixed default address is saved first, which
 *    HomeScreen requires), opening it lists the seeded item, adding
 *    it puts "1x Burger" and the $9.99 / $10.89 totals in Cart, and
 *    Checkout opens with its Place Order surface.
 * 2. Empty states with stores cleared in-process first: Home reports
 *    "Set your address" and Cart reports "Your cart is empty".
 *
 * UiDevice polling, not compose-test (see FullE2eTest). Transport is
 * restored after each test.
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveEffectE2eTest {

    private val realTransport = BitesCore.transport

    @After
    fun restoreTransport() {
        BitesCore.transport = realTransport
    }

    private fun installFakeTransport() {
        BitesCore.transport = { url, _, _, _ ->
            when {
                url.contains("/merchants/all/stores") -> SimpleResponse(
                    200, "",
                    """{"data":{"merchants":[{"id":1,"name":"Burger Barn","latitude":37.5,"longitude":-122.3,"averageRating":4.5}]}}""",
                    emptyMap(), url,
                )
                url.contains("/merchants/1") -> SimpleResponse(
                    200, "",
                    """{"data":{"id":1,"name":"Burger Barn","categories":[{"id":1,"name":"Mains","itemIds":[10]}],"items":[{"id":10,"name":"Burger","description":"Tasty","price":999}]}}""",
                    emptyMap(), url,
                )
                else -> SimpleResponse(404, "", "{}", emptyMap(), url)
            }
        }
    }

    @Test
    fun seededFlow_browseAddCartCheckout_andAddressValidation() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        installFakeTransport()
        AppInit.start(context)
        // Fixed default address: HomeScreen only lists merchants when
        // one exists, and checkout pre-selects it.
        runBlocking {
            AddressStore.save(
                context,
                SavedAddress(
                    id = "e2e-home", label = "Home",
                    addressStreet = "1 Main Street", addressCity = "Springfield",
                    addressState = "IL", addressZip = "62701",
                    latitude = 37.5, longitude = -122.3, isDefault = true,
                ),
            )
        }
        val device = launch()

        // Address-form validation: Account -> Add address -> Save with
        // empty required fields surfaces the Required markers and the
        // form stays open.
        clickText(device, ACCOUNT_TAB)
        val addAddress = device.wait(Until.findObject(By.desc(ADD_ADDRESS_DESC)), TIMEOUT_MS)
        assertNotNull("Add address action never appeared", addAddress)
        addAddress!!.click()
        waitText(device, ADD_ADDRESS_TITLE)
        clickText(device, SAVE_BUTTON)
        waitText(device, REQUIRED_TEXT)
        assertNotNull(
            "address form closed after an empty submit",
            device.findObject(By.text(ADD_ADDRESS_TITLE)),
        )
        clickText(device, CANCEL_BUTTON)

        // Seeded browse: home lists the fake restaurant.
        clickText(device, HOME_TAB)
        clickText(device, RESTAURANT_NAME)
        // Restaurant effect: the seeded menu item renders, then add it.
        waitText(device, ITEM_NAME)
        val add = device.wait(Until.findObject(By.desc(ADD_ITEM_DESC)), TIMEOUT_MS)
        assertNotNull("add-to-cart action never appeared", add)
        add!!.click()
        Thread.sleep(600)

        // Cart effect: item name and totals changed from empty.
        clickText(device, CART_TAB)
        waitTextContains(device, CART_ITEM_TEXT)
        waitText(device, ITEM_PRICE)
        waitText(device, CART_TOTAL)

        // Checkout effect: the checkout surface with Place Order.
        clickText(device, CHECKOUT_BUTTON)
        waitText(device, CHECKOUT_TITLE)
        waitTextContains(device, PLACE_ORDER)
        assertEquals(context.packageName, device.currentPackageName)
    }

    @Test
    fun clearedStores_showHomeAndCartEmptyStates() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        installFakeTransport()
        AppInit.start(context)
        // Deterministic starting point regardless of test order: no
        // saved addresses and an empty persisted cart.
        runBlocking {
            AddressStore.getAll(context).forEach { AddressStore.delete(context, it.id) }
            CartStore.save(context, emptyList())
        }
        val device = launch()
        // Home effect with no address: the set-your-address state.
        waitText(device, SET_ADDRESS_TITLE)
        // Cart effect: the empty-cart state.
        clickText(device, CART_TAB)
        waitText(device, CART_EMPTY_TITLE)
        assertEquals(context.packageName, device.currentPackageName)
    }

    // -- Helpers (UiAutomator pattern copied from FullE2eTest) --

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
        const val ACCOUNT_TAB = "Account"
        const val RESTAURANT_NAME = "Burger Barn"
        const val ITEM_NAME = "Burger"
        const val ADD_ITEM_DESC = "Add Burger to cart"
        const val CART_ITEM_TEXT = "1x Burger"
        const val ITEM_PRICE = "$9.99"
        // CartScreen total: $9.99 subtotal * 1.09 estimated tax.
        const val CART_TOTAL = "$10.89"
        const val CHECKOUT_BUTTON = "Checkout"
        const val CHECKOUT_TITLE = "Checkout"
        const val PLACE_ORDER = "Place Order"
        const val ADD_ADDRESS_DESC = "Add address"
        const val ADD_ADDRESS_TITLE = "Add Address"
        const val SAVE_BUTTON = "Save"
        const val CANCEL_BUTTON = "Cancel"
        const val REQUIRED_TEXT = "Required"
        const val SET_ADDRESS_TITLE = "Set your address"
        const val CART_EMPTY_TITLE = "Your cart is empty"
        val SPECIAL = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
