package com.vayunmathur.wallet.ui

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import com.vayunmathur.wallet.data.WalletRepository
import com.vayunmathur.wallet.domain.PassField
import com.vayunmathur.wallet.intents.LaunchIntentContract
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Comprehensive offline E2E coverage for `:wallet` across all implemented user actions and states:
 * - Startup `Route.Loading` -> `Route.PassList` resolution (empty and seeded)
 * - All 5 `.pkpass` kinds (`BOARDING_PASS`, `EVENT_TICKET`, `STORE_CARD`, `COUPON`, `GENERIC`),
 *   grouped section headers, upcoming-first ordering, and expired pass indicators
 * - Import flows: `ACTION_VIEW` & `ACTION_SEND` (`application/vnd.apple.pkpass` &
 *   `application/octet-stream`), verified vs tampered manifest trust badges, duplicate
 *   `(passTypeIdentifier, serialNumber)` replacement, `barcodes[]` array fallback, and invalid/
 *   corrupt `.pkpass` error snackbars
 * - Pass Detail screen: header/org/description/dates, primary/secondary/auxiliary front fields
 *   ("Details") + back fields ("Back fields"), all 4 ZXing barcode formats (QR, Aztec, PDF417,
 *   Code 128), pass with no barcode, and back navigation
 * - `DeletePassDialog` (`Route.DeletePass`): Cancel preserves Room row & stored `.pkpass` file;
 *   Confirm removes both Room row & file and returns to empty list
 * - `LaunchIntentContract` & open-on-phone deep-link: opens existing pass, shows "Pass not found"
 *   for missing pass IDs, handles reactive pass deletion while on detail, and rejects invalid IDs
 *   and internal `FileProvider` URIs
 */
