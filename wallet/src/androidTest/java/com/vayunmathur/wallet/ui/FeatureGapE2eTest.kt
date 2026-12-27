package com.vayunmathur.wallet.ui

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import com.vayunmathur.wallet.domain.PassField
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap E2E for Wallet: in-app document picker launch and pass share-out.
 *
 * Covers the two system-handoff user paths:
 * - Tapping the Add FAB launches the system document picker (or reports
 *   "No file picker available" inline if the image lacks one), and returning
 *   leaves Wallet intact on the empty list.
 * - Tapping Share on Pass Detail launches the system share chooser for the
 *   stored .pkpass bundle (or reports "Could not share pass" inline), and
 *   returning leaves Wallet on the detail screen where deletion still works.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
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
    fun pickerImport_addActionOpensSystemPicker_andBackReturnsToEmptyList() {
        val device = UiDevice.getInstance(instrumentation)
        WalletE2eSupport.launchWallet(device, targetContext)
        WalletE2eSupport.waitText(device, WalletE2eSupport.EMPTY_LIST)

        WalletE2eSupport.clickDesc(device, WalletE2eSupport.ADD_DESC)
        WalletE2eSupport.clickText(device, "Import .pkpass")

        // Wait for either an external document picker to take focus or the inline fallback.
        val handoffObserved =
            WalletE2eSupport.pollUntil(WalletE2eSupport.SHORT_TIMEOUT_MS) {
                device.currentPackageName != packageName ||
                    device.findObject(By.text(WalletE2eSupport.NO_PICKER)) != null
            }
        assertTrue("Add FAB neither opened a document picker nor reported unavailability", handoffObserved)

        if (device.currentPackageName != packageName) {
            assertNotEquals(packageName, device.currentPackageName)
            // Return from DocumentsUI without cancelling Wallet itself.
            for (attempt in 0 until 3) {
                if (device.currentPackageName == packageName) break
                device.pressBack()
                WalletE2eSupport.pollUntil(2_000L) { device.currentPackageName == packageName }
            }
        } else {
            WalletE2eSupport.waitText(device, WalletE2eSupport.NO_PICKER)
        }

        WalletE2eSupport.waitText(device, WalletE2eSupport.EMPTY_LIST)
        assertEquals(packageName, device.currentPackageName)
        assertTrue(
            "cancelling picker should not import any pass",
            WalletE2eSupport.storedPasses(targetContext).isEmpty(),
        )
    }

    @Test
    fun shareOut_fromPassDetail_opensSystemChooser_andBackReturnsToDetail() {
        val device = UiDevice.getInstance(instrumentation)
        WalletE2eSupport.launchWallet(device, targetContext)
        WalletE2eSupport.waitText(device, WalletE2eSupport.EMPTY_LIST)

        // Leave logoText blank so PassCard displays PASS_DESCRIPTION as its headline.
        val bytes =
            WalletE2eSupport.buildPkPassZip(
                WalletE2eSupport.PassSpec(
                    kindKey = "generic",
                    passTypeIdentifier = "pass.com.vayunmathur.e2e",
                    serialNumber = PASS_SERIAL,
                    organizationName = PASS_ORG,
                    description = PASS_DESCRIPTION,
                    logoText = "",
                    primaryFields = listOf(PassField("route", "Route", "SFO to LAX")),
                    barcodeFormat = "PKBarcodeFormatQR",
                    barcodeMessage = BARCODE_MESSAGE,
                ),
            )
        val uri =
            WalletE2eSupport.publishBytesToMediaStore(
                context = targetContext,
                displayName = PASS_FILE_NAME,
                mimeType = WalletE2eSupport.PKPASS_MIME,
                bytes = bytes,
                trackedUris = trackedMediaUris,
            )
        WalletE2eSupport.startViewImport(targetContext, uri, WalletE2eSupport.PKPASS_MIME)

        assertTrue(
            "imported pass never appeared in the list",
            WalletE2eSupport.pollUntil { device.findObject(By.text(PASS_DESCRIPTION)) != null },
        )
        WalletE2eSupport.clickText(device, PASS_DESCRIPTION)
        assertTrue(
            "pass detail never showed its barcode payload",
            WalletE2eSupport.pollUntil { device.findObject(By.text(BARCODE_TEXT)) != null },
        )

        WalletE2eSupport.clickDesc(device, WalletE2eSupport.SHARE_DESC)
        val shareObserved =
            WalletE2eSupport.pollUntil(WalletE2eSupport.SHORT_TIMEOUT_MS) {
                device.currentPackageName != packageName ||
                    device.findObject(By.text(WalletE2eSupport.SHARE_FAILED)) != null
            }
        assertTrue("Share action neither opened a system chooser nor reported failure", shareObserved)

        if (device.currentPackageName != packageName) {
            assertNotEquals(packageName, device.currentPackageName)
            for (attempt in 0 until 3) {
                if (device.currentPackageName == packageName) break
                device.pressBack()
                WalletE2eSupport.pollUntil(2_000L) { device.currentPackageName == packageName }
            }
        } else {
            WalletE2eSupport.waitText(device, WalletE2eSupport.SHARE_FAILED)
        }

        // Back on detail, then delete so the list returns cleanly to empty.
        assertTrue(
            "did not return to the pass detail after sharing",
            WalletE2eSupport.pollUntil { device.findObject(By.text(BARCODE_TEXT)) != null },
        )
        WalletE2eSupport.clickDesc(device, WalletE2eSupport.DELETE_DESC)
        WalletE2eSupport.waitText(device, WalletE2eSupport.DELETE_TITLE)
        WalletE2eSupport.clickText(device, WalletE2eSupport.DELETE_CONFIRM)
        assertTrue(
            "deleted pass is still listed",
            WalletE2eSupport.pollUntil {
                device.findObject(By.text(PASS_DESCRIPTION)) == null &&
                    device.findObject(By.text(WalletE2eSupport.EMPTY_LIST)) != null
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private companion object {
        const val PASS_ORG = "E2E Air"
        const val PASS_DESCRIPTION = "E2E Gap Pass"
        const val PASS_SERIAL = "E2E-GAP-001"
        const val PASS_FILE_NAME = "e2e-wallet-gap-pass.pkpass"
        const val BARCODE_MESSAGE = "E2E-BARCODE-GAP-001"
        const val BARCODE_TEXT = "Barcode: $BARCODE_MESSAGE"
    }
}
