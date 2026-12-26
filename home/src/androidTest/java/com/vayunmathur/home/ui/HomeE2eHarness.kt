package com.vayunmathur.home.ui

import android.app.Instrumentation
import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.home.data.HomePrefs
import com.vayunmathur.home.data.RememberedHub
import com.vayunmathur.home.domain.AutomationRule
import com.vayunmathur.home.domain.AutomationRunResult
import com.vayunmathur.home.domain.HomeNetwork
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import java.io.IOException

/**
 * Shared deterministic UiAutomator harness and [HomePrefs] fixture helpers for
 * `:home` instrumented E2E tests.
 *
 * Uses UiAutomator polling instead of Compose Espresso idle-sync because
 * Compose's Espresso hook reflects on hidden InputManager APIs removed in
 * current Android releases. All deadlines use monotonic [System.nanoTime].
 */
internal object HomeE2eHarness {
    const val CONTENT_TIMEOUT_MS = 15_000L
    const val SHORT_TIMEOUT_MS = 6_000L
    private const val POLL_MS = 200L
    private const val NANOS_PER_MS = 1_000_000L
    private const val MAX_SCROLLS = 8
    private const val SCROLL_STEPS = 12
    private const val SCROLL_SETTLE_MS = 350L
    private const val CLICK_SETTLE_MS = 300L
    const val EDIT_TEXT_CLASS = "android.widget.EditText"

    const val NO_HUB_TITLE = "No Matter hub found"
    const val BLOCKED_TITLE = "Local network access is off"
    const val CONNECT_BUTTON = "Connect"
    const val LAST_HUB_HEADING = "Last hub"
    const val SETUP_HUB = "Set up hub"
    const val SEARCH_AGAIN = "Search again"
    const val AUTOMATIONS = "Automations"
    const val DISCONNECT_BUTTON = "Disconnect"
    const val BACK_DESC = "Back"

