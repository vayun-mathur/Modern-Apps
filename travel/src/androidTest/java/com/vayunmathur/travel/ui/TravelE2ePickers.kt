package com.vayunmathur.travel.ui

import android.os.SystemClock
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import java.util.regex.Pattern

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

    fun fillLabeledField(
        device: UiDevice,
        label: String,
        value: String,
    ) {
        val target = TravelE2eHarness.scrollToText(device, label)
        TravelE2eHarness.clickCenter(device, target)
        val focused =
            TravelE2eHarness.waitFor(device, By.focused(true), TravelE2eHarness.SHORT_MS)
                ?: device.findObject(By.clazz(EDIT_TEXT_CLASS).hasDescendant(By.text(label)))
                ?: device.findObject(By.clazz(EDIT_TEXT_CLASS).textContains(label))
                ?: target
        focused.text = value
        SystemClock.sleep(TravelE2eHarness.SETTLE_MS)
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

    fun pickDateRange(
        device: UiDevice,
        fieldLabel: String,
        confirm: Boolean = true,
    ) {
        val field =
            TravelE2eHarness.waitFor(device, By.descContains(fieldLabel), TravelE2eHarness.SHORT_MS)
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
        if (confirm) {
            val ok = waitButtonEnabled(device, OK_BUTTON)
            TravelE2eHarness.clickCenter(device, ok)
        } else {
            TravelE2eHarness.clickText(device, CANCEL_BUTTON)
        }
        TravelE2eHarness.waitGone(device, SELECT_DATES)
    }

    fun pickSingleDate(
        device: UiDevice,
        fieldLabel: String,
        future: Boolean = true,
        confirm: Boolean = true,
    ) {
        val field =
            TravelE2eHarness.waitFor(device, By.descContains(fieldLabel), TravelE2eHarness.SHORT_MS)
                ?: TravelE2eHarness.scrollToText(device, fieldLabel)
        TravelE2eHarness.clickCenter(device, field)
        TravelE2eHarness.waitText(device, CANCEL_BUTTON)
        if (!confirm) {
            TravelE2eHarness.clickText(device, CANCEL_BUTTON)
            TravelE2eHarness.waitGone(device, CANCEL_BUTTON)
            return
        }
        val navDesc = if (future) M3_NEXT_MONTH else M3_PREV_MONTH
        TravelE2eHarness.waitFor(device, By.desc(navDesc), TravelE2eHarness.SHORT_MS)?.let {
            TravelE2eHarness.clickCenter(device, it)
        }
        val day = waitEnabledDay(device, DAY_START)
        TravelE2eHarness.clickCenter(device, day)
        val ok = waitButtonEnabled(device, OK_BUTTON)
        TravelE2eHarness.clickCenter(device, ok)
        TravelE2eHarness.waitGone(device, CANCEL_BUTTON)
    }

    fun openSettings(device: UiDevice) {
        val pkg = TravelE2eHarness.packageName()
        val icon = TravelE2eHarness.waitFor(device, By.pkg(pkg).desc(SETTINGS_LABEL), TravelE2eHarness.SHORT_MS)
        if (icon != null) {
            TravelE2eHarness.clickCenter(device, icon)
        } else {
            TravelE2eHarness.clearAccessibilityCache()
            val candidate =
                device
                    .findObjects(By.pkg(pkg).clickable(true))
                    .orEmpty()
                    .filter { it.visibleBounds.top < device.displayHeight / 5 }
                    .maxByOrNull { it.visibleBounds.right }
            assertNotNull("settings icon never appeared", candidate)
            TravelE2eHarness.clickCenter(device, candidate!!)
        }
        if (TravelE2eHarness.waitFor(device, By.text(SETTINGS_LABEL), 2_500L) == null) {
            // Retry once if the first tap arrived during the Route.Loading crossfade.
            TravelE2eHarness.waitFor(device, By.pkg(pkg).desc(SETTINGS_LABEL), 2_000L)?.let {
                TravelE2eHarness.clickCenter(device, it)
            }
        }
        TravelE2eHarness.waitText(device, SETTINGS_LABEL)
    }

    fun assertButtonEnabled(
        device: UiDevice,
        label: String,
        expectedEnabled: Boolean,
    ) {
        val deadline = SystemClock.uptimeMillis() + 3_000L
        var lastBtn: UiObject2? = null
        while (SystemClock.uptimeMillis() < deadline) {
            TravelE2eHarness.clearAccessibilityCache()
            val btn = findButtonForLabel(device, label)
            if (btn != null) {
                lastBtn = btn
                if (btn.isEnabled == expectedEnabled) return
            }
            SystemClock.sleep(150L)
        }
        val btn = lastBtn ?: findButtonForLabel(device, label)
        assertNotNull("button not found: $label", btn)
        if (expectedEnabled) {
            assertTrue("expected button enabled: $label", btn!!.isEnabled)
        } else {
            assertFalse("expected button disabled: $label", btn!!.isEnabled)
        }
    }

    private fun findButtonForLabel(
        device: UiDevice,
        label: String,
    ): UiObject2? {
        device.findObject(By.clickable(true).hasDescendant(By.text(label)))?.let { return it }
        val textNode = device.findObject(By.text(label)) ?: return null
        var current = textNode.parent
        repeat(4) {
            if (current == null) return@repeat
            if (current.isClickable || !current.isEnabled) return current
            current = current.parent
        }
        return textNode.parent ?: textNode
    }

    private fun waitButtonEnabled(
        device: UiDevice,
        label: String,
    ): UiObject2 {
        val deadline = SystemClock.uptimeMillis() + TravelE2eHarness.TIMEOUT_MS
        while (SystemClock.uptimeMillis() < deadline) {
            TravelE2eHarness.clearAccessibilityCache()
            val btn = findButtonForLabel(device, label)
            if (btn != null && btn.isEnabled) return btn
            SystemClock.sleep(150L)
        }
        throw AssertionError("button never became enabled: $label")
    }

    private fun waitEnabledDay(
        device: UiDevice,
        dayNumber: String,
    ): UiObject2 {
        val deadline = SystemClock.uptimeMillis() + TravelE2eHarness.TIMEOUT_MS
        while (SystemClock.uptimeMillis() < deadline) {
            TravelE2eHarness.clearAccessibilityCache()
            // Material3 DatePicker exposes day cells with full localized date text such as
            // "Friday, January 15, 2027" directly on the clickable/enabled TextView.
            device
                .findObject(By.clickable(true).enabled(true).textContains(" $dayNumber, "))
                ?.let { return it }
            device
                .findObject(By.clickable(true).enabled(true).hasDescendant(By.text(dayNumber)))
                ?.let { return it }
            val match =
                device
                    .findObjects(By.text(dayNumber))
                    .orEmpty()
                    .firstOrNull { node ->
                        var cur: UiObject2? = node
                        var ok = false
                        repeat(4) {
                            if (cur != null && cur!!.isClickable && cur!!.isEnabled) {
                                ok = true
                            }
                            cur = cur?.parent
                        }
                        ok
                    }
            if (match != null) return match
            SystemClock.sleep(150L)
        }
        throw AssertionError("enabled day never appeared: $dayNumber")
    }

    private fun currentRangeMonth(device: UiDevice): String {
        val header = TravelE2eHarness.waitFor(device, By.desc(YEAR_MONTH_PATTERN), TravelE2eHarness.TIMEOUT_MS)
        assertNotNull("range calendar YYYY-MM header never appeared", header)
        return header!!.contentDescription
    }

    private fun waitMonthChanged(
        device: UiDevice,
        previous: String,
    ) {
        val deadline = SystemClock.uptimeMillis() + TravelE2eHarness.SHORT_MS
        while (SystemClock.uptimeMillis() < deadline) {
            TravelE2eHarness.clearAccessibilityCache()
            val now = device.findObject(By.desc(YEAR_MONTH_PATTERN))?.contentDescription
            if (now != null && now != previous) return
            SystemClock.sleep(150L)
        }
    }
}
