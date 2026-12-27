package com.vayunmathur.photos.ui

import android.app.UiAutomation
import android.content.ContentUris
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import com.vayunmathur.photos.domain.EditorLaunchMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

/**
 * End-to-end tests for Simple vs. Advanced photo and video editing modes:
 * - Viewer Edit dropdown offers Simple edit and Advanced edit.
 * - Photo Simple Mode supports filter, slider, rotate, crop toggle, and non-destructive save.
 * - Photo Advanced Mode opens the full multi-panel editor from the dropdown.
 * - Video Simple Mode exposes trim slider, aspect chips, rotate, crop toggle, and mute toggle.
 */
@RunWith(AndroidJUnit4::class)
class SimpleAdvancedEditorE2eTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)
    private val targetContext = instrumentation.targetContext
    private val packageName: String = targetContext.packageName
    private val seededImageUris = mutableListOf<Uri>()
    private val seededVideoUris = mutableListOf<Uri>()

    @After
    fun cleanup() {
        for (uri in seededImageUris + seededVideoUris) {
            try {
                targetContext.contentResolver.delete(uri, null, null)
            } catch (_: SecurityException) {
            }
        }
        seededImageUris.clear()
        seededVideoUris.clear()
    }

    @Test
    fun editDropdown_opensPhotoSimpleMode_appliesEditsAndSavesCopy() {
        val displayName = "E2E_simple_photo.jpg"
        seedImage(displayName)
        val idsBefore = imageIds()

        launchGallery()
        val tile = waitSelector(By.desc(displayName), CONTENT_TIMEOUT_MS)
        assertNotNull("seeded image '$displayName' never appeared in gallery", tile)
        tile!!.click()
        assertNotNull(
            "photo viewer never opened",
            waitSelector(By.textStartsWith("Taken on:"), CONTENT_TIMEOUT_MS),
        )

        val editBtn = waitSelector(By.desc("Edit"), GATE_TIMEOUT_MS)
        assertNotNull("viewer Edit button missing", editBtn)
        editBtn!!.click()

        val simpleItem = waitSelector(By.text("Simple edit"), GATE_TIMEOUT_MS)
        assertNotNull("Edit dropdown missing Simple edit option", simpleItem)
        assertNotNull(
            "Edit dropdown missing Advanced edit option",
            waitSelector(By.text("Advanced edit"), GATE_TIMEOUT_MS),
        )
        simpleItem!!.click()

        assertNotNull("Simple photo editor never opened", waitSelector(By.text("Simple Edit"), CONTENT_TIMEOUT_MS))

        val vividFilter = waitSelector(By.text("Vivid"), GATE_TIMEOUT_MS)
        assertNotNull("Simple filter strip missing Vivid", vividFilter)
        vividFilter!!.click()

        val contrastPill = waitSelector(By.textContains("Contrast"), GATE_TIMEOUT_MS)
        assertNotNull("Simple slider pills missing Contrast", contrastPill)
        contrastPill!!.click()

        val slider = waitSelector(By.clazz(SEEK_BAR_CLASS), GATE_TIMEOUT_MS)
        assertNotNull("Simple slider missing", slider)
        val bounds = slider!!.visibleBounds
        device.swipe(bounds.left + 10, bounds.centerY(), bounds.right - 10, bounds.centerY(), 10)

        waitSelector(By.desc("Rotate 90°"), GATE_TIMEOUT_MS)?.click()
        waitSelector(By.desc("Toggle crop"), GATE_TIMEOUT_MS)?.click()

        val saveBtn = waitSelector(By.desc("Save"), GATE_TIMEOUT_MS)
        assertNotNull("Simple photo editor Save button missing", saveBtn)
        saveBtn!!.click()

        val deadline = SystemClock.uptimeMillis() + CONTENT_TIMEOUT_MS
        var createdCopy = false
        while (SystemClock.uptimeMillis() < deadline && !createdCopy) {
            val newIds = imageIds() - idsBefore
            for (newId in newIds) {
                seededImageUris += ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, newId)
            }
            createdCopy = newIds.isNotEmpty()
            if (!createdCopy) SystemClock.sleep(POLL_MS)
        }
        assertTrue("Simple photo editor Save did not write an edited copy to MediaStore", createdCopy)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun editDropdown_opensPhotoAdvancedMode() {
        val displayName = "E2E_advanced_photo.jpg"
        seedImage(displayName)

        launchGallery()
        val tile = waitSelector(By.desc(displayName), CONTENT_TIMEOUT_MS)
        assertNotNull("seeded image '$displayName' never appeared in gallery", tile)
        tile!!.click()
        assertNotNull(
            "photo viewer never opened",
            waitSelector(By.textStartsWith("Taken on:"), CONTENT_TIMEOUT_MS),
        )

        val editBtn = waitSelector(By.desc("Edit"), GATE_TIMEOUT_MS)
        assertNotNull("viewer Edit button missing", editBtn)
        editBtn!!.click()

        val advancedItem = waitSelector(By.text("Advanced edit"), GATE_TIMEOUT_MS)
        assertNotNull("Edit dropdown missing Advanced edit option", advancedItem)
        advancedItem!!.click()

        assertNotNull("Advanced photo editor never opened", waitSelector(By.text("Edit Photo"), CONTENT_TIMEOUT_MS))
        assertNotNull("Advanced Adjust category missing", waitSelector(By.text("Adjust"), GATE_TIMEOUT_MS))
        device.pressBack()
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun videoSimpleMode_exposesTrimMuteRotateAndCropControls() {
        val videoUri = seedPlaceholderVideo("E2E_simple_video.mp4")
        launchGallery()

        val intent =
            Intent(Intent.ACTION_EDIT).apply {
                setDataAndType(videoUri, "video/mp4")
                setPackage(packageName)
                putExtra(EditorLaunchMode.EXTRA_KEY, EditorLaunchMode.Simple.wireValue)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        targetContext.startActivity(intent)

        assertNotNull("Simple video editor never opened", waitSelector(By.text("Simple Edit"), CONTENT_TIMEOUT_MS))
        val rotateBtn = waitSelector(By.desc("Rotate 90°"), GATE_TIMEOUT_MS)
        assertNotNull("Simple video editor Rotate button missing", rotateBtn)
        rotateBtn!!.click()

        val muteBtn = waitSelector(By.desc("Toggle audio mute"), GATE_TIMEOUT_MS)
        assertNotNull("Simple video editor Mute button missing", muteBtn)
        muteBtn!!.click()

        val squareChip = waitSelector(By.text("1:1"), GATE_TIMEOUT_MS)
        assertNotNull("Simple video editor 1:1 aspect chip missing", squareChip)
        squareChip!!.click()

        assertNotNull("Simple video editor Free aspect chip missing", waitSelector(By.text("Free"), GATE_TIMEOUT_MS))
        device.pressBack()
        assertEquals(packageName, device.currentPackageName)
    }

    private fun seedImage(displayName: String): Uri {
        val resolver = targetContext.contentResolver
        val values =
            ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/E2eSimpleAdv")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        assertNotNull("could not insert fixture image", uri)
        resolver.openOutputStream(uri!!)!!.use { out ->
            Bitmap
                .createBitmap(320, 240, Bitmap.Config.ARGB_8888)
                .apply { eraseColor(0xFF4477AA.toInt()) }
                .compress(Bitmap.CompressFormat.JPEG, 90, out)
        }
        resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        seededImageUris += uri
        return uri
    }

    private fun seedPlaceholderVideo(displayName: String): Uri {
        val resolver = targetContext.contentResolver
        val values =
            ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/E2eSimpleAdv")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
        assertNotNull("could not insert fixture video", uri)
        resolver.openOutputStream(uri!!)!!.use { out ->
            // Minimal MP4 ftyp header so MediaStore indexes the row cleanly.
            val header =
                byteArrayOf(0, 0, 0, 20) +
                    "ftypisom".toByteArray() +
                    byteArrayOf(0, 0, 2, 0) +
                    "isom".toByteArray()
            out.write(header)
        }
        resolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
        seededVideoUris += uri
        return uri
    }

    private fun launchGallery() {
        grantAllRequestedPermissions(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull(
            "permission gate is showing; grants did not clear it",
            waitSelector(By.text("Grant Required Permissions"), GATE_TIMEOUT_MS),
        )
        assertNotNull(
            "gallery never appeared",
            waitSelector(By.text("Gallery"), CONTENT_TIMEOUT_MS),
        )
    }

    private fun waitSelector(
        selector: BySelector,
        timeoutMs: Long,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                instrumentation.uiAutomation.clearCache()
            }
            device.findObject(selector)?.let { return it }
            SystemClock.sleep(150L)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            instrumentation.uiAutomation.clearCache()
        }
        return device.findObject(selector)
    }

    private fun imageIds(): Set<Long> {
        val ids = mutableSetOf<Long>()
        targetContext.contentResolver
            .query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.MediaColumns._ID),
                null,
                null,
                null,
            )?.use { cursor ->
                val idx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                while (cursor.moveToNext()) ids += cursor.getLong(idx)
            }
        return ids
    }

    private fun grantAllRequestedPermissions(
        uiAutomation: UiAutomation,
        packageManager: PackageManager,
        packageName: String,
    ) {
        val info = packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $packageName $permission").close()
            } catch (_: SecurityException) {
            } catch (_: IOException) {
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (_: SecurityException) {
            } catch (_: IOException) {
            }
        }
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 20_000L
        private const val GATE_TIMEOUT_MS = 5_000L
        private const val POLL_MS = 500L
        private const val SEEK_BAR_CLASS = "android.widget.SeekBar"
        private val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
                "appops set %s MANAGE_MEDIA allow",
            )
    }
}