@RunWith(AndroidJUnit4::class)
class WalletComprehensiveE2eTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val targetContext get() = instrumentation.targetContext
    private val packageName get() = targetContext.packageName
    private val trackedMediaUris = mutableListOf<Uri>()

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
        WalletE2eSupport.cleanupMediaUris(targetContext, trackedMediaUris)
        WalletE2eSupport.clearWalletState(targetContext)
    }

    @Test
    fun startupEmptyState_resolvesLoadingToPassListWithImportFab() {
        val device = UiDevice.getInstance(instrumentation)
        WalletE2eSupport.launchWallet(device, targetContext)

        WalletE2eSupport.waitText(device, WalletE2eSupport.APP_TITLE)
        WalletE2eSupport.waitText(device, WalletE2eSupport.EMPTY_LIST)
        WalletE2eSupport.waitDesc(device, WalletE2eSupport.ADD_DESC)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun allFivePassKinds_groupedSectionsUpcomingBeforeExpired_andExpiredDetail() {
        val device = UiDevice.getInstance(instrumentation)

        // Seed all 5 pass kinds plus an expired boarding pass to verify grouping and ordering.
        WalletE2eSupport.seedPass(
            targetContext,
            WalletE2eSupport.PassSpec(
                kindKey = "boardingPass",
                serialNumber = "KIND-BP-UP",
                organizationName = "Skyline Air",
                description = "Upcoming Flight SFO to JFK",
                logoText = "Skyline 402",
                relevantDate = WalletE2eSupport.FUTURE_RELEVANT_EARLY,
                expirationDate = WalletE2eSupport.FUTURE_EXPIRY_EARLY,
                primaryFields = listOf(PassField("route", "Route", "SFO to JFK")),
                barcodeMessage = "BP-UP-402",
            ),
        )
        WalletE2eSupport.seedPass(
            targetContext,
            WalletE2eSupport.PassSpec(
                kindKey = "boardingPass",
                serialNumber = "KIND-BP-EXP",
                organizationName = "Legacy Air",
                description = "Expired Flight BOS to ORD",
                logoText = "Legacy 101",
                relevantDate = WalletE2eSupport.PAST_RELEVANT,
                expirationDate = WalletE2eSupport.PAST_EXPIRY,
                primaryFields = listOf(PassField("from", "From", "BOS")),
                barcodeMessage = "BP-EXP-101",
            ),
        )
        WalletE2eSupport.seedPass(
            targetContext,
            WalletE2eSupport.PassSpec(
                kindKey = "eventTicket",
                serialNumber = "KIND-EVT-1",
                organizationName = "Civic Symphony",
                description = "Opening Night Ticket",
                logoText = "Symphony Gala",
                relevantDate = WalletE2eSupport.FUTURE_RELEVANT_MID,
                primaryFields = listOf(PassField("seat", "Seat", "Row A12")),
                barcodeMessage = "EVT-A12",
            ),
        )
        WalletE2eSupport.seedPass(
            targetContext,
            WalletE2eSupport.PassSpec(
                kindKey = "storeCard",
                serialNumber = "KIND-STORE-1",
                organizationName = "Roastery Coffee",
                description = "Loyalty Card",
                logoText = "Roastery Rewards",
                relevantDate = WalletE2eSupport.FUTURE_RELEVANT_LATE,
                primaryFields = listOf(PassField("tier", "Tier", "Gold")),
                barcodeMessage = "LOYALTY-GOLD",
            ),
        )
        WalletE2eSupport.seedPass(
            targetContext,
            WalletE2eSupport.PassSpec(
                kindKey = "coupon",
                serialNumber = "KIND-COUPON-1",
                organizationName = "Corner Bookshop",
                description = "Summer Reading Discount",
                logoText = "Bookshop 20% Off",
                relevantDate = "2099-09-01T10:00:00Z",
                primaryFields = listOf(PassField("offer", "Offer", "20% Off")),
                barcodeMessage = "COUPON-20",
            ),
        )
        WalletE2eSupport.seedPass(
            targetContext,
            WalletE2eSupport.PassSpec(
                kindKey = "generic",
                serialNumber = "KIND-GEN-1",
                organizationName = "Metro Library",
                description = "Library Membership ID",
                logoText = "City Library ID",
                primaryFields = listOf(PassField("member", "Card", "LIB-4092")),
                barcodeMessage = "LIB-4092",
            ),
        )

        WalletE2eSupport.launchWallet(device, targetContext)

        // Startup resolves directly to populated PassList (no empty prompt).
        WalletE2eSupport.waitText(device, WalletE2eSupport.KIND_BOARDING)
        assertNull(
            "empty list text should not show when passes are seeded",
            device.findObject(By.text(WalletE2eSupport.EMPTY_LIST)),
        )

        // Upcoming boarding pass must appear strictly above the expired boarding pass.
        val upcomingCard = WalletE2eSupport.waitText(device, "Skyline 402")
        val expiredCard = WalletE2eSupport.waitText(device, "Legacy 101")
        assertTrue(
            "upcoming pass (${upcomingCard.visibleBounds.top}) should appear above expired pass " +
                "(${expiredCard.visibleBounds.top})",
            upcomingCard.visibleBounds.top < expiredCard.visibleBounds.top,
        )
        WalletE2eSupport.waitText(device, "Route: SFO to JFK")
        WalletE2eSupport.waitText(device, WalletE2eSupport.EXPIRED_LABEL)

        // Verify the remaining 4 kind headers and pass cards in deterministic top-to-bottom order.
        WalletE2eSupport.scrollToFindText(device, WalletE2eSupport.KIND_EVENT)
        WalletE2eSupport.scrollToFindText(device, "Symphony Gala")
        WalletE2eSupport.scrollToFindText(device, "Seat: Row A12")

        WalletE2eSupport.scrollToFindText(device, WalletE2eSupport.KIND_STORE)
        WalletE2eSupport.scrollToFindText(device, "Roastery Rewards")
        WalletE2eSupport.scrollToFindText(device, "Tier: Gold")

        WalletE2eSupport.scrollToFindText(device, WalletE2eSupport.KIND_COUPON)
        WalletE2eSupport.scrollToFindText(device, "Bookshop 20% Off")
        WalletE2eSupport.scrollToFindText(device, "Offer: 20% Off")

        WalletE2eSupport.scrollToFindText(device, WalletE2eSupport.KIND_GENERIC)
        WalletE2eSupport.scrollToFindText(device, "City Library ID")
        WalletE2eSupport.scrollToFindText(device, "Card: LIB-4092")

        // Open the expired pass detail and verify expired badge + dates + back navigation.
        WalletE2eSupport.scrollToTop(device)
        WalletE2eSupport.clickText(device, "Legacy 101")
        WalletE2eSupport.waitText(device, WalletE2eSupport.EXPIRED_LABEL)
        WalletE2eSupport.waitText(device, "Relevant: ${WalletE2eSupport.PAST_RELEVANT}")
        WalletE2eSupport.waitText(device, "Expires: ${WalletE2eSupport.PAST_EXPIRY}")

        WalletE2eSupport.clickDesc(device, WalletE2eSupport.BACK_DESC)
        WalletE2eSupport.waitText(device, WalletE2eSupport.KIND_BOARDING)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun importFlows_viewAndSend_verifiedVsTampered_duplicateReplace_andInvalidErrors() {
        val device = UiDevice.getInstance(instrumentation)
        WalletE2eSupport.launchWallet(device, targetContext)
        WalletE2eSupport.waitText(device, WalletE2eSupport.EMPTY_LIST)

        // 1. ACTION_VIEW (application/vnd.apple.pkpass) with valid SHA-1 manifest + signature.
        val verifiedBytes =
            WalletE2eSupport.buildPkPassZip(
                WalletE2eSupport.PassSpec(
                    kindKey = "boardingPass",
                    passTypeIdentifier = "pass.com.vayunmathur.e2e.import",
                    serialNumber = "DUP-SERIAL-1",
                    organizationName = "Northstar Air",
                    description = "Northstar Flight 7",
                    logoText = "Northstar 7",
                    primaryFields = listOf(PassField("gate", "Gate", "A1")),
                    barcodeFormat = "PKBarcodeFormatQR",
                    barcodeMessage = "NS7-GATE-A1",
                    manifestMode = WalletE2eSupport.ManifestMode.VERIFIED,
                ),
            )
        val verifiedUri =
            WalletE2eSupport.publishBytesToMediaStore(
                targetContext,
                "e2e-verified.pkpass",
                WalletE2eSupport.PKPASS_MIME,
                verifiedBytes,
                trackedMediaUris,
            )
        WalletE2eSupport.startViewImport(targetContext, verifiedUri, WalletE2eSupport.PKPASS_MIME)

        assertTrue(
            "verified pass did not appear after ACTION_VIEW import",
            WalletE2eSupport.pollUntil {
                device.findObject(By.text("Northstar 7")) != null &&
                    device.findObject(By.text("Gate: A1")) != null
            },
        )
        assertEquals(1, WalletE2eSupport.storedPasses(targetContext).size)

        WalletE2eSupport.clickText(device, "Northstar 7")
        WalletE2eSupport.waitText(device, WalletE2eSupport.TRUST_VERIFIED)
        WalletE2eSupport.scrollToFindText(device, "A1")
        WalletE2eSupport.clickDesc(device, WalletE2eSupport.BACK_DESC)
        WalletE2eSupport.waitText(device, "Northstar 7")

        // 2. ACTION_SEND (application/octet-stream) with the SAME (passTypeIdentifier, serialNumber)
        // and a tampered manifest -> must replace the existing row (no duplicate) and flip trust badge.
        val tamperedReplacementBytes =
            WalletE2eSupport.buildPkPassZip(
                WalletE2eSupport.PassSpec(
                    kindKey = "boardingPass",
                    passTypeIdentifier = "pass.com.vayunmathur.e2e.import",
                    serialNumber = "DUP-SERIAL-1",
                    organizationName = "Northstar Air",
                    description = "Northstar Flight 7 Updated",
                    logoText = "Northstar 7",
                    primaryFields = listOf(PassField("gate", "Gate", "B22")),
                    barcodeFormat = "PKBarcodeFormatQR",
                    barcodeMessage = "NS7-GATE-B22",
                    manifestMode = WalletE2eSupport.ManifestMode.TAMPERED,
                ),
            )
        val tamperedUri =
            WalletE2eSupport.publishBytesToMediaStore(
                targetContext,
                "e2e-tampered-update.pkpass",
                WalletE2eSupport.OCTET_STREAM_MIME,
                tamperedReplacementBytes,
                trackedMediaUris,
            )
        WalletE2eSupport.startSendImport(targetContext, tamperedUri, WalletE2eSupport.OCTET_STREAM_MIME)

        assertTrue(
            "duplicate re-import did not update the pass in place",
            WalletE2eSupport.pollUntil {
                device.findObject(By.text("Gate: B22")) != null &&
                    WalletE2eSupport.storedPasses(targetContext).size == 1
            },
        )
        WalletE2eSupport.clickText(device, "Northstar 7")
        WalletE2eSupport.waitText(device, WalletE2eSupport.TRUST_UNVERIFIED)
        WalletE2eSupport.waitText(device, "Northstar Flight 7 Updated")
        WalletE2eSupport.clickDesc(device, WalletE2eSupport.BACK_DESC)
        WalletE2eSupport.waitText(device, "Northstar 7")

        // 3. ACTION_SEND (application/vnd.apple.pkpass) with a distinct pass using barcodes[].
        val secondPassBytes =
            WalletE2eSupport.buildPkPassZip(
                WalletE2eSupport.PassSpec(
                    kindKey = "storeCard",
                    passTypeIdentifier = "pass.com.vayunmathur.e2e.import",
                    serialNumber = "SEND-SERIAL-2",
                    organizationName = "Harbor Market",
                    description = "Harbor Member Card",
                    logoText = "Harbor Card",
                    barcodeFormat = "PKBarcodeFormatAztec",
                    barcodeMessage = "HARBOR-99",
                    useBarcodesArray = true,
                ),
            )
        val secondUri =
            WalletE2eSupport.publishBytesToMediaStore(
                targetContext,
                "e2e-send-second.pkpass",
                WalletE2eSupport.PKPASS_MIME,
                secondPassBytes,
                trackedMediaUris,
            )
        WalletE2eSupport.startSendImport(targetContext, secondUri, WalletE2eSupport.PKPASS_MIME)

        assertTrue(
            "second pass imported via ACTION_SEND never appeared",
            WalletE2eSupport.pollUntil {
                device.findObject(By.text("Harbor Card")) != null &&
                    WalletE2eSupport.storedPasses(targetContext).size == 2
            },
        )

        // 4. Corrupt non-ZIP payload -> user-facing invalid bundle snackbar, count unchanged.
        val corruptUri =
            WalletE2eSupport.publishBytesToMediaStore(
                targetContext,
                "e2e-corrupt.pkpass",
                WalletE2eSupport.PKPASS_MIME,
                "not a zip archive at all".encodeToByteArray(),
                trackedMediaUris,
            )
        WalletE2eSupport.startViewImport(targetContext, corruptUri, WalletE2eSupport.PKPASS_MIME)
        WalletE2eSupport.waitText(device, WalletE2eSupport.ERROR_INVALID_BUNDLE)
        assertEquals(2, WalletE2eSupport.storedPasses(targetContext).size)

        // 5. Valid ZIP without pass.json -> readable pass.json error snackbar, count unchanged.
        val missingJsonZip = WalletE2eSupport.zipEntries(mapOf("readme.txt" to "hello".encodeToByteArray()))
        val missingJsonUri =
            WalletE2eSupport.publishBytesToMediaStore(
                targetContext,
                "e2e-missing-json.pkpass",
                WalletE2eSupport.OCTET_STREAM_MIME,
                missingJsonZip,
                trackedMediaUris,
            )
        WalletE2eSupport.startViewImport(
            context = targetContext,
            uri = missingJsonUri,
            mimeType = WalletE2eSupport.OCTET_STREAM_MIME,
            explicitActivity = true,
        )
        WalletE2eSupport.waitText(device, WalletE2eSupport.ERROR_NO_PASS_JSON)
        assertEquals(2, WalletE2eSupport.storedPasses(targetContext).size)
    }

    @Test
    fun passDetail_allFieldGroups_andAllFourBarcodeFormatsPlusNoBarcode() {
        val device = UiDevice.getInstance(instrumentation)

        // Seed 5 passes in deterministic relevantDate order: QR (with full fields), Aztec, PDF417,
        // Code 128, and a pass with no barcode.
        WalletE2eSupport.seedPass(
            targetContext,
            WalletE2eSupport.PassSpec(
                kindKey = "generic",
                serialNumber = "BC-QR",
                organizationName = "Atlas Transit",
                description = "Full Details QR Pass",
                logoText = "Atlas QR Pass",
                relevantDate = "2099-01-10T08:00:00Z",
                expirationDate = "2099-01-11T08:00:00Z",
                primaryFields = listOf(PassField("dest", "Destination", "Zurich HB")),
                secondaryFields = listOf(PassField("coach", "Coach", "Car 4")),
                auxiliaryFields = listOf(PassField("class", "Class", "First")),
                backFields = listOf(PassField("terms", "Terms", "Valid for single journey")),
                barcodeFormat = "PKBarcodeFormatQR",
                barcodeMessage = "QR-PAYLOAD-100",
                manifestMode = WalletE2eSupport.ManifestMode.VERIFIED,
            ),
        )
        WalletE2eSupport.seedPass(
            targetContext,
            WalletE2eSupport.PassSpec(
                kindKey = "generic",
                serialNumber = "BC-AZTEC",
                organizationName = "Rail Express",
                description = "Aztec Pass",
                logoText = "Aztec Format Pass",
                relevantDate = "2099-02-10T08:00:00Z",
                barcodeFormat = "PKBarcodeFormatAztec",
                barcodeMessage = "AZTEC-PAYLOAD-200",
                useBarcodesArray = true,
            ),
        )
        WalletE2eSupport.seedPass(
            targetContext,
            WalletE2eSupport.PassSpec(
                kindKey = "generic",
                serialNumber = "BC-PDF417",
                organizationName = "Metro Air",
                description = "PDF417 Pass",
                logoText = "PDF417 Format Pass",
                relevantDate = "2099-03-10T08:00:00Z",
                barcodeFormat = "PKBarcodeFormatPDF417",
                barcodeMessage = "PDF417-PAYLOAD-300",
            ),
        )
        WalletE2eSupport.seedPass(
            targetContext,
            WalletE2eSupport.PassSpec(
                kindKey = "generic",
                serialNumber = "BC-CODE128",
                organizationName = "Loyalty Plus",
                description = "Code 128 Pass",
                logoText = "Code128 Format Pass",
                relevantDate = "2099-04-10T08:00:00Z",
                barcodeFormat = "PKBarcodeFormatCode128",
                barcodeMessage = "CODE128-400",
            ),
        )
        WalletE2eSupport.seedPass(
            targetContext,
            WalletE2eSupport.PassSpec(
                kindKey = "generic",
                serialNumber = "BC-NONE",
                organizationName = "Club Plain",
                description = "Barcode-Free Membership",
                logoText = "No Barcode Pass",
                relevantDate = "2099-05-10T08:00:00Z",
                barcodeFormat = null,
                barcodeMessage = null,
            ),
        )

        WalletE2eSupport.launchWallet(device, targetContext)

        // 1. QR pass + all front/back field groups + dates + verified manifest badge.
        WalletE2eSupport.clickText(device, "Atlas QR Pass")
        WalletE2eSupport.waitText(device, "Atlas Transit")
        WalletE2eSupport.waitText(device, "Full Details QR Pass")
        WalletE2eSupport.waitText(device, WalletE2eSupport.TRUST_VERIFIED)
        WalletE2eSupport.waitText(device, "Relevant: 2099-01-10T08:00:00Z")
        WalletE2eSupport.waitText(device, "Expires: 2099-01-11T08:00:00Z")
        WalletE2eSupport.waitDesc(device, "QR code: QR-PAYLOAD-100")
        WalletE2eSupport.waitText(device, "Barcode: QR-PAYLOAD-100")

        WalletE2eSupport.scrollToFindText(device, WalletE2eSupport.DETAILS_HEADER)
        WalletE2eSupport.scrollToFindText(device, "Zurich HB")
        WalletE2eSupport.scrollToFindText(device, "Destination")
        WalletE2eSupport.scrollToFindText(device, "Car 4")
        WalletE2eSupport.scrollToFindText(device, "Coach")
        WalletE2eSupport.scrollToFindText(device, "First")
        WalletE2eSupport.scrollToFindText(device, "Class")
        WalletE2eSupport.scrollToFindText(device, WalletE2eSupport.BACK_FIELDS_HEADER)
        WalletE2eSupport.scrollToFindText(device, "Valid for single journey")
        WalletE2eSupport.scrollToFindText(device, "Terms")
        WalletE2eSupport.clickDesc(device, WalletE2eSupport.BACK_DESC)
        WalletE2eSupport.waitText(device, WalletE2eSupport.KIND_GENERIC)

        // 2. Aztec barcode (via barcodes[] array).
        WalletE2eSupport.scrollToFindText(device, "Aztec Format Pass").click()
        WalletE2eSupport.waitDesc(device, "Aztec barcode: AZTEC-PAYLOAD-200")
        WalletE2eSupport.waitText(device, "Barcode: AZTEC-PAYLOAD-200")
        WalletE2eSupport.clickDesc(device, WalletE2eSupport.BACK_DESC)
        WalletE2eSupport.waitText(device, WalletE2eSupport.KIND_GENERIC)

        // 3. PDF417 barcode.
        WalletE2eSupport.scrollToFindText(device, "PDF417 Format Pass").click()
        WalletE2eSupport.waitDesc(device, "PDF417 barcode: PDF417-PAYLOAD-300")
        WalletE2eSupport.waitText(device, "Barcode: PDF417-PAYLOAD-300")
        WalletE2eSupport.clickDesc(device, WalletE2eSupport.BACK_DESC)
        WalletE2eSupport.waitText(device, WalletE2eSupport.KIND_GENERIC)

        // 4. Code 128 barcode.
        WalletE2eSupport.scrollToFindText(device, "Code128 Format Pass").click()
        WalletE2eSupport.waitDesc(device, "Code 128 barcode: CODE128-400")
        WalletE2eSupport.waitText(device, "Barcode: CODE128-400")
        WalletE2eSupport.clickDesc(device, WalletE2eSupport.BACK_DESC)
        WalletE2eSupport.waitText(device, WalletE2eSupport.KIND_GENERIC)

        // 5. No-barcode pass renders cleanly without any barcode caption.
        WalletE2eSupport.scrollToFindText(device, "No Barcode Pass").click()
        WalletE2eSupport.waitText(device, "Club Plain")
        WalletE2eSupport.waitText(device, "Barcode-Free Membership")
        assertNull(
            "pass without barcode should not render a Barcode caption",
            device.findObject(By.textContains("Barcode:")),
        )
        WalletE2eSupport.clickDesc(device, WalletE2eSupport.BACK_DESC)
        WalletE2eSupport.waitText(device, WalletE2eSupport.KIND_GENERIC)
    }

    @Test
    fun deletePassDialog_cancelPreservesDbAndFile_confirmDeletesDbAndFile() {
        val device = UiDevice.getInstance(instrumentation)
        val pass =
            WalletE2eSupport.seedPass(
                targetContext,
                WalletE2eSupport.PassSpec(
                    kindKey = "eventTicket",
                    serialNumber = "DEL-DIALOG-1",
                    organizationName = "Festival Arena",
                    description = "Main Stage Pass",
                    logoText = "Main Stage",
                    barcodeFormat = "PKBarcodeFormatQR",
                    barcodeMessage = "STAGE-DEL-01",
                ),
            )
        val fileOnDisk = WalletE2eSupport.passFile(targetContext, pass)
        assertTrue("seeded .pkpass file must exist on disk", fileOnDisk.exists())

        WalletE2eSupport.launchWallet(device, targetContext)
        WalletE2eSupport.clickText(device, "Main Stage")
        WalletE2eSupport.waitText(device, "Barcode: STAGE-DEL-01")

        // Open DeletePassDialog and tap Cancel -> dialog closes, stays on Detail, DB & file intact.
        WalletE2eSupport.clickDesc(device, WalletE2eSupport.DELETE_DESC)
        WalletE2eSupport.waitText(device, WalletE2eSupport.DELETE_TITLE)
        WalletE2eSupport.waitText(
            device,
            "Main Stage Pass will be removed, including its stored .pkpass file.",
        )
        WalletE2eSupport.clickText(device, WalletE2eSupport.DELETE_CANCEL)

        assertTrue(
            "Cancel did not dismiss DeletePassDialog or left detail screen",
            WalletE2eSupport.pollUntil {
                device.findObject(By.text(WalletE2eSupport.DELETE_TITLE)) == null &&
                    device.findObject(By.text("Barcode: STAGE-DEL-01")) != null
            },
        )
        assertEquals(1, WalletE2eSupport.storedPasses(targetContext).size)
        assertTrue("Cancel must not delete the stored .pkpass file", fileOnDisk.exists())

        // Open DeletePassDialog again and tap Confirm ("Delete") -> removes row, file, and shows empty list.
        WalletE2eSupport.clickDesc(device, WalletE2eSupport.DELETE_DESC)
        WalletE2eSupport.waitText(device, WalletE2eSupport.DELETE_TITLE)
        WalletE2eSupport.clickText(device, WalletE2eSupport.DELETE_CONFIRM)

        assertTrue(
            "Confirm delete did not return to empty list",
            WalletE2eSupport.pollUntil {
                device.findObject(By.text("Main Stage")) == null &&
                    device.findObject(By.text(WalletE2eSupport.EMPTY_LIST)) != null
            },
        )
        assertTrue(
            "Confirm delete did not clear Room row and stored .pkpass file",
            WalletE2eSupport.pollUntil {
                WalletE2eSupport.storedPasses(targetContext).isEmpty() && !fileOnDisk.exists()
            },
        )
        assertFalse("stored .pkpass file must be removed after Confirm", fileOnDisk.exists())
    }

    @Test
    fun openOnPhoneDeepLink_andLaunchIntentContractValidation_andReactiveNotFound() {
        val device = UiDevice.getInstance(instrumentation)
        val pass =
            WalletE2eSupport.seedPass(
                targetContext,
                WalletE2eSupport.PassSpec(
                    kindKey = "boardingPass",
                    passTypeIdentifier = "pass.com.vayunmathur.e2e.deeplink",
                    serialNumber = "DL-001",
                    organizationName = "DeepLink Air",
                    description = "Watch Handoff Flight",
                    logoText = "DeepLink 88",
                    barcodeFormat = "PKBarcodeFormatQR",
                    barcodeMessage = "DL-QR-88",
                ),
            )

        // 1. Valid open-on-phone pass ID resolves Route.Loading -> PassDetail automatically.
        WalletE2eSupport.startOpenOnPhone(targetContext, pass.id, clearTask = true)
        WalletE2eSupport.waitText(device, "Watch Handoff Flight")
        WalletE2eSupport.waitText(device, "Barcode: DL-QR-88")

        // 2. Deleting the underlying row while on PassDetail triggers the PassDetailScreen null state
        // ("Pass not found" with Share/Delete hidden) and allows navigating back cleanly.
        runBlocking { WalletRepository.get(targetContext).deletePass(pass.id) }
        WalletE2eSupport.waitText(device, WalletE2eSupport.PASS_NOT_FOUND)
        assertTrue(
            "Delete and Share actions should be hidden when pass is not found",
            WalletE2eSupport.pollUntil(WalletE2eSupport.SHORT_TIMEOUT_MS) {
                device.findObject(By.desc(WalletE2eSupport.DELETE_DESC)) == null &&
                    device.findObject(By.desc(WalletE2eSupport.SHARE_DESC)) == null
            },
        )
        WalletE2eSupport.clickDesc(device, WalletE2eSupport.BACK_DESC)
        WalletE2eSupport.waitText(device, WalletE2eSupport.EMPTY_LIST)

        // 3. Re-seed one pass, then send a missing open-on-phone ID -> shows "Pass not found" snackbar
        // and keeps Wallet on PassList.
        val survivor =
            WalletE2eSupport.seedPass(
                targetContext,
                WalletE2eSupport.PassSpec(
                    kindKey = "generic",
                    serialNumber = "SURVIVOR-1",
                    organizationName = "Safe Keep",
                    description = "Surviving Pass",
                    logoText = "Surviving Card",
                    barcodeMessage = "KEEP-1",
                ),
            )
        WalletE2eSupport.waitText(device, "Surviving Card")
        WalletE2eSupport.startOpenOnPhone(targetContext, "pass.com.vayunmathur.e2e:DOES-NOT-EXIST")
        WalletE2eSupport.waitText(device, WalletE2eSupport.PASS_NOT_FOUND)
        WalletE2eSupport.waitText(device, "Surviving Card")

        // 4. Invalid control-char pass ID and self FileProvider URI are rejected safely by
        // LaunchIntentContract without crashing or modifying stored passes.
        WalletE2eSupport.startOpenOnPhone(targetContext, "bad\ncontrol-id")
        val selfProviderUri = Uri.parse("content://${LaunchIntentContract.FILE_PROVIDER_AUTHORITY}/passes/self.pkpass")
        WalletE2eSupport.startViewImport(
            context = targetContext,
            uri = selfProviderUri,
            mimeType = WalletE2eSupport.PKPASS_MIME,
            explicitActivity = true,
        )
        assertTrue(
            "Wallet should remain stable on PassList after rejected intents",
            WalletE2eSupport.pollUntil(WalletE2eSupport.SHORT_TIMEOUT_MS) {
                device.currentPackageName == packageName &&
                    device.findObject(By.text("Surviving Card")) != null
            },
        )
        assertEquals(listOf(survivor.id), WalletE2eSupport.storedPasses(targetContext).map { it.id })
    }
}
