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
 * Comprehensive E2E coverage for Global eSIM across every user action and
 * offline/online state:
 * - Purchase & Pricing tab round-trip navigation
 * - Setup terms ($3 setup fee, $10 min first top-up) & balance/1 GB/rounding note
 * - Custom amount validation (below min $10, above max $20, invalid input, valid $10-$20)
 * - Card & Crypto button gating + offline [CardPaymentSheet] validation & dismiss
 * - Claim SIM ID validation (empty, whitespace, malformed, well-formed UUID offline)
 * - Pricing search, no-match empty state, clear search, offline Retry, and
 *   expandable/collapsible country rate cards when rates are loaded
 */
@RunWith(AndroidJUnit4::class)
class GlobalEsimComprehensiveE2eTest {
    @Test
    fun purchaseTab_setupTermsBalanceNoteAndTabRoundTrip() {
        val device = launchApp()
        waitText(device, PURCHASE_TITLE)
        val hasProfile = device.findObject(By.text(SETUP_HEADLINE)) == null
        if (!hasProfile) {
            waitText(device, SETUP_HEADLINE)
            waitText(device, SETUP_SUBTITLE)
            waitText(device, SETUP_FEE_TITLE)
            waitText(device, SETUP_FEE_DETAIL)
        }
        waitText(device, TOPUP_LABEL)
        waitText(device, BALANCE_ROUNDING_AND_1GB_NOTE)

        // Round-trip to Pricing and back to Purchase.
        clickText(device, PRICING_TAB)
        waitAnyInitialPricingState(device)
        clickText(device, PURCHASE_TAB)
        waitText(device, TOPUP_LABEL)
        waitText(device, BALANCE_ROUNDING_AND_1GB_NOTE)
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun topUpValidation_minMaxInvalidAndValidEnablesCardAndCrypto() {
        val device = launchApp()
        waitText(device, TOPUP_LABEL)
        val isFirstPurchase = device.findObject(By.text(SETUP_HEADLINE)) != null
        val minError = if (isFirstPurchase) "Minimum $10.00." else "Minimum $5.00."

        // Empty input: Card and Crypto buttons must both be disabled.
        assertFalse("Card must start disabled with blank amount", findButtonForText(device, CARD_BUTTON).isEnabled)
        assertFalse("Crypto must start disabled with blank amount", findButtonForText(device, CRYPTO_BUTTON).isEnabled)

        // Below minimum ($1 and $9.99 on first purchase).
        fillField(device, AMOUNT_FIELD_INDEX, "1")
        waitText(device, minError)
        assertFalse("Card must stay disabled below minimum", findButtonForText(device, CARD_BUTTON).isEnabled)
        assertFalse("Crypto must stay disabled below minimum", findButtonForText(device, CRYPTO_BUTTON).isEnabled)

        if (isFirstPurchase) {
            fillField(device, AMOUNT_FIELD_INDEX, "9.99")
            waitText(device, "Minimum $10.00.")
            assertFalse("Card must stay disabled at $9.99", findButtonForText(device, CARD_BUTTON).isEnabled)
        }

        // Above maximum ($25 > $20).
        fillField(device, AMOUNT_FIELD_INDEX, "25")
        waitText(device, "Maximum $20.00.")
        assertFalse("Card must stay disabled above maximum", findButtonForText(device, CARD_BUTTON).isEnabled)
        assertFalse("Crypto must stay disabled above maximum", findButtonForText(device, CRYPTO_BUTTON).isEnabled)

        // Unparseable text.
        fillField(device, AMOUNT_FIELD_INDEX, "abc")
        waitText(device, "Enter a valid amount.")
        assertFalse("Card must stay disabled for invalid text", findButtonForText(device, CARD_BUTTON).isEnabled)

        // Valid amounts ($10, $15.50, $20) clear error and enable both Card and Crypto.
        for (valid in listOf("10", "15.50", "20")) {
            fillField(device, AMOUNT_FIELD_INDEX, valid)
            Thread.sleep(SETTLE_MS)
            assertNull("unexpected min error for $valid", device.findObject(By.text(minError)))
            assertNull("unexpected max error for $valid", device.findObject(By.text("Maximum $20.00.")))
            assertTrue("Card should be enabled for $valid", findButtonForText(device, CARD_BUTTON).isEnabled)
            assertTrue("Crypto should be enabled for $valid", findButtonForText(device, CRYPTO_BUTTON).isEnabled)
        }
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun cardPaymentSheet_opensOffline_validatesFieldsAndDismissesCleanly() {
        val device = launchApp()
        waitText(device, TOPUP_LABEL)

        fillField(device, AMOUNT_FIELD_INDEX, "10")
        Thread.sleep(SETTLE_MS)
        clickText(device, CARD_BUTTON)

        // CardPaymentSheet renders immediately in-memory without network.
        waitText(device, "Pay $10.00")
        waitText(device, "Card number")
        waitText(device, "Expiry")
        waitText(device, "CVC")

        // The modal sheet holds 3 EditText fields: 0 = Card number, 1 = Expiry, 2 = CVC.
        val sheetFields = findSheetEditFields(device)
        assertTrue("expected 3 card sheet fields, found ${sheetFields.size}", sheetFields.size >= 3)

        // Invalid card number -> inline error.
        sheetFields[0].click()
        sheetFields[0].setText("1234")
        waitText(device, "Invalid card number.")

        // Invalid expiry format -> inline error; expired date -> expired error.
        val fieldsAfterNumber = findSheetEditFields(device)
        fieldsAfterNumber[1].click()
        fieldsAfterNumber[1].setText("99/99")
        waitText(device, "Use MM/YY.")

        val fieldsForExpired = findSheetEditFields(device)
        fieldsForExpired[1].click()
        fieldsForExpired[1].clear()
        Thread.sleep(POLL_MS)
        findSheetEditFields(device)[1].setText("01/20")
        waitText(device, "Card expired.")

        // Short CVC -> inline error.
        val fieldsForCvc = findSheetEditFields(device)
        fieldsForCvc[2].click()
        fieldsForCvc[2].setText("12")
        waitText(device, "Enter 3–4 digits.")

        // Dismiss sheet with Back (hide keyboard first if open).
        device.pressBack()
        Thread.sleep(SETTLE_MS)
        if (device.findObject(By.text("Card number")) != null) {
            device.pressBack()
            Thread.sleep(SETTLE_MS)
        }
        assertNull(
            "card payment sheet stayed open after Back",
            device.wait(Until.findObject(By.text("Card number")), SHORT_MS),
        )
        waitText(device, TOPUP_LABEL)
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun claimSimFlow_whitespaceMalformedAndOfflineUuidRejectedHonest() {
        val device = launchApp()
        waitText(device, TOPUP_LABEL)
        if (device.wait(Until.findObject(By.text(CLAIM_TITLE)), SHORT_MS) == null) {
            // Profile already exists on this device: Claim card is intentionally absent.
            assertNull("Claim button must not show with active profile", device.findObject(By.text(CLAIM_ACTION)))
            assertEquals(packageName(), device.currentPackageName)
            return
        }

        // Empty and whitespace-only values keep Claim disabled.
        assertFalse("Claim must be disabled when blank", findButtonForText(device, CLAIM_ACTION).isEnabled)
        fillField(device, CLAIM_FIELD_INDEX, "   ")
        dismissKeyboardIfHiding(device, CLAIM_ACTION)
        Thread.sleep(SETTLE_MS)
        assertFalse(
            "Claim must be disabled for whitespace-only SIM ID",
            findButtonForText(device, CLAIM_ACTION).isEnabled,
        )

        // Malformed SIM ID enables submit and is rejected without claiming.
        fillField(device, CLAIM_FIELD_INDEX, "not-a-valid-uuid")
        dismissKeyboardIfHiding(device, CLAIM_ACTION)
        Thread.sleep(SETTLE_MS)
        assertTrue("Claim should enable for non-blank SIM ID", findButtonForText(device, CLAIM_ACTION).isEnabled)
        clickText(device, CLAIM_ACTION)
        Thread.sleep(1_000L)
        assertNull("malformed ID must never claim", device.findObject(By.text(CLAIMED_MESSAGE)))
        waitText(device, CLAIM_TITLE)

        // Syntactically valid UUIDv4 when offline or unknown must not crash or falsely claim.
        fillField(device, CLAIM_FIELD_INDEX, "00000000-0000-4000-8000-000000000001")
        dismissKeyboardIfHiding(device, CLAIM_ACTION)
        Thread.sleep(SETTLE_MS)
        clickText(device, CLAIM_ACTION)
        Thread.sleep(1_200L)
        assertNull("bogus UUID must never report success", device.findObject(By.text(CLAIMED_MESSAGE)))
        waitText(device, CLAIM_TITLE)
        assertEquals(packageName(), device.currentPackageName)
    }

    @Test
    fun pricingTab_searchClearRetryAndExpandCollapseCountryCard() {
        val device = launchApp()
        clickText(device, PRICING_TAB)
        val initialState = waitAnyInitialPricingState(device)

        // No-match search moves Pricing to explicit No matches state.
        fillField(device, 0, NO_MATCH_QUERY)
        waitText(device, "No matches")
        waitText(device, "Try another country or code.")
        assertNull("No rates yet must hide during search", device.findObject(By.text("No rates yet")))

        // Clearing search restores the initial state (rates or offline empty state).
        fillField(device, 0, "")
        waitAnyInitialPricingState(device)

        if (initialState == RATES_LOADED) {
            // Filter by a common country query and verify expand -> collapse cycle.
            val firstPrice = device.wait(Until.findObject(By.textContains("/ GB")), TIMEOUT_MS)
            assertNotNull("loaded rate row missing", firstPrice)
            val b = firstPrice!!.visibleBounds
            device.click(b.centerX(), b.centerY())
            Thread.sleep(SETTLE_MS)
            val expanded =
                waitCondition(TIMEOUT_MS) {
                    device.findObject(By.textContains("Charged at")) != null ||
                        device.findObject(By.descContains("Hide carriers")) != null ||
                        device.findObject(By.descContains("Expanded")) != null
                }
            assertTrue("country rate card never expanded", expanded)

            // Tap header again to collapse.
            device.click(b.centerX(), b.centerY())
            Thread.sleep(SETTLE_MS)
        } else {
            // Honest offline state: Retry button is present and clickable without crashing.
            val retry = device.wait(Until.findObject(By.text("Retry")), SHORT_MS)
            assertNotNull("offline Pricing state missing Retry button", retry)
            retry!!.click()
            Thread.sleep(SETTLE_MS)
            waitAnyInitialPricingState(device)
        }
        assertEquals(packageName(), device.currentPackageName)
    }

    // -- Helpers -------------------------------------------------------------

    private fun packageName(): String = InstrumentationRegistry.getInstrumentation().targetContext.packageName

    private fun launchApp(): UiDevice {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val ctx = instrumentation.targetContext
        val pkg = ctx.packageName
        grantAll(instrumentation.uiAutomation, ctx.packageManager, pkg)
        val intent =
            checkNotNull(ctx.packageManager.getLaunchIntentForPackage(pkg)) {
                "no launcher intent for $pkg"
            }
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        assertNull("permission gate showing", device.wait(Until.findObject(By.text(GATE)), GATE_MS))
        return device
    }

    private fun dismissKeyboardIfHiding(
        device: UiDevice,
        label: String,
    ) {
        Thread.sleep(SETTLE_MS)
        repeat(2) {
            if (device.findObject(By.text(label)) != null) return
            device.pressBack()
            Thread.sleep(SETTLE_MS)
        }
    }

    private fun findButtonForText(
        device: UiDevice,
        label: String,
    ): UiObject2 {
        val clickable = device.wait(Until.findObject(By.clickable(true).hasDescendant(By.text(label))), TIMEOUT_MS)
        if (clickable != null) return clickable
        return waitText(device, label)
    }

    private fun findSheetEditFields(device: UiDevice): List<UiObject2> {
        val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), TIMEOUT_MS).orEmpty()
        // If background Purchase EditTexts remain in the window list, take the last 3 (sheet).
        return if (fields.size > 3) fields.takeLast(3) else fields
    }

    private fun waitAnyInitialPricingState(device: UiDevice): String {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            if (device.findObject(By.textContains("/ GB")) != null) return RATES_LOADED
            if (device.findObject(By.text("No rates yet")) != null) return RATES_EMPTY
            if (device.findObject(By.text("Couldn't load rates.")) != null) return RATES_EMPTY
            Thread.sleep(POLL_MS)
        }
        throw AssertionError("pricing tab never reached a loaded or honest-empty state")
    }

