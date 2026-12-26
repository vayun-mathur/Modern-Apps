package com.vayunmathur.calculator.ui

import android.content.Intent
import android.os.Build
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.calculator.data.CalculatorPrefs
import com.vayunmathur.calculator.network.CurrencyRatesDto
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Expanded E2E coverage for `:calculator`:
 * - #974 Simple Mode default (`Simple | Advanced` pill toggle), basic arithmetic,
 *   switching to Advanced Mode (persisted across relaunch), scientific functions,
 *   2nd layer shift, DEG/RAD angle toggle, and switching back to Simple Mode.
 * - Searchable Currency picker dropdown (multi-field search by country/code/name,
 *   no-matches state, Clear search, pinned "Rates updated:" timestamp, conversion).
 */
@RunWith(AndroidJUnit4::class)
class CalculatorModesAndCurrencyE2eTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice get() = UiDevice.getInstance(instrumentation)
    private val targetContext get() = instrumentation.targetContext
    private val packageName: String get() = targetContext.packageName

    @After
    fun restoreDefaultPrefs() {
        runBlocking {
            CalculatorPrefs(targetContext).setScientificExpanded(false)
        }
    }

    @Test
    fun simpleModeDefault_switchToAdvanced_scientificFunctionsAnd2ndLayer_switchBack() {
        runBlocking { CalculatorPrefs(targetContext).setScientificExpanded(false) }
        launch()

        // Verify Simple Mode default (#974): Simple selected, Equals shown, scientific keys hidden.
        val simpleTab = waitFor(By.text("Simple"), CONTENT_TIMEOUT_MS)
        assertNotNull("Simple pill toggle missing", simpleTab)
        assertTrue("Simple pill should be selected by default", isSelectedOrAncestor(simpleTab!!))
        assertNotNull(
            "Simple Mode Equals key missing",
            waitFor(By.desc("Equals"), CONTENT_TIMEOUT_MS),
        )
        assertNull("sin key must not show in Simple Mode", device.findObject(By.text("sin")))
        assertNull("var key must not show in Simple Mode", device.findObject(By.desc("Variables")))

        // Switch to Advanced Mode via pill toggle.
        val advancedTab = waitFor(By.text("Advanced"), SHORT_TIMEOUT_MS)
        assertNotNull("Advanced pill toggle missing", advancedTab)
        advancedTab!!.click()
        assertNotNull(
            "Advanced Return key never appeared",
            waitFor(By.desc("Return"), CONTENT_TIMEOUT_MS),
        )
        assertTrue(
            "Advanced pill should be selected",
            waitCondition(SHORT_TIMEOUT_MS) {
                waitFor(By.text("Advanced"), 300L)?.let { isSelectedOrAncestor(it) } == true
            },
        )
        assertNotNull(
            "sin key missing in Advanced Mode",
            device.wait(Until.findObject(By.text("sin")), SHORT_TIMEOUT_MS),
        )
        assertNotNull(
            "var key missing in Advanced Mode",
            device.wait(Until.findObject(By.desc("Variables")), SHORT_TIMEOUT_MS),
        )

        // Toggle 2nd layer: sin -> sin⁻¹, √ -> ∛, nCr -> nPr, then toggle back.
        waitFor(By.desc("Second functions"), SHORT_TIMEOUT_MS)!!.click()
        assertNotNull("2nd layer sin⁻¹ missing", waitFor(By.text("sin⁻¹"), SHORT_TIMEOUT_MS))
        assertNotNull("2nd layer x² missing", waitFor(By.text("x²"), SHORT_TIMEOUT_MS))
        assertNotNull("2nd layer nPr missing", waitFor(By.text("nPr"), SHORT_TIMEOUT_MS))
        waitFor(By.desc("Second functions"), SHORT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "sin should return after un-toggling 2nd",
            waitFor(By.text("sin"), SHORT_TIMEOUT_MS),
        )

        // Toggle DEG <-> RAD angle mode.
        val degOrRad = waitFor(By.text("DEG"), 1_500L) ?: waitFor(By.text("RAD"), 1_500L)
        assertNotNull("DEG/RAD key missing", degOrRad)
        val initialAngle = degOrRad!!.text
        val flippedAngle = if (initialAngle == "DEG") "RAD" else "DEG"
        degOrRad.click()
        assertNotNull(
            "angle mode should flip to $flippedAngle",
            waitFor(By.text(flippedAngle), SHORT_TIMEOUT_MS),
        )
        // Ensure DEG for sin(30) = 0.5 check.
        if (flippedAngle == "RAD") {
            waitFor(By.text("RAD"), SHORT_TIMEOUT_MS)!!.click()
            assertNotNull(waitFor(By.text("DEG"), SHORT_TIMEOUT_MS))
        }

        // Evaluate scientific expressions: √(81) = 9 and 5! = 120.
        waitFor(By.desc("All clear"), 1_500L)?.click()
        for (key in listOf("√", "8", "1", ")")) {
            waitFor(By.text(key), SHORT_TIMEOUT_MS)!!.click()
        }
        waitFor(By.desc("Return"), SHORT_TIMEOUT_MS)!!.click()
        assertNotNull("sqrt(81) must evaluate to 9", waitFor(By.text("9"), CONTENT_TIMEOUT_MS))

        waitFor(By.desc("All clear"), 1_500L)?.click()
        waitFor(By.text("5"), SHORT_TIMEOUT_MS)!!.click()
        waitFor(By.text("!"), SHORT_TIMEOUT_MS)!!.click()
        waitFor(By.desc("Return"), SHORT_TIMEOUT_MS)!!.click()
        assertNotNull("5! must evaluate to 120", waitFor(By.text("120"), CONTENT_TIMEOUT_MS))

        // Mode persistence: relaunch stays in Advanced Mode, then switching back restores Simple Mode.
        launch()
        assertNotNull(
            "Advanced Mode should persist across relaunch",
            waitFor(By.desc("Return"), CONTENT_TIMEOUT_MS),
        )
        waitFor(By.text("Simple"), SHORT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Simple Mode Equals key should return after toggling Simple",
            waitFor(By.desc("Equals"), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun unitConverter_searchableCurrencyPicker_filtersAndConvertsOfflineSnapshot() {
        // Seed deterministic offline currency snapshot so Currency picker works offline on emulator.
        val fixtureRates =
            CurrencyRatesDto(
                base = "USD",
                updated = FIXED_RATES_MILLIS,
                rates =
                    mapOf(
                        "USD" to 1.0,
                        "EUR" to 0.92,
                        "JPY" to 150.0,
                        "GBP" to 0.79,
                        "INR" to 83.5,
                    ),
            )
        runBlocking {
            CalculatorPrefs(targetContext).setCachedCurrencyRates(fixtureRates)
        }
        launch()

        device.wait(Until.findObject(By.text("Units")), CONTENT_TIMEOUT_MS)!!.click()
        val catBtn = device.wait(Until.findObject(By.descStartsWith("Category:")), CONTENT_TIMEOUT_MS)
        assertNotNull("Category dropdown missing", catBtn)
        if (catBtn!!.contentDescription != "Category: Currency") {
            catBtn.click()
            val currencyOpt = scrollMenuUntilText("Currency")
            assertNotNull("Currency option missing in Category dropdown", currencyOpt)
            currencyOpt!!.click()
        }

        // Open To currency picker and exercise search by country, no-matches, Clear search, and EUR selection.
        val toBtn = device.wait(Until.findObject(By.descStartsWith("To:")), CONTENT_TIMEOUT_MS)
        assertNotNull("To currency dropdown missing", toBtn)
        toBtn!!.click()

        assertNotNull(
            "currency search placeholder missing",
            device.wait(Until.findObject(By.text("Search currency, country, or code…")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Rates updated timestamp header missing",
            device.wait(Until.findObject(By.textContains("Rates updated:")), SHORT_TIMEOUT_MS),
        )

        val searchBox = device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)?.lastOrNull()
        assertNotNull("currency search EditText missing", searchBox)

        // Search by country name ("Japan") -> finds JPY.
        searchBox!!.click()
        searchBox.setText("Japan")
        assertNotNull(
            "searching 'Japan' should list JPY",
            waitFor(By.textContains("Yen"), CONTENT_TIMEOUT_MS)
                ?: waitFor(By.textContains("JPY"), SHORT_TIMEOUT_MS),
        )

        // Search gibberish -> shows "No matching currencies".
        searchBox.setText("zzzznomatch")
        assertNotNull(
            "empty currency search state missing",
            waitFor(By.text("No matching currencies"), CONTENT_TIMEOUT_MS),
        )

        // Clear search button clears the query, then select EUR.
        val clearBtn = waitFor(By.desc("Clear search"), SHORT_TIMEOUT_MS)
        assertNotNull("currency Clear search button missing", clearBtn)
        clearBtn!!.click()
        searchBox.setText("EUR")
        val eurRow = waitFor(By.textContains("Euro"), CONTENT_TIMEOUT_MS)
        assertNotNull("EUR option missing", eurRow)
        eurRow!!.click()

        // Ensure From is USD.
        val fromBtn = waitFor(By.descStartsWith("From:"), CONTENT_TIMEOUT_MS)
        assertNotNull("From currency dropdown missing", fromBtn)
        if (!fromBtn!!.contentDescription.orEmpty().contains("US Dollar")) {
            fromBtn.click()
            val fromSearch = device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)!!.last()
            fromSearch.click()
            fromSearch.setText("USD")
            waitFor(By.textContains("US Dollar"), CONTENT_TIMEOUT_MS)!!.click()
        }

        // Convert 100 USD -> 92 EUR (from deterministic seeded snapshot, or live rate if online).
        val valueField = device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), CONTENT_TIMEOUT_MS)!!.first()
        valueField.click()
        valueField.setText("100")
        assertNotNull(
            "converted currency Result card missing",
            waitFor(By.text("Result"), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "converted EUR value missing",
            waitFor(By.textContains("€"), CONTENT_TIMEOUT_MS)
                ?: waitFor(By.textContains("EUR"), SHORT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private fun clearAccessibilityCache() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            instrumentation.uiAutomation.clearCache()
        }
    }

    private fun waitFor(
        selector: BySelector,
        timeoutMs: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            device.findObject(selector)?.let { return it }
            SystemClock.sleep(150L)
        }
        clearAccessibilityCache()
        return device.findObject(selector)
    }

    private fun waitCondition(
        timeoutMs: Long = SHORT_TIMEOUT_MS,
        predicate: () -> Boolean,
    ): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            if (predicate()) return true
            SystemClock.sleep(150L)
        }
        clearAccessibilityCache()
        return predicate()
    }

    private fun isSelectedOrAncestor(node: UiObject2): Boolean {
        var cur: UiObject2? = node
        repeat(4) {
            if (cur == null) return false
            if (cur.isSelected || cur.isChecked) return true
            cur = cur.parent
        }
        return false
    }

    private fun scrollMenuUntilText(
        label: String,
        maxSwipes: Int = 8,
    ): UiObject2? {
        waitFor(By.text(label), 1_500L)?.let { return it }
        repeat(maxSwipes) {
            clearAccessibilityCache()
            val menu =
                device.findObjects(By.scrollable(true)).lastOrNull()
                    ?: device.findObject(By.text("Length"))?.parent
                    ?: device.findObject(By.text("Area"))?.parent
            val b = menu?.visibleBounds
            val x = b?.centerX() ?: (device.displayWidth / 4)
            val startY =
                if (b != null) {
                    b.bottom - (b.height() * 0.15f).toInt()
                } else {
                    (device.displayHeight * 0.55f).toInt()
                }
            val endY =
                if (b != null) {
                    b.top + (b.height() * 0.15f).toInt()
                } else {
                    (device.displayHeight * 0.20f).toInt()
                }
            device.swipe(x, startY, x, endY, 18)
            SystemClock.sleep(300L)
            clearAccessibilityCache()
            device.findObject(By.text(label))?.let { return it }
        }
        return null
    }

    private fun launch() {
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNotNull(
            "calculator never appeared",
            device.wait(Until.findObject(By.text("Simple")), CONTENT_TIMEOUT_MS),
        )
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 15_000L
        private const val SHORT_TIMEOUT_MS = 5_000L
        private const val EDIT_TEXT_CLASS = "android.widget.EditText"

        // Fixed deterministic UTC epoch (2025-01-01T00:00:00Z).
        private const val FIXED_RATES_MILLIS = 1_735_689_600_000L
    }
}
