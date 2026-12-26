package com.vayunmathur.shop.ui

import android.app.UiAutomation
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.shop.data.CartLine
import com.vayunmathur.shop.data.OrderStore
import com.vayunmathur.shop.data.PlacedOrder
import com.vayunmathur.shop.data.ProfileRepository
import com.vayunmathur.shop.data.ShopCartStore
import com.vayunmathur.shop.data.ShopPrefs
import com.vayunmathur.shop.data.ShopProfile
import com.vayunmathur.shop.network.BackendRawResponse
import com.vayunmathur.shop.network.ShopHttpBackend
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.IOException

/**
 * Shared offline-reliable UiAutomator harness for `:shop` E2E tests on headless `Medium_Phone`.
 *
 * Uses UiDevice polling instead of compose-test (Compose's Espresso idle-sync reflects on hidden
 * InputManager APIs removed in current Android releases). Every backend hook installed here hard-fails
 * any `/checkout-sessions` request so no E2E test can ever hit live checkout or payment endpoints.
 */
internal object ShopE2eHarness {
    const val TIMEOUT_MS = 20_000L
    const val SHORT_MS = 3_000L
    const val GATE_MS = 3_000L

    private val originalRequest = ShopHttpBackend.request
    private val specialAccessCommands =
        arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )

    fun context(): Context = InstrumentationRegistry.getInstrumentation().targetContext

    fun packageName(): String = context().packageName

    fun device(): UiDevice = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    /**
     * Installs a deterministic offline backend stub. Any attempt to reach `/checkout-sessions`
     * fails immediately with [AssertionError].
     */
    fun installBackend(
        handler: suspend (method: String, url: String, body: String?) -> BackendRawResponse = ::defaultBackendResponse,
    ) {
        ShopHttpBackend.request = { method, url, body ->
            if (url.contains("/checkout-sessions")) {
                throw AssertionError("Forbidden checkout/payment endpoint called in E2E test: $method $url")
            }
            handler(method, url, body)
        }
    }

    fun defaultBackendResponse(
        method: String,
        url: String,
        body: String?,
    ): BackendRawResponse =
        when {
            url.contains("/search") -> okJson(ShopE2eFixtures.SEEDED_SEARCH_JSON)
            url.contains("/product") -> okJson(ShopE2eFixtures.SEEDED_PRODUCT_JSON)
            url.contains("/orders/status") -> okJson(ShopE2eFixtures.EMPTY_ORDER_STATUS_JSON)
            else -> BackendRawResponse(404, "{}", emptyMap(), null)
        }

    fun okJson(json: String): BackendRawResponse = BackendRawResponse(200, json, emptyMap(), null)

    fun restoreBackend() {
        ShopHttpBackend.request = originalRequest
    }

    /**
     * Deterministically resets all persistent app stores (encrypted profile DB, cart prefs,
     * orders prefs, in-flight checkout intent, link defaults) before launching the activity.
     */
    fun resetState(
        device: UiDevice = device(),
        profile: ShopProfile? = null,
        cart: List<CartLine> = emptyList(),
        orders: List<PlacedOrder> = emptyList(),
        dismissLinkPrompt: Boolean = true,
    ) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ctx = instrumentation.targetContext
        val pkg = ctx.packageName
        grantAll(instrumentation.uiAutomation, ctx.packageManager, pkg)

        // Leave foreground before mutating stores so a previous activity window cannot satisfy waits.
        if (device.currentPackageName == pkg) {
            device.pressHome()
            device.wait(Until.gone(By.pkg(pkg)), SHORT_MS)
        }

        ShopPrefs
            .checkoutIntent(ctx)
            .edit()
            .clear()
            .commit()
        ShopPrefs
            .linkDefaults(ctx)
            .edit()
            .putBoolean("dismissed", dismissLinkPrompt)
            .commit()

        runBlocking {
            val repo = ProfileRepository.get(ctx)
            if (profile == null) repo.clear() else repo.save(profile)
            ShopCartStore.saveAndAwait(ctx, cart)
            OrderStore.update(ctx) { orders }
        }
    }

    /** Synchronizes behind [ShopCartStore]'s single-threaded IO writer before cold-relaunching. */
    fun awaitCartPersisted(expectedSize: Int) {
        val ctx = context()
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            val stored = runBlocking { ShopCartStore.getAll(ctx) }
            if (stored.size == expectedSize) return
            Thread.sleep(150)
        }
        val actual = runBlocking { ShopCartStore.getAll(ctx) }
        assertEquals("persisted cart size mismatch", expectedSize, actual.size)
    }

    fun launch(
        device: UiDevice = device(),
        verifyGateWindow: Boolean = false,
    ): UiDevice {
        val ctx = context()
        val pkg = ctx.packageName
        val intent = ctx.packageManager.getLaunchIntentForPackage(pkg)
        assertNotNull("no launcher intent for $pkg", intent)
        return launchIntent(device, intent!!, verifyGateWindow)
    }

    fun launchViewUrl(
        url: String,
        device: UiDevice = device(),
    ): UiDevice {
        val intent =
            Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .setComponent(ComponentName(packageName(), ShopE2eFixtures.MAIN_ACTIVITY))
        return launchIntent(device, intent)
    }

    fun launchAction(
        action: String,
        device: UiDevice = device(),
    ): UiDevice {
        val intent =
            Intent(action)
                .setComponent(ComponentName(packageName(), ShopE2eFixtures.MAIN_ACTIVITY))
        return launchIntent(device, intent)
    }

    fun launchIntent(
        device: UiDevice,
        intent: Intent,
        verifyGateWindow: Boolean = false,
    ): UiDevice {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ctx = instrumentation.targetContext
        val pkg = ctx.packageName
        grantAll(instrumentation.uiAutomation, ctx.packageManager, pkg)
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        assertTrue(
            "app package $pkg never entered foreground",
            device.wait(Until.hasObject(By.pkg(pkg)), TIMEOUT_MS),
        )
        if (verifyGateWindow) {
            assertNull(
                "permission gate is showing; grants did not clear it",
                device.wait(Until.findObject(By.text(ShopE2eFixtures.PERMISSION_GATE_TITLE)), GATE_MS),
            )
        } else {
            assertNull(
                "permission gate is showing; grants did not clear it",
                device.findObject(By.text(ShopE2eFixtures.PERMISSION_GATE_TITLE)),
            )
        }
        return device
    }

    fun relaunch(device: UiDevice): UiDevice {
        val pkg = packageName()
        device.pressHome()
        device.wait(Until.gone(By.pkg(pkg)), SHORT_MS)
        return launch(device)
    }

    private fun clearAccessibilityCache() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            InstrumentationRegistry.getInstrumentation().uiAutomation.clearCache()
        }
    }

    fun waitText(
        device: UiDevice,
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            clearAccessibilityCache()
            device.findObject(By.text(text))?.let { return it }
            Thread.sleep(200)
        }
        val obj = device.wait(Until.findObject(By.text(text)), 500)
        assertNotNull("never appeared: $text", obj)
        return obj!!
    }

    fun waitTextContains(
        device: UiDevice,
        substring: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            clearAccessibilityCache()
            device.findObject(By.textContains(substring))?.let { return it }
            Thread.sleep(200)
        }
        val obj = device.wait(Until.findObject(By.textContains(substring)), 500)
        assertNotNull("never appeared containing: $substring", obj)
        return obj!!
    }

    fun waitDesc(
        device: UiDevice,
        desc: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            clearAccessibilityCache()
            device.findObject(By.desc(desc))?.let { return it }
            Thread.sleep(200)
        }
        val obj = device.wait(Until.findObject(By.desc(desc)), 500)
        assertNotNull("contentDescription never appeared: $desc", obj)
        return obj!!
    }

    fun waitGoneText(
        device: UiDevice,
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            clearAccessibilityCache()
            if (device.findObject(By.text(text)) == null) return
            Thread.sleep(200)
        }
        throw AssertionError("still visible: $text")
    }

    fun waitGoneDesc(
        device: UiDevice,
        desc: String,
        timeoutMs: Long = TIMEOUT_MS,
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            clearAccessibilityCache()
            if (device.findObject(By.desc(desc)) == null) return
            Thread.sleep(200)
        }
        throw AssertionError("contentDescription still visible: $desc")
    }

    /** Swipes upward in the upper half of the display, staying well above any open IME. */
    fun swipeUpInSafeZone(device: UiDevice) {
        val cx = device.displayWidth / 2
        val startY = (device.displayHeight * 0.48f).toInt()
        val endY = (device.displayHeight * 0.18f).toInt()
        device.swipe(cx, startY, cx, endY, 20)
        Thread.sleep(300)
    }

    /** Swipes downward in the upper half of the display, staying well above any open IME. */
    fun swipeDownInSafeZone(device: UiDevice) {
        val cx = device.displayWidth / 2
        val startY = (device.displayHeight * 0.20f).toInt()
        val endY = (device.displayHeight * 0.48f).toInt()
        device.swipe(cx, startY, cx, endY, 20)
        Thread.sleep(300)
    }

    fun scrollDownToText(
        device: UiDevice,
        text: String,
        maxSwipes: Int = 10,
    ): UiObject2 {
        repeat(maxSwipes) {
            device.findObject(By.text(text))?.let { return it }
            swipeUpInSafeZone(device)
        }
        return waitText(device, text)
    }

    fun scrollDownToTextContains(
        device: UiDevice,
        substring: String,
        maxSwipes: Int = 10,
    ): UiObject2 {
        repeat(maxSwipes) {
            device.findObject(By.textContains(substring))?.let { return it }
            swipeUpInSafeZone(device)
        }
        return waitTextContains(device, substring)
    }

    fun scrollUpToText(
        device: UiDevice,
        text: String,
        maxSwipes: Int = 10,
    ): UiObject2 {
        repeat(maxSwipes) {
            device.findObject(By.text(text))?.let { return it }
            swipeDownInSafeZone(device)
        }
        return waitText(device, text)
    }

    fun scrollUpToTop(
        device: UiDevice,
        swipes: Int = 6,
    ) {
        repeat(swipes) { swipeDownInSafeZone(device) }
    }

    fun clickText(
        device: UiDevice,
        text: String,
    ) {
        val obj = waitText(device, text)
        val clickable = device.findObject(By.clickable(true).hasDescendant(By.text(text)))
        if (clickable != null) {
            clickable.click()
        } else {
            val b = obj.visibleBounds
            device.click(b.centerX(), b.centerY())
        }
        Thread.sleep(400)
    }

    /** Clicks the bottom navigation bar tab (disambiguates from identical top-bar titles). */
    fun clickTab(
        device: UiDevice,
        tabLabel: String,
    ) {
        waitText(device, tabLabel)
        val clickableMatches = device.findObjects(By.clickable(true).hasDescendant(By.text(tabLabel)))
        val bottomClickable = clickableMatches.maxByOrNull { it.visibleBounds.centerY() }
        if (bottomClickable != null) {
            bottomClickable.click()
        } else {
            val textMatches = device.findObjects(By.text(tabLabel))
            val target = textMatches.maxByOrNull { it.visibleBounds.centerY() }
            assertNotNull("tab not found: $tabLabel", target)
            val b = target!!.visibleBounds
            device.click(b.centerX(), b.centerY())
        }
        Thread.sleep(400)
    }

    fun clickDesc(
        device: UiDevice,
        desc: String,
    ) {
        val obj = waitDesc(device, desc)
        if (obj.isClickable) {
            obj.click()
        } else {
            val b = obj.visibleBounds
            device.click(b.centerX(), b.centerY())
        }
        Thread.sleep(400)
    }

    fun clickEnabledText(
        device: UiDevice,
        text: String,
    ) {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            clearAccessibilityCache()
            val button =
                device.findObject(By.clickable(true).enabled(true).hasDescendant(By.text(text)))
                    ?: device.findObject(By.text(text))?.takeIf { it.isEnabled }
            if (button != null) {
                val b = button.visibleBounds
                device.click(b.centerX(), b.centerY())
                Thread.sleep(400)
                return
            }
            Thread.sleep(200)
        }
        throw AssertionError("never enabled: $text")
    }

    fun assertButtonDisabled(
        device: UiDevice,
        text: String,
    ) {
        val obj = scrollDownToText(device, text)
        clearAccessibilityCache()
        val clickable = device.findObject(By.clickable(true).hasDescendant(By.text(text))) ?: obj
        assertFalse("expected '$text' button to be disabled", clickable.isEnabled)
    }

    fun waitButtonDisabled(
        device: UiDevice,
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            clearAccessibilityCache()
            val obj =
                device.findObject(By.clickable(true).hasDescendant(By.text(text)))
                    ?: device.findObject(By.text(text))
            if (obj != null && !obj.isEnabled) return
            Thread.sleep(200)
        }
        throw AssertionError("button never became disabled: $text")
    }

    fun findFieldByLabel(
        device: UiDevice,
        label: String,
    ): UiObject2? =
        device.findObject(By.clazz(ShopE2eFixtures.EDIT_TEXT_CLASS).hint(label))
            ?: device.findObject(By.clazz(ShopE2eFixtures.EDIT_TEXT_CLASS).hasDescendant(By.text(label)))
            ?: device.findObject(By.clazz(ShopE2eFixtures.EDIT_TEXT_CLASS).text(label))

    fun fillProfileField(
        device: UiDevice,
        index: Int,
        label: String,
        value: String,
        currentValue: String? = null,
    ) {
        val field =
            findFieldByLabel(device, label)
                ?: currentValue?.let { device.findObject(By.clazz(ShopE2eFixtures.EDIT_TEXT_CLASS).text(it)) }
                ?: run {
                    val fields =
                        device.wait(Until.findObjects(By.clazz(ShopE2eFixtures.EDIT_TEXT_CLASS)), TIMEOUT_MS)
                    assertNotNull("edit fields never appeared", fields)
                    assertTrue("missing field $index ($label)", fields!!.size > index)
                    fields[index]
                }
        field.click()
        field.setText(value)
        Thread.sleep(150)
    }

    /**
     * Locates an address field inside the "Delivery address" section by label, falling back to
     * its deterministic position below the "Delivery address" heading (or above the Save button).
     */
    fun fillAddressField(
        device: UiDevice,
        addressIndex: Int,
        label: String,
        value: String,
    ) {
        // First try locating directly by accessibility label while scrolling down safely.
        repeat(6) {
            findFieldByLabel(device, label)?.let { field ->
                field.click()
                field.setText(value)
                Thread.sleep(150)
                return
            }
            if (device.findObject(By.text(ShopE2eFixtures.BUTTON_SAVE)) != null) return@repeat
            swipeUpInSafeZone(device)
        }
        // Fallback: position relative to the "Delivery address" heading or bottom Save button.
        val fields = device.findObjects(By.clazz(ShopE2eFixtures.EDIT_TEXT_CLASS)).sortedBy { it.visibleBounds.top }
        val heading = device.findObject(By.text(ShopE2eFixtures.DELIVERY_ADDRESS_HEADING))
        val belowHeading =
            heading?.let { h -> fields.filter { it.visibleBounds.top >= h.visibleBounds.bottom - 10 } }.orEmpty()
        val target =
            if (belowHeading.size > addressIndex) {
                belowHeading[addressIndex]
            } else {
                // Scrolled to bottom (Save visible): the 6 address fields end right above Save (index 5 = last).
                val offsetFromEnd = 5 - addressIndex
                fields.getOrNull(fields.lastIndex - offsetFromEnd)
            }
        assertNotNull("address field not found: $label (index $addressIndex)", target)
        target!!.click()
        target.setText(value)
        Thread.sleep(150)
    }

    fun completeProfileSetup(
        device: UiDevice,
        firstName: String = ShopE2eFixtures.VALID_PROFILE.firstName,
        lastName: String = ShopE2eFixtures.VALID_PROFILE.lastName,
        email: String = ShopE2eFixtures.VALID_PROFILE.email,
        phone: String = ShopE2eFixtures.VALID_PROFILE.phone,
    ) {
        waitText(device, ShopE2eFixtures.PROFILE_SETUP_HEADING)
        fillProfileField(device, 0, ShopE2eFixtures.FIELD_FIRST_NAME, firstName)
        fillProfileField(device, 1, ShopE2eFixtures.FIELD_LAST_NAME, lastName)
        fillProfileField(device, 2, ShopE2eFixtures.FIELD_EMAIL, email)
        fillProfileField(device, 3, ShopE2eFixtures.FIELD_PHONE, phone)
        scrollDownToText(device, ShopE2eFixtures.BUTTON_CONTINUE)
        clickEnabledText(device, ShopE2eFixtures.BUTTON_CONTINUE)
    }

    fun submitSearch(
        device: UiDevice,
        query: String,
    ) {
        val fields = device.wait(Until.findObjects(By.clazz(ShopE2eFixtures.EDIT_TEXT_CLASS)), TIMEOUT_MS)
        assertNotNull("search field never appeared", fields)
        assertTrue("search field missing", fields!!.isNotEmpty())
        val searchField = fields[0]
        searchField.click()
        searchField.setText(query)
        Thread.sleep(250)
        device.pressEnter()
    }

    fun assertForeground(device: UiDevice) {
        assertEquals(packageName(), device.currentPackageName)
    }

    private fun grantAll(
        uiAutomation: UiAutomation,
        pm: PackageManager,
        pkg: String,
    ) {
        val info =
            try {
                pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $pkg not installed", e)
            }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $pkg $permission").close()
            } catch (_: SecurityException) {
            } catch (_: IOException) {
            }
        }
        for (command in specialAccessCommands) {
            try {
                uiAutomation.executeShellCommand(command.format(pkg)).close()
            } catch (_: SecurityException) {
            } catch (_: IOException) {
            }
        }
    }
}
