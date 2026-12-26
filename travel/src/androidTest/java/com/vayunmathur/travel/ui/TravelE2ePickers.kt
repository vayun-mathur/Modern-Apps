package com.vayunmathur.travel.ui

import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.util.regex.Pattern
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue

/** Form-field, autocomplete, calendar-dialog, and button helpers for `:travel` E2E tests. */
internal object TravelE2ePickers {

    private const val EDIT_TEXT_CLASS = "android.widget.EditText"
    private const val SELECT_DATES = "Select dates"
    private const val NEXT_MONTH = "Next month"
    private const val M3_NEXT_MONTH = "Change to next month"
    private const val M3_PREV_MONTH = "Change to previous month"
    private const val OK_BUTTON = "OK"
    private const val CANCEL_BUTTON = "Cancel"
    private const val SETTINGS_LABEL = "Settings"
    private const val DAY_START = "15"
    private const val DAY_END = "20"

    private val YEAR_MONTH_PATTERN: Pattern = Pattern.compile("^\\d{4}-\\d{2}$")

    fun fillLabeledField(device: UiDevice, label: String, value: String) {
        val target = TravelE2eHarness.scrollToText(device, label)
        TravelE2eHarness.clickCenter(device, target)
        val focused = device.wait(Until.findObject(By.focused(true)), TravelE2eHarness.SHORT_MS)
            ?: device.findObject(By.clazz(EDIT_TEXT_CLASS).textContains(label))
            ?: target
        focused.setText(value)
        Thread.sleep(TravelE2eHarness.SETTLE_MS)
    }

    fun pickAirportSuggestion(
        device: UiDevice,
        label: String,
        query: String,
        suggestionSnippet: String,
    ) {
        fillLabeledField(device, label, query)
        val option = TravelE2eHarness.waitTextContains(device, suggestionSnippet)
        TravelE2eHarness.clickCenter(device, option)
    }

    fun pickDateRange(device: UiDevice, fieldLabel: String, confirm: Boolean = true) {
        val field = device.wait(Until.findObject(By.descContains(fieldLabel)), TravelE2eHarness.SHORT_MS)
            ?: TravelE2eHarness.scrollToText(device, fieldLabel)
        TravelE2eHarness.clickCenter(device, field)
        TravelE2eHarness.waitText(device, SELECT_DATES)
        repeat(2) {
            val prevMonth = currentRangeMonth(device)
            TravelE2eHarness.clickDesc(device, NEXT_MONTH)
            waitMonthChanged(device, prevMonth)
        }
        val month = currentRangeMonth(device)
        TravelE2eHarness.clickDesc(device, "$month-$DAY_START")
        TravelE2eHarness.clickDesc(device, "$month-$DAY_END")
        TravelE2eHarness.clickText(device, if (confirm) OK_BUTTON else CANCEL_BUTTON)
        TravelE2eHarness.waitGone(device, SELECT_DATES)
    }

    fun pickSingleDate(
        device: UiDevice,
        fieldLabel: String,
        future: Boolean = true,
        confirm: Boolean = true,
    ) {
        val field = device.wait(Until.findObject(By.descContains(fieldLabel)), TravelE2eHarness.SHORT_MS)
            ?: TravelE2eHarness.scrollToText(device, fieldLabel)
        TravelE2eHarness.clickCenter(device, field)
        TravelE2eHarness.waitText(device, CANCEL_BUTTON)
        if (!confirm) {
            TravelE2eHarness.clickText(device, CANCEL_BUTTON)
            TravelE2eHarness.waitGone(device, CANCEL_BUTTON)
            return
        }
        val navDesc = if (future) M3_NEXT_MONTH else M3_PREV_MONTH
        device.wait(Until.findObject(By.desc(navDesc)), TravelE2eHarness.SHORT_MS)?.let {
            TravelE2eHarness.clickCenter(device, it)
        }
        val day = waitEnabledDay(device, DAY_START)
        TravelE2eHarness.clickCenter(device, day)
        val ok = waitButtonEnabled(device, OK_BUTTON)
        TravelE2eHarness.clickCenter(device, ok)
        TravelE2eHarness.waitGone(device, CANCEL_BUTTON)
    }

    fun openSettings(device: UiDevice) {
        val icon = device.wait(Until.findObject(By.desc(SETTINGS_LABEL)), TravelE2eHarness.SHORT_MS)
        if (icon != null) {
            TravelE2eHarness.clickCenter(device, icon)
        } else {
            val candidate = device.findObjects(By.clickable(true)).orEmpty()
                .filter { it.visibleBounds.top < device.displayHeight / 6 }
                .maxByOrNull { it.visibleBounds.right }
            assertNotNull("settings icon never appeared", candidate)
            TravelE2eHarness.clickCenter(device, candidate!!)
        }
        TravelE2eHarness.waitText(device, SETTINGS_LABEL)
    }

    fun assertButtonEnabled(device: UiDevice, label: String, expectedEnabled: Boolean) {
        val btn = findButtonForLabel(device, label)
        assertNotNull("button not found: $label", btn)
        if (expectedEnabled) {
            assertTrue("expected button enabled: $label", btn!!.isEnabled)
        } else {
            assertFalse("expected button disabled: $label", btn!!.isEnabled)
        }
    }

    private fun findButtonForLabel(device: UiDevice, label: String): UiObject2? =
        device.findObject(By.clickable(true).hasDescendant(By.text(label)))
            ?: device.findObject(By.text(label))?.parent
            ?: device.findObject(By.text(label))

    private fun waitButtonEnabled(device: UiDevice, label: String): UiObject2 {
        val deadline = System.currentTimeMillis() + TravelE2eHarness.TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            val btn = findButtonForLabel(device, label)
            if (btn != null && btn.isEnabled) return btn
            Thread.sleep(200)
        }
        throw AssertionError("button never became enabled: $label")
    }

    private fun waitEnabledDay(device: UiDevice, dayNumber: String): UiObject2 {
        val deadline = System.currentTimeMillis() + TravelE2eHarness.TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            val match = device.findObjects(By.text(dayNumber)).orEmpty()
                .firstOrNull { node ->
                    node.isEnabled && (node.isClickable || node.parent?.isClickable == true)
                }
            if (match != null) return match
            Thread.sleep(200)
        }
        throw AssertionError("enabled day never appeared: $dayNumber")
    }

    private fun currentRangeMonth(device: UiDevice): String {
        val header = device.wait(Until.findObject(By.desc(YEAR_MONTH_PATTERN)), TravelE2eHarness.TIMEOUT_MS)
        assertNotNull("range calendar YYYY-MM header never appeared", header)
        return header!!.contentDescription
    }

    private fun waitMonthChanged(device: UiDevice, previous: String) {
        val deadline = System.currentTimeMillis() + TravelE2eHarness.SHORT_MS
        while (System.currentTimeMillis() < deadline) {
            val now = device.findObject(By.desc(YEAR_MONTH_PATTERN))?.contentDescription
            if (now != null && now != previous) return
            Thread.sleep(150)
        }
    }
}
