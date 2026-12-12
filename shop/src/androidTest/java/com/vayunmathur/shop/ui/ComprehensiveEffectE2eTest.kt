package com.vayunmathur.shop.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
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
 * Comprehensive effect e2e for shop.
 *
 * Seam finding: the app has one HTTP seam reachable from androidTest —
 * `ShopHttpBackend.request` (an `internal var`, stubbed the same way in
 * `src/test/.../ShopBackendMoreTest`). Installing it before launch
 * makes every backend call deterministic with no network. The seeded
 * search response below carries one fixed product; the test asserts
 * its row actually renders after a real UI search.
 *
 * Second journey: profile validation. On the first-run gate an
 * incomplete profile surfaces the form's own validation text; on an
 * already-saved profile the Profile tab form does the same when its
 * email is cleared.
 *
 * UiDevice polling, not compose-test (see FullE2eTest). The fake is
 * restored in [restoreTransport] so later tests see production wiring.
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveEffectE2eTest {

    private val realRequest = ShopHttpBackend.request

    @After
    fun restoreTransport() {
        ShopHttpBackend.request = realRequest
    }

    private fun installSeededSearch() {
        ShopHttpBackend.request = { _, url, _ ->
            if (url.contains("/search")) {
                BackendRawResponse(200, SEEDED_SEARCH_JSON, emptyMap(), null)
            } else {
                BackendRawResponse(404, "{}", emptyMap(), null)
            }
        }
    }

    @Test
    fun seededSearch_search_rendersSeededProductRow() {
        installSeededSearch()
        val device = launch()
        reachSearch(device)
        // Real search through the scaffold search field.
        val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), TIMEOUT_MS)
        assertNotNull("search field never appeared", fields)
        assertTrue("search field missing", fields!!.isNotEmpty())
        fields[0].click()
        fields[0].setText(SEARCH_TERM)
        device.pressEnter()
        // Effect: the seeded product row renders (title from the fake).
        waitText(device, SEEDED_PRODUCT_TITLE)
        assertEquals(device.currentPackageName, packageOf(device))
    }

    @Test
    fun profileForm_incomplete_showsValidationError() {
        val device = launch()
        if (device.findObject(By.text(PROFILE_SETUP_HEADING)) != null) {
            // First-run gate: type only a first name; the form's live
            // validation must surface its missing-fields error and the
            // gate must stay (search does not open).
            val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), TIMEOUT_MS)
            assertNotNull("profile fields never appeared", fields)
            assertTrue("profile fields missing", fields!!.isNotEmpty())
            fields[0].click()
            fields[0].setText(FIRST_NAME_ONLY)
            waitAny(device, VALIDATION_MISSING, VALIDATION_EMAIL)
            assertNotNull(
                "profile gate dismissed with an incomplete profile",
                device.findObject(By.text(PROFILE_SETUP_HEADING)),
            )
        } else {
            // Profile already saved by an earlier journey: open the
            // Profile tab and clear the email; validation must show.
            waitText(device, SEARCH_TAB)
            clickText(device, PROFILE_TAB)
            val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), TIMEOUT_MS)
            assertNotNull("profile tab fields never appeared", fields)
            // Email is the third required field (first, last, email).
            assertTrue("profile tab fields missing", fields!!.size > 2)
            fields[2].click()
            fields[2].setText("")
            waitAny(device, VALIDATION_MISSING, VALIDATION_EMAIL, VALIDATION_PHONE)
        }
        assertEquals(device.currentPackageName, packageOf(device))
    }

    // -- Helpers (UiAutomator pattern copied from FullE2eTest) --

    private fun packageOf(device: UiDevice): String =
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
        return device
    }

    /** From either first-run state, end up on the Search tab. */
    private fun reachSearch(device: UiDevice) {
        if (device.wait(Until.findObject(By.text(PROFILE_SETUP_HEADING)), SHORT_MS) != null) {
            // Complete the required profile with fixed values (the
            // CoreJourneyTest flow), then Continue unlocks Search.
            fillField(device, 0, "Effect")
            fillField(device, 1, "Tester")
            fillField(device, 2, "effect@example.com")
            fillField(device, 3, "+15551234567")
            repeat(8) {
                if (device.findObject(By.text(CONTINUE_BUTTON)) != null) return@repeat
                device.swipe(500, 1200, 500, 400, 20)
                Thread.sleep(300)
            }
            clickText(device, CONTINUE_BUTTON)
        }
        waitText(device, SEARCH_TAB)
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
        const val PROFILE_SETUP_HEADING = "Add your details to start shopping."
        const val SEARCH_TAB = "Search"
        const val PROFILE_TAB = "Profile"
        const val CONTINUE_BUTTON = "Continue"
        const val SEARCH_TERM = "Trail Shoe"
        const val SEEDED_PRODUCT_TITLE = "Seeded Trail Shoe"
        const val FIRST_NAME_ONLY = "Effect"
        const val VALIDATION_MISSING = "Enter name, email, and phone."
        const val VALIDATION_EMAIL = "Enter a valid email address."
        const val VALIDATION_PHONE = "Use international format"
        val SPECIAL = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
        // Fixed seeded catalog response for the /search endpoint
        // (ShopSearchResponse shape from ShopDtos.kt).
        const val SEEDED_SEARCH_JSON = """{"products":[{"id":"gid://shopify/Product/71","title":"Seeded Trail Shoe","description":"Seeded for e2e","descriptionHtml":"","priceRange":{"amount":5000,"currency":"USD"},"priceRangeMax":null,"url":"https://shop.example.com/p/71","platformId":"shopify","shopDomain":"shop.example.com","images":[],"variants":[{"id":"v71","title":"Default","price":{"amount":5000,"currency":"USD"},"available":true,"optionValues":[],"storeName":"Trail Store","shopDomain":"shop.example.com","selectedOptions":[]}],"checkoutEligible":true,"storeName":"Trail Store"}]}"""
    }
}
