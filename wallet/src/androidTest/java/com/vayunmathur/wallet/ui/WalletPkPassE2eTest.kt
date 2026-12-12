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
import androidx.test.uiautomator.Until
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Wallet .pkpass journey: a minimal generated pass is imported through a
 * real VIEW intent, listed, opened to its barcode detail, and deleted.
 *
 * The pass is generated in-test (a zip holding only pass.json, with a QR
 * barcode), published through MediaStore Downloads so the VIEW intent
 * carries a grantable content:// URI from outside the app's own
 * FileProvider authority (the only external sources
 * LaunchIntentContract accepts), and delivered to MainActivity exactly
 * as a file manager share would. No repository or ViewModel is touched
 * directly: list, detail and delete are all driven through the UI, and
 * each step asserts its effect (row appears, barcode text shows, row
 * disappears and the empty state returns).
 *
 * UiDevice polling, not compose-test: compose's Espresso idle-sync
 * reflects on hidden InputManager APIs that no longer exist on current
 * releases. Text polling works for Compose screens alike.
 */
@RunWith(AndroidJUnit4::class)
class WalletPkPassE2eTest {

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
    fun importGeneratedPkPassViaViewIntent_listDetailBarcode_delete() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAllRequestedPermissions(instrumentation.uiAutomation, targetContext.packageManager, packageName)

        // Start clean on the list: the empty state is the baseline the
        // import effect is measured against.
        val launch = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", launch)
        launch!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(launch)
        assertNotNull(
            "pass list never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(EMPTY_LIST)), CONTENT_TIMEOUT_MS),
        )

        // Import: publish the generated .pkpass and VIEW it in Wallet.
        val uri = publishPkPass()
        mediaUri = uri
        val view = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, PKPASS_MIME)
            setPackage(packageName)
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
        targetContext.startActivity(view)

        // Effect 1: the pass is listed under its organisation/description.
        assertTrue(
            "imported pass never appeared in the list",
            pollUntil(CONTENT_TIMEOUT_MS) {
                device.findObject(By.text(PASS_DESCRIPTION)) != null ||
                    device.findObject(By.text(PASS_ORG)) != null
            },
        )

        // Open detail: the barcode payload is rendered as text under the code.
        val row = device.findObject(By.text(PASS_DESCRIPTION))
            ?: device.findObject(By.text(PASS_ORG))
        assertNotNull(row)
        row!!.click()
        assertTrue(
            "pass detail never showed its barcode payload",
            pollUntil(CONTENT_TIMEOUT_MS) {
                device.findObject(By.text(BARCODE_TEXT)) != null
            },
        )

        // Delete: detail action -> confirmation dialog -> row gone.
        val deleteAction = device.wait(Until.findObject(By.desc(DELETE_PASS)), CONTENT_TIMEOUT_MS)
        assertNotNull("delete action missing on pass detail", deleteAction)
        deleteAction!!.click()
        assertNotNull(
            "delete confirmation never appeared",
            device.wait(Until.findObject(By.text(DELETE_TITLE)), CONTENT_TIMEOUT_MS),
        )
        device.findObject(By.text(DELETE_CONFIRM))!!.click()
        assertTrue(
            "deleted pass is still listed",
            pollUntil(CONTENT_TIMEOUT_MS) {
                device.findObject(By.text(PASS_DESCRIPTION)) == null &&
                    device.findObject(By.text(EMPTY_LIST)) != null
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    /** Builds the minimal .pkpass and publishes it via MediaStore Downloads. */
    private fun publishPkPass(): Uri {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val passJson = """
            {
              "formatVersion": 1,
              "passTypeIdentifier": "pass.com.vayunmathur.e2e",
              "serialNumber": "E2E-2026-001",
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
            put(MediaStore.Downloads.DISPLAY_NAME, "e2e-wallet-pass.pkpass")
            put(MediaStore.Downloads.MIME_TYPE, PKPASS_MIME)
            put(MediaStore.Downloads.RELATIVE_PATH, "Download")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        assertNotNull("MediaStore Downloads insert failed", uri)
        resolver.openOutputStream(uri!!)!!.use { it.write(zipBytes) }
        val publish = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
        resolver.update(uri, publish, null, null)
        return uri
    }

    private fun pollUntil(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val deadline = System.nanoTime() + timeoutMs * NANOS_PER_MS
        while (System.nanoTime() < deadline) {
            if (condition()) return true
            Thread.sleep(POLL_MS)
        }
        return condition()
    }

    private fun grantAllRequestedPermissions(
        uiAutomation: UiAutomation,
        packageManager: PackageManager,
        packageName: String,
    ) {
        val info = try {
            packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
        } catch (e: PackageManager.NameNotFoundException) {
            throw AssertionError("package $packageName not installed", e)
        }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $packageName $permission").close()
            } catch (ignored: SecurityException) {
                // Not headlessly grantable; the content assertions report it.
            } catch (ignored: IOException) {
                // Shell pipe failed; the content assertions report it.
            }
        }
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 20_000L
        private const val POLL_MS = 250L
        private const val NANOS_PER_MS = 1_000_000L
        private const val PKPASS_MIME = "application/vnd.apple.pkpass"

        private const val EMPTY_LIST = "No passes yet. Import a .pkpass file to add one."
        private const val PASS_ORG = "E2E Air"
        private const val PASS_DESCRIPTION = "E2E Boarding Pass"
        private const val BARCODE_MESSAGE = "E2E-BARCODE-001"
        private const val BARCODE_TEXT = "Barcode: $BARCODE_MESSAGE"
        private const val DELETE_PASS = "Delete pass"
        private const val DELETE_TITLE = "Delete pass?"
        private const val DELETE_CONFIRM = "Delete"
    }
}
