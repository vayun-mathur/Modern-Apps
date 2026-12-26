package com.vayunmathur.photos.ui

import android.app.UiAutomation
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.io.IOException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Photo detail journey: grants media plus ManageMedia, ensures a deterministic
 * photo exists, opens the gallery grid, taps a photo, and asserts the viewer
 * metadata and action controls are showing.
 */
@RunWith(AndroidJUnit4::class)
class PhotosDetailTest {

    private var seededUri: Uri? = null

    @After
    fun cleanup() {
        val uri = seededUri ?: return
        seededUri = null
        try {
            InstrumentationRegistry.getInstrumentation().targetContext.contentResolver.delete(uri, null, null)
        } catch (ignored: SecurityException) {
        }
    }

    @Test
    fun openPhoto_showsViewerDetail() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName

        grantAllRequestedPermissions(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        ensureAtLeastOneImage(targetContext)

        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)

        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
        assertNotNull(
            "gallery grid never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(GALLERY_LABEL)), CONTENT_TIMEOUT_MS),
        )
        val named = device.wait(Until.findObject(By.text(SEED_PHOTO_NAME)), TAP_TIMEOUT_MS)
        if (named != null) {
            named.click()
        } else {
            device.click(device.displayWidth / 2, device.displayHeight / 2)
        }
        assertNotNull(
            "photo viewer never opened; the tap did not land on a photo",
            device.wait(Until.findObject(By.textStartsWith(TAKEN_ON_PREFIX)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "viewer resolution metadata missing",
            device.wait(Until.findObject(By.textStartsWith("Resolution:")), TAP_TIMEOUT_MS),
        )
        assertNotNull(
            "viewer Edit button missing",
            device.wait(Until.findObject(By.desc("Edit")), TAP_TIMEOUT_MS),
        )
        assertNotNull(
            "viewer Share button missing",
            device.wait(Until.findObject(By.desc("Share")), TAP_TIMEOUT_MS),
        )
        assertNotNull(
            "viewer Delete button missing",
            device.wait(Until.findObject(By.desc("Delete")), TAP_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private fun ensureAtLeastOneImage(context: android.content.Context) {
        val resolver = context.contentResolver
        val count = resolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.IS_TRASHED} = 0",
            null,
            null,
        )?.use { it.count } ?: 0
        if (count > 0) return

        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, FALLBACK_SEED_NAME)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/E2eDetail")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return
        resolver.openOutputStream(uri)?.use { out ->
            Bitmap.createBitmap(240, 180, Bitmap.Config.ARGB_8888).apply {
                eraseColor(0xFF225588.toInt())
            }.compress(Bitmap.CompressFormat.JPEG, 90, out)
        }
        resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        seededUri = uri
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
            } catch (ignored: IOException) {
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 15_000L
        private const val GATE_TIMEOUT_MS = 5_000L
        private const val TAP_TIMEOUT_MS = 5_000L
        private const val GALLERY_LABEL = "Gallery"
        private const val SEED_PHOTO_NAME = "seed_photo_full.jpg"
        private const val FALLBACK_SEED_NAME = "e2e_detail_fallback.jpg"
        private const val TAKEN_ON_PREFIX = "Taken on:"
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"

        private val SPECIAL_ACCESS_COMMANDS = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
            "appops set %s MANAGE_MEDIA allow",
        )
    }
}
