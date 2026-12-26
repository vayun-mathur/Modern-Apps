package com.vayunmathur.wallet.ui

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import com.vayunmathur.wallet.domain.PassField
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Wallet .pkpass core journey: a minimal generated pass is imported through a
 * real VIEW intent, listed under its kind header, opened to its barcode detail,
 * and deleted (clearing both the Room row and the stored .pkpass file).
 */
@RunWith(AndroidJUnit4::class)
class WalletPkPassE2eTest {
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
    fun importGeneratedPkPassViaViewIntent_listDetailBarcode_delete() {
        val device = UiDevice.getInstance(instrumentation)

        // Start clean on the empty list: the baseline import effect is measured against.
        WalletE2eSupport.launchWallet(device, targetContext)
        WalletE2eSupport.waitText(device, WalletE2eSupport.EMPTY_LIST)

        // Import: publish a deterministic .pkpass and VIEW it in Wallet.
        // Keep logoText distinct from organizationName so the list headline
        // selector asserts the real rendered headline (not a fallback/org match).
        val bytes =
            WalletE2eSupport.buildPkPassZip(
                WalletE2eSupport.PassSpec(
                    kindKey = "boardingPass",
                    passTypeIdentifier = "pass.com.vayunmathur.e2e",
                    serialNumber = "E2E-2026-001",
                    organizationName = PASS_ORG,
                    description = PASS_DESCRIPTION,
                    logoText = PASS_LOGO_TEXT,
                    primaryFields = listOf(PassField("route", "Route", "SFO to LAX")),
                    barcodeFormat = "PKBarcodeFormatQR",
                    barcodeMessage = BARCODE_MESSAGE,
                ),
            )
        val uri =
            WalletE2eSupport.publishBytesToMediaStore(
                context = targetContext,
                displayName = "e2e-wallet-pass.pkpass",
                mimeType = WalletE2eSupport.PKPASS_MIME,
                bytes = bytes,
                trackedUris = trackedMediaUris,
            )
        WalletE2eSupport.startViewImport(targetContext, uri, WalletE2eSupport.PKPASS_MIME)

        // Effect 1: the pass is listed under its kind section with its headline and primary field.
        assertTrue(
            "imported pass never appeared in the list",
            WalletE2eSupport.pollUntil {
                device.findObject(By.text(WalletE2eSupport.KIND_BOARDING)) != null &&
                    device.findObject(By.text(PASS_LOGO_TEXT)) != null &&
                    device.findObject(By.text("Route: SFO to LAX")) != null
            },
        )
        val storedPass = WalletE2eSupport.storedPasses(targetContext).single()
        val storedFile = WalletE2eSupport.passFile(targetContext, storedPass)
        assertTrue("stored .pkpass file missing on disk", storedFile.exists())

        // Open detail: barcode semantics, payload text, and description are rendered.
        WalletE2eSupport.clickText(device, PASS_LOGO_TEXT)
        assertTrue(
            "pass detail never showed its barcode payload and description",
            WalletE2eSupport.pollUntil {
                device.findObject(By.text(BARCODE_TEXT)) != null &&
                    device.findObject(By.desc(BARCODE_QR_DESC)) != null &&
                    device.findObject(By.text(PASS_DESCRIPTION)) != null
            },
        )

        // Delete: detail action -> confirmation dialog -> row, file, and list entry gone.
        WalletE2eSupport.clickDesc(device, WalletE2eSupport.DELETE_DESC)
        WalletE2eSupport.waitText(device, WalletE2eSupport.DELETE_TITLE)
        WalletE2eSupport.waitText(
            device,
            "$PASS_DESCRIPTION will be removed, including its stored .pkpass file.",
        )
        WalletE2eSupport.clickText(device, WalletE2eSupport.DELETE_CONFIRM)
        assertTrue(
            "deleted pass is still listed or empty state did not return",
            WalletE2eSupport.pollUntil {
                device.findObject(By.text(PASS_LOGO_TEXT)) == null &&
                    device.findObject(By.text(WalletE2eSupport.EMPTY_LIST)) != null
            },
        )
        assertTrue(
            "deleted pass remained in Room or on disk",
            WalletE2eSupport.pollUntil {
                WalletE2eSupport.storedPasses(targetContext).isEmpty() && !storedFile.exists()
            },
        )
        assertFalse("stored .pkpass file should be removed", storedFile.exists())
        assertEquals(packageName, device.currentPackageName)
    }

    private companion object {
        const val PASS_ORG = "E2E Air"
        const val PASS_DESCRIPTION = "E2E Boarding Pass"
        const val PASS_LOGO_TEXT = "E2E Air 101"
        const val BARCODE_MESSAGE = "E2E-BARCODE-001"
        const val BARCODE_TEXT = "Barcode: $BARCODE_MESSAGE"
        const val BARCODE_QR_DESC = "QR code: $BARCODE_MESSAGE"
    }
}
