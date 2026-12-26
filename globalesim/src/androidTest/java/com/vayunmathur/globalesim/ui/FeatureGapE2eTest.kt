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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

/**
 * Feature-gap e2e for Global eSIM: pricing detail, the purchase wallet
 * state, and claim-SIM form validation.
 *
 * No fake seam is reachable here (see ComprehensiveEffectE2eTest):
 * `EsimApi.baseUrlOverride` is an `internal` unit-test seam, but
 * instrumented tests cannot mutate the app process, and the client
 * only speaks pinned HTTPS. These tests therefore assert whichever
 * honest branch the device produces — real rate rows when the backend
 * answers, or the explicit empty states when it does not — and never
 * fake a rate, a balance, or a claimed eSIM.
 *
 * UiDevice polling, not compose-test (see FullE2eTest for why).
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
    @Test
    fun pricingDetail_loadedRate_expandsCarrierBreakdown() {
        val device = launchApp()
        clickText(device, PRICING_TAB)
        val state = waitAny(device, NO_RATES_YET, RATES_FAILED, RATE_PRICE_SNIPPET)
        if (state != RATE_PRICE_SNIPPET) {
            // Honest-only branch: no seeded/fake rate can be installed
            // from androidTest, so with no backend rates the pricing
            // detail is impossible and the empty state is the assert.
            waitAny(device, NO_RATES_YET, RATES_FAILED)
            assertEquals(packageName(), device.currentPackageName)
            return
        }
        // A rate row is loaded: tapping its price header expands the
        // per-carrier detail (CountryRateCard), which shows either a
        // carrier row or the charged-at fallback line.
        val rateRow = device.wait(Until.findObject(By.textContains(RATE_PRICE_SNIPPET)), TIMEOUT_MS)
        assertNotNull("loaded rate row never appeared", rateRow)
        val bounds = rateRow!!.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        Thread.sleep(600)
        // Expanded detail: the charged-at fallback (text), or the
        // expanded/hide-carriers semantics (content description), or a
        // per-carrier price row (another "/ GB" line under the header).
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        var expandedSeen = false
        while (System.currentTimeMillis() < deadline && !expandedSeen) {
            expandedSeen =
                device.findObject(By.textContains(CARRIER_FALLBACK_SNIPPET)) != null ||
                device.findObject(By.descContains(HIDE_CARRIERS)) != null ||
                device.findObject(By.descContains(EXPANDED_DESC)) != null
            if (!expandedSeen) Thread.sleep(250)
        }
        assertTrue("rate detail never expanded", expandedSeen)
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun purchaseWallet_noEsim_showsSetupTermsAndTopUp() {
        val device = launchApp()
        // Purchase is the landing tab. A fresh install has no eSIM, so
        // the wallet state is the setup terms plus the top-up form;
        // with a live profile the same test asserts its balance label.
        val state = waitAny(device, SETUP_HEADLINE, BALANCE_SNIPPET)
        if (state == SETUP_HEADLINE) {
            waitText(device, SETUP_FEE)
            waitText(device, SETUP_FEE_DETAIL)
        }
        waitText(device, TOPUP_LABEL)
        waitText(device, CARD_BUTTON)
        waitText(device, CRYPTO_BUTTON)
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun claimSimForm_emptySubmitDisabled_malformedIdNotClaimed() {
        val device = launchApp()
        waitAny(device, SETUP_HEADLINE, BALANCE_SNIPPET)
        // The claim card only renders while this device has no eSIM.
        if (device.wait(Until.findObject(By.text(CLAIM_TITLE)), SHORT_MS) == null) {
            // A profile is already on this device: ClaimCard is not
            // composed (HomeScreen), so the form is honestly absent.
            assertNull(
                "claim form must not render when a profile exists",
                device.findObject(By.text(CLAIM_ACTION)),
            )
            assertEquals(packageName(), device.currentPackageName)
            return
        }
        // Empty validation: Claim stays disabled and tapping its area
        // claims nothing.
        val claimButton = findButtonForText(device, CLAIM_ACTION)
        assertFalse("Claim must stay disabled for an empty SIM ID", claimButton.isEnabled)
        val bounds = claimButton.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        Thread.sleep(600)
        waitText(device, CLAIM_TITLE)
        // Malformed validation: a bogus ID can only be rejected by the
        // ViewModel/server (Invalid SIM ID / not found / offline error);
        // it can never produce the claimed success message, and the
        // claim card stays on Purchase.
        fillField(device, CLAIM_FIELD_INDEX, MALFORMED_SIM_ID)
        dismissKeyboardIfHiding(device, CLAIM_ACTION)
        clickText(device, CLAIM_ACTION)
        Thread.sleep(1200)
        assertNull(
            "a malformed SIM ID must never report a successful claim",
            device.findObject(By.text(CLAIMED_MESSAGE)),
        )
        waitText(device, CLAIM_TITLE)
        assertEquals(packageName(), device.currentPackageName)
    }

    // -- Launch / helpers (UiAutomator pattern copied from FullE2eTest) --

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

    private fun findButtonForText(
        device: UiDevice,
        label: String,
    ): UiObject2 {
        val clickable = device.wait(Until.findObject(By.clickable(true).hasDescendant(By.text(label))), TIMEOUT_MS)
        if (clickable != null) return clickable
        return waitText(device, label)
    }

    private fun dismissKeyboardIfHiding(
        device: UiDevice,
        label: String,
    ) {
        Thread.sleep(600)
        repeat(2) {
            if (device.findObject(By.text(label)) != null) return
            device.pressBack()
            Thread.sleep(600)
        }
    }

    private fun waitText(
        device: UiDevice,
        text: String,
    ): UiObject2 {
        val obj = device.wait(Until.findObject(By.text(text)), TIMEOUT_MS)
        return checkNotNull(obj) { "never appeared: $text" }
    }

    private fun waitAny(
        device: UiDevice,
        vararg texts: String,
    ): String {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            for (t in texts) {
                if (device.findObject(By.textContains(t)) != null) return t
            }
            Thread.sleep(250)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }

    private fun clickText(
        device: UiDevice,
        text: String,
    ) {
        val obj = waitText(device, text)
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
            checkNotNull(device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), TIMEOUT_MS)) {
                "no edit fields"
            }
        assertTrue("missing field $index", fields.size > index)
        fields[index].click()
        fields[index].setText(value)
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
                // Shell pipe failed; content assertions report any gate.
            }
        }
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val SHORT_MS = 3_000L
        const val GATE_MS = 5_000L
        const val GATE = "Grant Required Permissions"
        const val EDIT_TEXT_CLASS = "android.widget.EditText"
        const val PRICING_TAB = "Pricing"
        const val NO_RATES_YET = "No rates yet"
        const val RATES_FAILED = "Couldn't load rates."
        const val RATE_PRICE_SNIPPET = "/ GB"
        const val CARRIER_FALLBACK_SNIPPET = "Charged at"
        const val HIDE_CARRIERS = "Hide carriers"
        const val EXPANDED_DESC = "Expanded"
        const val SETUP_HEADLINE = "One global eSIM for 200+ countries"
        const val SETUP_FEE = "$3 one-time setup fee"
        const val SETUP_FEE_DETAIL = "Deducted from your first top-up ($10 min)."
        const val BALANCE_SNIPPET = "Balance"
        const val TOPUP_LABEL = "Top up amount (USD)"
        const val CARD_BUTTON = "Card"
        const val CRYPTO_BUTTON = "Crypto"
        const val CLAIM_TITLE = "Already have an eSIM?"
        const val CLAIM_ACTION = "Claim eSIM"
        const val CLAIMED_MESSAGE = "eSIM claimed."

        // Purchase fields in order: 0 = top-up amount, 1 = claim SIM ID.
        const val CLAIM_FIELD_INDEX = 1
        const val MALFORMED_SIM_ID = "not-a-sim-id"
        val SPECIAL =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
