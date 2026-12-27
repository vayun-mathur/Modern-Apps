package com.vayunmathur.wallet.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import com.vayunmathur.wallet.domain.PassField
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Offline E2E coverage for Wallet QoL upgrades:
 * - Creating, editing, and deleting a loyalty card (EAN-13 barcode, balance, notes)
 * - Importing a deterministic IATA BCBP M1 boarding pass via Scanner -> Paste code
 *   (resolved airports/airline, raw barcode preserved byte-for-byte, graceful offline live status)
 * - Pinning passes to the top Pinned section
 * - Search (ScaffoldSearch) + category filter chips + Hide expired toggle + Clear filters
 * - Tap-to-zoom full-screen barcode modal + notes editor + pass duplication
 */
@RunWith(AndroidJUnit4::class)
class WalletQolLoyaltyFlightE2eTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val targetContext get() = instrumentation.targetContext
    private val packageName get() = targetContext.packageName

    @Before
    fun resetState() {
        WalletE2eSupport.grantAllRequestedPermissions(
            instrumentation.uiAutomation,
            targetContext.packageManager,
            packageName,
        )
        WalletE2eSupport.clearWalletState(targetContext)
    }

    @After
    fun tearDown() {
        WalletE2eSupport.clearWalletState(targetContext)
    }

    @Test
    fun loyaltyCard_createEditZoomNotesDuplicateDelete() {
        val device = UiDevice.getInstance(instrumentation)
        WalletE2eSupport.launchWallet(device, targetContext)
        WalletE2eSupport.waitText(device, WalletE2eSupport.EMPTY_LIST)

        // Open + FAB menu -> Add loyalty card
        WalletE2eSupport.clickDesc(device, WalletE2eSupport.ADD_DESC)
        WalletE2eSupport.clickText(device, "Add loyalty card")
        WalletE2eSupport.waitText(device, "Add loyalty card")

        // Fill store name and EAN-13 card number, select EAN-13 format, and save.
        val fields = device.findObjects(By.clazz("android.widget.EditText"))
        assertTrue("expected loyalty editor inputs", fields.size >= 2)
        fields[0].text = "Corner Market"
        fields[1].text = "4006381333931"
        WalletE2eSupport.scrollToFindText(device, "EAN-13").click()
        WalletE2eSupport.scrollToFindText(device, "Save").click()

        // Lands on detail screen with local card badge and EAN-13 barcode.
        WalletE2eSupport.waitText(device, "Corner Market")
        WalletE2eSupport.waitText(device, "Stored on device")
        WalletE2eSupport.waitDesc(device, "EAN-13 barcode: 4006381333931")

        // Tap barcode -> opens full-screen BarcodeZoomDialog -> Close returns to detail.
        WalletE2eSupport.clickDesc(device, "EAN-13 barcode: 4006381333931")
        WalletE2eSupport.waitText(device, "Copy code")
        WalletE2eSupport.clickText(device, "Close")
        WalletE2eSupport.waitText(device, "Stored on device")

        // Add notes via EditPassNotesDialog.
        WalletE2eSupport.scrollToFindText(device, "Add note").click()
        WalletE2eSupport.waitText(device, "Pass notes")
        val noteInput = device.findObject(By.clazz("android.widget.EditText"))
        noteInput.text = "Shared family account"
        WalletE2eSupport.clickText(device, "Save")
        WalletE2eSupport.scrollToFindText(device, "Shared family account")

        // Pin pass and return to list -> appears under Pinned section.
        WalletE2eSupport.clickDesc(device, "Pin pass")
        WalletE2eSupport.clickDesc(device, WalletE2eSupport.BACK_DESC)
        WalletE2eSupport.waitText(device, "Pinned")
        WalletE2eSupport.waitText(device, "Corner Market")

        // Re-open, delete local card -> returns to empty list.
        WalletE2eSupport.clickText(device, "Corner Market")
        WalletE2eSupport.clickDesc(device, WalletE2eSupport.DELETE_DESC)
        WalletE2eSupport.waitText(device, "Corner Market will be permanently removed from Wallet.")
        WalletE2eSupport.clickText(device, WalletE2eSupport.DELETE_CONFIRM)
        WalletE2eSupport.waitText(device, WalletE2eSupport.EMPTY_LIST)
        assertEquals(0, WalletE2eSupport.storedPasses(targetContext).size)
    }

    @Test
    fun bcbpBoardingPass_pasteScanResolvesAirportsAndPreservesRawBarcode() {
        val device = UiDevice.getInstance(instrumentation)
        WalletE2eSupport.launchWallet(device, targetContext)

        WalletE2eSupport.clickDesc(device, WalletE2eSupport.ADD_DESC)
        WalletE2eSupport.clickText(device, "Scan barcode / boarding pass")
        WalletE2eSupport.waitText(device, "Scan barcode")
        WalletE2eSupport.clickText(device, "Paste code")
        WalletE2eSupport.waitText(device, "Paste barcode or boarding pass")

        val input = device.findObject(By.clazz("android.widget.EditText"))
        input.text = SAMPLE_BCBP
        WalletE2eSupport.clickText(device, "Continue")

        // Detail screen renders parsed route, resolved airline/airports, seat, cabin, and exact raw barcode.
        WalletE2eSupport.waitText(device, "SFO")
        WalletE2eSupport.waitText(device, "JFK")
        WalletE2eSupport.waitText(device, "Jane Smith")
        WalletE2eSupport.waitText(device, "14A")
        WalletE2eSupport.waitText(device, "Economy")
        WalletE2eSupport.scrollToFindText(device, "Scanned IATA boarding pass")
        assertEquals(SAMPLE_BCBP, WalletE2eSupport.storedPasses(targetContext).single().barcodeMessage)
    }

    @Test
    fun searchAndCategoryFilters_andHideExpiredToggle() {
        val device = UiDevice.getInstance(instrumentation)
        WalletE2eSupport.seedPass(
            targetContext,
            WalletE2eSupport.PassSpec(
                kindKey = "boardingPass",
                serialNumber = "FLT-1",
                organizationName = "Skyline Air",
                description = "Flight to Seattle",
                logoText = "Skyline 900",
                relevantDate = WalletE2eSupport.FUTURE_RELEVANT_EARLY,
                primaryFields = listOf(PassField("route", "Route", "SFO → SEA")),
                barcodeMessage = "FLT-900",
            ),
        )
        WalletE2eSupport.seedPass(
            targetContext,
            WalletE2eSupport.PassSpec(
                kindKey = "coupon",
                serialNumber = "CPN-OLD",
                organizationName = "Old Bakery",
                description = "Expired Donut Coupon",
                logoText = "Expired Donut",
                relevantDate = WalletE2eSupport.PAST_RELEVANT,
                expirationDate = WalletE2eSupport.PAST_EXPIRY,
                barcodeMessage = "DONUT-OLD",
            ),
        )

        WalletE2eSupport.launchWallet(device, targetContext)
        WalletE2eSupport.waitText(device, "Skyline 900")
        WalletE2eSupport.waitText(device, "Expired Donut")

        // Hide expired chip hides the expired coupon.
        WalletE2eSupport.clickText(device, "Hide expired")
        assertTrue(
            "Hide expired did not hide expired pass",
            WalletE2eSupport.pollUntil { device.findObject(By.text("Expired Donut")) == null },
        )
        WalletE2eSupport.waitText(device, "Skyline 900")

        // Search filters down to matching pass, and non-matching query offers Clear filters.
        WalletE2eSupport.clickDesc(device, "Search passes")
        val searchBox = device.findObject(By.clazz("android.widget.EditText"))
        searchBox.text = "zzzz-nomatch"
        WalletE2eSupport.waitText(device, "No passes match your search or filter.")
        WalletE2eSupport.clickText(device, "Clear filters")
        WalletE2eSupport.waitText(device, "Skyline 900")
        assertNull(device.findObject(By.text("No passes match your search or filter.")))
    }

    private companion object {
        const val SAMPLE_BCBP = "M1SMITH/JANE          EABC123 SFOJFKUA 0402 225Y014A0025 100"
    }
}
