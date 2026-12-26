package com.vayunmathur.globalesim.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

/**
 * Comprehensive effect e2e for Global eSIM: assertions are effects visible in
 * the accessibility tree after a real interaction, not launch smoke.
 *
 * Rates: [com.vayunmathur.globalesim.network.EsimApi.baseUrlOverride] is an
 * `internal` unit-test seam. It cannot serve fake rates here: instrumented
 * tests run in the test APK's process, so mutating it never reaches the app
 * process, and the client only speaks pinned HTTPS anyway. Fake rate rows are
 * therefore IMPOSSIBLE from androidTest. What is deterministic in both the
 * online and offline cases is the search effect: a query that matches no
 * country must move the Pricing tab from its initial state (loaded rows or
 * the honest "No rates yet / Couldn't load rates." empty state) to the
 * "No matches" empty state.
 *
 * Purchase: the $10 first-purchase minimum ($5 for refills) is enforced in
 * TopUpCard before any payment can start (buttons stay gated on the parsed
 * amount), so a below-minimum amount must surface the minimum error and no
 * card sheet may open.
 *
 * UiDevice polling, not compose-test (see FullE2eTest for why).
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveEffectE2eTest {
    @Test
    fun pricingSearch_noMatchQuery_showsEmptyResultsNotInitialState() {
        val device = launchApp()

        clickText(device, "Pricing")
        // Initial Pricing state, whichever the backend gave us: loaded rate
        // rows ("<price> / GB") or the honest offline empty state.
        waitAnyInitialPricingState(device)

        // The scaffold search field is the (only) text field on this tab.
        fillField(device, 0, NO_MATCH_QUERY)

        // Effect: the search moved the tab to the no-matches empty state.
        waitText(device, "No matches")
        waitText(device, "Try another country or code.")
        assertNull(
            "initial offline empty state must be replaced once a search is active",
            device.findObject(By.text("No rates yet")),
        )
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun topUpBelowMinimum_showsMinimumErrorAndNoPaymentStarts() {
        val device = launchApp()

        // Purchase is the landing tab; the top-up form renders once the
        // initial status read settles (success or failure).
        waitText(device, "Top up amount (USD)")

        // First text field on Purchase is the USD amount (the Claim SIM ID
        // field comes after it). $1 is below the payment minimum ($10 on first
        // purchase, $5 on refills).
        val expectedMin =
            if (device.findObject(By.text("One global eSIM for 200+ countries")) != null) {
                "Minimum \$10.00."
            } else {
                "Minimum \$5.00."
            }
        fillField(device, 0, "1")
        waitText(device, expectedMin)

        // An unparseable amount is rejected with its own error, replacing
        // the minimum error.
        fillField(device, 0, "abc")
        waitText(device, "Enter a valid amount.")

        // No purchase proceeded: the card payment sheet never opened and we
        // are still on the Purchase tab in this package.
        assertNull(
            "card sheet must not open for an invalid amount",
            device.findObject(By.text("Card number")),
        )
        waitText(device, "Top up amount (USD)")
        assertEquals(packageName(), device.currentPackageName)
    }

    // -- Launch / permissions -------------------------------------------------

    private fun packageName(): String = InstrumentationRegistry.getInstrumentation().targetContext.packageName

    private fun launchApp(): UiDevice {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val pkg = targetContext.packageName
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, pkg)
        val intent =
            checkNotNull(targetContext.packageManager.getLaunchIntentForPackage(pkg)) {
                "no launcher intent for $pkg"
            }
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull(
            "permission gate showing",
            device.wait(Until.findObject(By.text(GATE)), GATE_MS),
        )
        return device
    }

    private fun grantAll(
        ua: UiAutomation,
        pm: PackageManager,
        pkg: String,
    ) {
        val info = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        for (p in info.requestedPermissions.orEmpty()) {
            try {
                ua.executeShellCommand("pm grant $pkg $p").close()
            } catch (_: SecurityException) {
                // Non-grantable permission; content assertions report any gate.
            } catch (_: IOException) {
                // Shell pipe failed; content assertions report any gate.
            }
        }
        for (c in SPECIAL) {
            try {
                ua.executeShellCommand(c.format(pkg)).close()
            } catch (_: SecurityException) {
                // Appop unavailable on this release.
            } catch (_: IOException) {
                // Shell pipe failed.
            }
        }
    }

    // -- UiAutomator helpers (same pattern as CoreJourneyTest) ----------------

    private fun waitText(
        device: UiDevice,
        text: String,
    ): UiObject2 {
        val obj = device.wait(Until.findObject(By.text(text)), TIMEOUT_MS)
        return checkNotNull(obj) { "never appeared: $text" }
    }

    /** Initial Pricing state: rate rows online, honest empty state offline. */
    private fun waitAnyInitialPricingState(device: UiDevice) {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            if (device.findObject(By.text("No rates yet")) != null) return
            if (device.findObject(By.text("Couldn't load rates.")) != null) return
            if (device.findObject(By.textContains("/ GB")) != null) return
            Thread.sleep(250)
        }
        throw AssertionError("pricing tab never reached a loaded or honest-empty state")
    }

    private fun clickText(
        device: UiDevice,
        text: String,
    ) {
        val obj = waitText(device, text)
        // Text itself may not be the clickable node; click its centre hits the parent.
        val bounds = obj.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        Thread.sleep(600)
    }

    private fun fillField(
        device: UiDevice,
        index: Int,
        value: String,
    ) {
        val fields =
            checkNotNull(device.wait(Until.findObjects(By.clazz("android.widget.EditText")), TIMEOUT_MS)) {
                "no edit fields"
            }
        assertTrue("missing field $index", fields.size > index)
        fields[index].click()
        Thread.sleep(FIELD_SETTLE_MS)
        val refreshed =
            checkNotNull(device.wait(Until.findObjects(By.clazz("android.widget.EditText")), TIMEOUT_MS)) {
                "no edit fields"
            }
        assertTrue("missing field $index", refreshed.size > index)
        if (!refreshed[index].text.isNullOrEmpty()) {
            refreshed[index].clear()
            Thread.sleep(FIELD_SETTLE_MS)
        }
        val target =
            checkNotNull(device.wait(Until.findObjects(By.clazz("android.widget.EditText")), TIMEOUT_MS)) {
                "no edit fields"
            }
        assertTrue("missing field $index", target.size > index)
        target[index].setText(value)
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val GATE_MS = 5_000L
        const val FIELD_SETTLE_MS = 200L
        const val GATE = "Grant Required Permissions"
        const val NO_MATCH_QUERY = "Zzzqxnomatch"
        val SPECIAL =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