    private val SPECIAL_APPOPS =
        arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )

    fun instrumentation(): Instrumentation = InstrumentationRegistry.getInstrumentation()

    fun targetContext(): Context = instrumentation().targetContext

    fun packageName(): String = targetContext().packageName

    /** Resets all persisted [HomePrefs] state so tests never leak across runs. */
    fun resetHomePrefs(context: Context = targetContext()) {
        runBlocking {
            val prefs = HomePrefs(context)
            prefs.rememberHub(RememberedHub(hubId = "", name = "", host = "", port = 0))
            prefs.setAutomationsEnabled(false)
            prefs.setHomeNetworks(emptyList())
            val existingRules = prefs.automationRules.first()
            for (rule in existingRules) {
                prefs.deleteRule(rule.id)
            }
            prefs.setAutomationRules(emptyList())
        }
    }

    /** Seeds a remembered hub in [HomePrefs] so the picker renders the Last hub row. */
    fun seedRememberedHub(
        hub: RememberedHub,
        context: Context = targetContext(),
    ) {
        runBlocking {
            HomePrefs(context).rememberHub(hub)
        }
    }

    /** Seeds deterministic phone-local automation settings, networks, rules, and results. */
    fun seedAutomations(
        enabled: Boolean = false,
        networks: List<HomeNetwork> = emptyList(),
        rules: List<AutomationRule> = emptyList(),
        results: List<AutomationRunResult> = emptyList(),
        context: Context = targetContext(),
    ) {
        runBlocking {
            val prefs = HomePrefs(context)
            prefs.setAutomationsEnabled(enabled)
            prefs.setHomeNetworks(networks)
            prefs.setAutomationRules(rules)
            for (result in results) {
                prefs.recordResult(result)
            }
        }
    }

    fun grantAllRequestedPermissions(instrumentation: Instrumentation = instrumentation()) {
        val context = instrumentation.targetContext
        val pkg = context.packageName
        grantPermissions(instrumentation.uiAutomation, context.packageManager, pkg)
    }

    fun grantPermissions(
        uiAutomation: UiAutomation,
        packageManager: PackageManager,
        packageName: String,
    ) {
        val info =
            try {
                packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $packageName not installed", e)
            }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $packageName $permission").close()
            } catch (_: SecurityException) {
                // Not headlessly grantable; content assertions handle blocked state.
            } catch (_: IOException) {
                // Shell pipe failed; content assertions handle blocked state.
            }
        }
        for (command in SPECIAL_APPOPS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (_: Exception) {
                // Special appops may be unavailable on older API levels.
            }
        }
    }

    /**
     * Launches `MainActivity` cleanly and waits until `Route.Loading` has
     * transitioned to `Route.Hubs` (confirmed by a `Route.Hubs`-only element
     * so `Route.Loading`'s top-bar "Set up hub" cannot cause a premature return).
     */
    fun launchHomeToHubPicker(instrumentation: Instrumentation = instrumentation()): UiDevice {
        val device = UiDevice.getInstance(instrumentation)
        val context = instrumentation.targetContext
        grantAllRequestedPermissions(instrumentation)
        startFreshMainActivity(context)
        assertTrue(
            "hub picker never settled past Route.Loading",
            pollUntil(CONTENT_TIMEOUT_MS) {
                device.findObject(By.text(AUTOMATIONS)) != null &&
                    (
                        device.findObject(By.text(NO_HUB_TITLE)) != null ||
                            device.findObject(By.text(BLOCKED_TITLE)) != null ||
                            device.findObject(By.text(CONNECT_BUTTON)) != null
                    )
            },
        )
        assertEquals(context.packageName, device.currentPackageName)
        return device
    }

    fun startFreshMainActivity(context: Context = targetContext()) {
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)
        assertNotNull("no launcher intent for ${context.packageName}", intent)
        requireNotNull(intent).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    /** Opens the seeded remembered hub from `Route.Hubs` and waits for `Route.Hub`. */
    fun connectToRememberedHub(
        device: UiDevice,
        hubName: String,
    ) {
        assertNotNull(
            "Last hub heading not found",
            scrollToObject(device, By.text(LAST_HUB_HEADING)),
        )
        assertNotNull(
            "Remembered hub '$hubName' not found",
            scrollToObject(device, By.text(hubName)),
        )
        val connect = scrollToObject(device, By.text(CONNECT_BUTTON))
        assertNotNull("Connect button missing for remembered hub '$hubName'", connect)
        clickObject(device, requireNotNull(connect))
        assertNotNull(
            "HubScreen never opened after clicking Connect",
            device.wait(Until.findObject(By.text(DISCONNECT_BUTTON)), CONTENT_TIMEOUT_MS),
        )
    }

    fun clearCache() {
        runCatching { instrumentation().uiAutomation.clearCache() }
    }

    /**
     * Material3 `Button` / `OutlinedButton` places `enabled = false` on the
     * clickable ancestor container rather than on the inner `Text` node.
     */
    fun isButtonEnabled(node: UiObject2): Boolean {
        var current: UiObject2? = node
        repeat(4) {
            val cur = current ?: return true
            if (!cur.isEnabled) return false
            if (cur.isClickable) return cur.isEnabled
            current = cur.parent
        }
        return true
    }

    /**
     * Walks up to the checkable Compose semantics ancestor of a `Switch` or
     * toggleable row when a child carries the `contentDescription` or text.
     */
    fun isSwitchChecked(node: UiObject2): Boolean {
        var current: UiObject2? = node
        repeat(4) {
            val cur = current ?: return false
            if (cur.isCheckable) return cur.isChecked
            current = cur.parent
        }
        return node.isChecked
    }

    fun pollUntil(
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
        condition: () -> Boolean,
    ): Boolean {
        val deadline = System.nanoTime() + timeoutMs * NANOS_PER_MS
        while (System.nanoTime() < deadline) {
            clearCache()
            if (condition()) return true
            Thread.sleep(POLL_MS)
        }
        clearCache()
        return condition()
    }

    fun waitObject(
        device: UiDevice,
        selector: BySelector,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        val deadline = System.nanoTime() + timeoutMs * NANOS_PER_MS
        while (System.nanoTime() < deadline) {
            clearCache()
            device.findObject(selector)?.let { return it }
            Thread.sleep(POLL_MS)
        }
        clearCache()
        return device.findObject(selector)
    }

    fun waitText(
        device: UiDevice,
        text: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val found = waitObject(device, By.text(text), timeoutMs)
        assertNotNull("text never appeared: $text", found)
        return requireNotNull(found)
    }

    fun waitTextContains(
        device: UiDevice,
        substring: String,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2 {
        val found = waitObject(device, By.textContains(substring), timeoutMs)
        assertNotNull("text containing '$substring' never appeared", found)
        return requireNotNull(found)
    }

    fun waitGone(
        device: UiDevice,
        selector: BySelector,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ) {
        assertTrue(
            "element never disappeared: $selector",
            pollUntil(timeoutMs) { device.findObject(selector) == null },
        )
    }

    /**
     * Scrolls down inside the upper-middle viewport so swipes work reliably
     * even when a soft keyboard covers the bottom half of `Medium_Phone`.
     */
    fun scrollToObject(
        device: UiDevice,
        selector: BySelector,
        maxScrolls: Int = MAX_SCROLLS,
    ): UiObject2? {
        repeat(maxScrolls) {
            clearCache()
            device.findObject(selector)?.let { return it }
            device.swipe(
                device.displayWidth / 2,
                device.displayHeight * 3 / 5,
                device.displayWidth / 2,
                device.displayHeight / 5,
                SCROLL_STEPS,
            )
            Thread.sleep(SCROLL_SETTLE_MS)
        }
        clearCache()
        return device.findObject(selector)
    }

    fun scrollUpToObject(
        device: UiDevice,
        selector: BySelector,
        maxScrolls: Int = MAX_SCROLLS,
    ): UiObject2? {
        repeat(maxScrolls) {
            clearCache()
            device.findObject(selector)?.let { return it }
            device.swipe(
                device.displayWidth / 2,
                device.displayHeight / 4,
                device.displayWidth / 2,
                device.displayHeight * 3 / 4,
                SCROLL_STEPS,
            )
            Thread.sleep(SCROLL_SETTLE_MS)
        }
        clearCache()
        return device.findObject(selector)
    }

    fun clickObject(
        device: UiDevice,
        obj: UiObject2,
    ) {
        val bounds = obj.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        Thread.sleep(CLICK_SETTLE_MS)
    }

    fun clickText(
        device: UiDevice,
        text: String,
    ) {
        val obj = scrollToObject(device, By.text(text))
        assertNotNull("clickable text not found: $text", obj)
        clickObject(device, requireNotNull(obj))
    }

    fun clickDesc(
        device: UiDevice,
        description: String,
    ) {
        val obj = scrollToObject(device, By.desc(description))
        assertNotNull("clickable description not found: $description", obj)
        clickObject(device, requireNotNull(obj))
    }

    fun navigateUp(device: UiDevice) {
        val back = waitObject(device, By.pkg(packageName()).desc(BACK_DESC), CONTENT_TIMEOUT_MS)
        assertNotNull("AppScaffold Back button not found", back)
        clickObject(device, requireNotNull(back))
    }

    fun setFieldText(
        field: UiObject2,
        text: String,
    ) {
        field.click()
        Thread.sleep(CLICK_SETTLE_MS)
        field.setText(text)
        Thread.sleep(CLICK_SETTLE_MS)
    }

    /** Returns all currently visible EditText nodes ordered top-to-bottom. */
    fun visibleEditTextsTopToBottom(device: UiDevice): List<UiObject2> {
        clearCache()
        return device.findObjects(By.clazz(EDIT_TEXT_CLASS)).sortedBy { it.visibleBounds.top }
    }
}
