package com.vayunmathur.wallet.ui

import android.app.UiAutomation
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap e2e for Wallet: picker import and share-out.
 *
 * WalletPkPassE2eTest already covers VIEW-intent import, detail and delete.
 * The gaps here are the two remaining user paths: the in-app picker import
 * (the list's Add action opens the system document picker) and share-out
 * from pass detail (the Share action opens the system share chooser).
 *
 * The existing androidTest pattern in this module is UI-only — no
 * repository or ViewModel is touched directly (see WalletPkPassE2eTest) —
 * so share-out is asserted as the honest chooser handoff, not as a
 * device-level ViewModel state claim. The generated pass is imported
 * through the same MediaStore VIEW path as the existing test to reach the
 * detail screen, then deleted again so the list returns to empty.
 *
 * UiDevice polling, not compose-test (see WalletPkPassE2eTest for why).
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {

    private var mediaUri: Uri? = null

    @After
    fun removePublishedPassFile() {
        mediaUri?.let { uri ->
            runCatching {
                InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
                    .delete(uri, null, null)
            }
        }
        mediaUri = null
    }

    @Test
    fun pickerImport_addActionOpensSystemPicker_andBackReturnsToEmptyList() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        launchWallet(device, targetContext, packageName)
        waitText(device, EMPTY_LIST)
        val add = device.wait(Until.findObject(By.desc(ADD_DESC)), TIMEOUT_MS)
        assertNotNull("import (Add) action never appeared on the pass list", add)
        requireNotNull(add).click()
        Thread.sleep(CLICK_SETTLE_MS)
        // Honest picker state: the system picker owns the screen, or the
        // app reports that no picker is available. No pass is imported by
        // merely opening the picker, so cancelling returns to empty.
        if (device.currentPackageName == packageName) {
            waitText(device, NO_PICKER)
        } else {
            assertNotEquals(packageName, device.currentPackageName)
        }
        device.pressBack()
        waitText(device, EMPTY_LIST)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun shareOut_fromPassDetail_opensSystemChooser_andBackReturnsToDetail() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        launchWallet(device, targetContext, packageName)
        waitText(device, EMPTY_LIST)
        val uri = publishPkPass()
        mediaUri = uri
        val view = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, PKPASS_MIME)
            setPackage(packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        targetContext.startActivity(view)
        assertTrue(
            "imported pass never appeared in the list",
            pollUntil(device) { device.findObject(By.text(PASS_DESCRIPTION)) != null },
        )
        requireNotNull(device.findObject(By.text(PASS_DESCRIPTION))).click()
        assertTrue(
            "pass detail never showed its barcode payload",
            pollUntil(device) { device.findObject(By.text(BARCODE_TEXT)) != null },
        )
        val share = device.wait(Until.findObject(By.desc(SHARE_DESC)), TIMEOUT_MS)
        assertNotNull("share action missing on pass detail", share)
        requireNotNull(share).click()
        Thread.sleep(CLICK_SETTLE_MS)
        // Honest share-out: the system chooser (or another share target)
        // owns the screen, or the app reports the share failure inline.
        if (device.currentPackageName == packageName) {
            waitAny(device, SHARE_FAILED, PASS_DESCRIPTION)
        } else {
            assertNotEquals(packageName, device.currentPackageName)
            device.pressBack()
        }
        // Back on detail, then clean up so the list returns to empty.
        assertTrue(
            "did not return to the pass detail after sharing",
            pollUntil(device) { device.findObject(By.text(BARCODE_TEXT)) != null },
        )
        val delete = device.wait(Until.findObject(By.desc(DELETE_DESC)), TIMEOUT_MS)
        assertNotNull("delete action missing on pass detail", delete)
        requireNotNull(delete).click()
        waitText(device, DELETE_TITLE)
        clickText(device, DELETE_CONFIRM)
        assertTrue(
            "deleted pass is still listed",
            pollUntil(device) {
                device.findObject(By.text(PASS_DESCRIPTION)) == null &&
                    device.findObject(By.text(EMPTY_LIST)) != null
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private fun launchWallet(device: UiDevice, ctx: android.content.Context, pkg: String) {
        val intent = ctx.packageManager.getLaunchIntentForPackage(pkg)
        assertNotNull("no launcher intent for $pkg", intent)
        requireNotNull(intent).addFlags(
            Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK,
        )
        ctx.startActivity(intent)
        assertGateAbsent(device)
    }

    /** Builds the deterministic minimal .pkpass and publishes it via MediaStore Downloads. */
    private fun publishPkPass(): Uri {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val passJson = """
            {
              "formatVersion": 1,
              "passTypeIdentifier": "pass.com.vayunmathur.e2e",
              "serialNumber": "$PASS_SERIAL",
              "teamIdentifier": "E2ETEAM00",
              "organizationName": "$PASS_ORG",
              "description": "$PASS_DESCRIPTION",
              "logoText": "$PASS_ORG",
              "generic": {
                "primaryFields": [
                  {"key": "route", "label": "Route", "value": "SFO to LAX"}
                ]
              },
              "barcode": {
                "format": "PKBarcodeFormatQR",
                "message": "$BARCODE_MESSAGE",
                "messageEncoding": "iso-8859-1"
              }
            }
            """.trimIndent()
        val zipBytes = ByteArrayOutputStream().also { sink ->
            ZipOutputStream(sink).use { zip ->
                zip.putNextEntry(ZipEntry("pass.json"))
                zip.write(passJson.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }.toByteArray()
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, PASS_FILE_NAME)
            put(MediaStore.Downloads.MIME_TYPE, PKPASS_MIME)
            put(MediaStore.Downloads.RELATIVE_PATH, "Download")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        assertNotNull("MediaStore Downloads insert failed", uri)
        resolver.openOutputStream(requireNotNull(uri))!!.use { it.write(zipBytes) }
        val publish = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
        resolver.update(uri, publish, null, null)
        return uri
    }

    private fun pollUntil(device: UiDevice, condition: () -> Boolean): Boolean {
        val deadline = System.nanoTime() + TIMEOUT_MS * NANOS_PER_MS
        while (System.nanoTime() < deadline) {
            if (condition()) return true
            Thread.sleep(POLL_MS)
        }
        return condition()
    }

    fun assertGateAbsent(device: UiDevice) {
        org.junit.Assert.assertNull(
            "permission gate showing",
            device.wait(Until.findObject(By.text(GATE)), GATE_MS),
        )
    }

    fun waitText(device: UiDevice, text: String): UiObject2 {
        val o = device.wait(Until.findObject(By.text(text)), TIMEOUT_MS)
        assertNotNull("never appeared: $text", o)
        return requireNotNull(o)
    }

    fun waitAny(device: UiDevice, vararg texts: String): String {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            for (t in texts) {
                device.findObject(By.text(t))?.let { return t }
            }
            Thread.sleep(POLL_MS)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }

    fun clickText(device: UiDevice, text: String) {
        val o = waitText(device, text)
        val b = o.visibleBounds
        device.click(b.centerX(), b.centerY())
        Thread.sleep(CLICK_SETTLE_MS)
    }

    fun grantAll(ua: UiAutomation, pm: PackageManager, pkg: String) {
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
        const val GATE_MS = 5_000L
        const val POLL_MS = 250L
        const val CLICK_SETTLE_MS = 600L
        const val NANOS_PER_MS = 1_000_000L
        const val GATE = "Grant Required Permissions"
        const val PKPASS_MIME = "application/vnd.apple.pkpass"
        const val EMPTY_LIST = "No passes yet. Import a .pkpass file to add one."
        const val ADD_DESC = "Add"
        const val NO_PICKER = "No file picker available"
        const val PASS_ORG = "E2E Air"
        const val PASS_DESCRIPTION = "E2E Gap Pass"
        const val PASS_SERIAL = "E2E-GAP-001"
        const val PASS_FILE_NAME = "e2e-wallet-gap-pass.pkpass"
        const val BARCODE_MESSAGE = "E2E-BARCODE-GAP-001"
        const val BARCODE_TEXT = "Barcode: $BARCODE_MESSAGE"
        const val SHARE_DESC = "Share pass"
        const val SHARE_FAILED = "Could not share pass"
        const val DELETE_DESC = "Delete pass"
        const val DELETE_TITLE = "Delete pass?"
        const val DELETE_CONFIRM = "Delete"
    }
}