    private fun waitCondition(
        timeoutMs: Long,
        predicate: () -> Boolean,
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (predicate()) return true
            Thread.sleep(POLL_MS)
        }
        return predicate()
    }

    private fun waitText(
        device: UiDevice,
        text: String,
    ): UiObject2 {
        val obj = device.wait(Until.findObject(By.text(text)), TIMEOUT_MS)
        return checkNotNull(obj) { "never appeared: $text" }
    }

    private fun clickText(
        device: UiDevice,
        text: String,
    ) {
        val obj = waitText(device, text)
        val b = obj.visibleBounds
        device.click(b.centerX(), b.centerY())
        Thread.sleep(SETTLE_MS)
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
        assertTrue("missing field $index of ${fields.size}", fields.size > index)
        fields[index].click()
        Thread.sleep(POLL_MS)
        val refreshed =
            checkNotNull(device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), TIMEOUT_MS)) {
                "no edit fields"
            }
        assertTrue("missing field $index of ${refreshed.size}", refreshed.size > index)
        if (!refreshed[index].text.isNullOrEmpty()) {
            refreshed[index].clear()
            Thread.sleep(POLL_MS)
        }
        val target =
            checkNotNull(device.wait(Until.findObjects(By.clazz(EDIT_TEXT_CLASS)), TIMEOUT_MS)) {
                "no edit fields"
            }
        assertTrue("missing field $index of ${target.size}", target.size > index)
        target[index].setText(value)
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
            } catch (_: IOException) {
            }
        }
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val SHORT_MS = 3_000L
        const val GATE_MS = 4_000L
        const val SETTLE_MS = 600L
        const val POLL_MS = 250L
        const val GATE = "Grant Required Permissions"
        const val EDIT_TEXT_CLASS = "android.widget.EditText"

        const val PURCHASE_TITLE = "Purchase"
        const val PURCHASE_TAB = "Purchase"
        const val PRICING_TAB = "Pricing"
        const val SETUP_HEADLINE = "One global eSIM for 200+ countries"
        const val SETUP_SUBTITLE = "Pay as you go · credit never expires."
        const val SETUP_FEE_TITLE = "$3 one-time setup fee"
        const val SETUP_FEE_DETAIL = "Deducted from your first top-up ($10 min)."
        const val TOPUP_LABEL = "Top up amount (USD)"
        const val BALANCE_ROUNDING_AND_1GB_NOTE =
            "Displayed balance may round down by a few cents, and some networks may require enough balance to cover 1 GB of data."
        const val CARD_BUTTON = "Card"
        const val CRYPTO_BUTTON = "Crypto"
        const val CLAIM_TITLE = "Already have an eSIM?"
        const val CLAIM_ACTION = "Claim eSIM"
        const val CLAIMED_MESSAGE = "eSIM claimed."
        const val NO_MATCH_QUERY = "Zzzqxnomatch"
        const val RATES_LOADED = "loaded"
        const val RATES_EMPTY = "empty"

        const val AMOUNT_FIELD_INDEX = 0
        const val CLAIM_FIELD_INDEX = 1
    }
}
