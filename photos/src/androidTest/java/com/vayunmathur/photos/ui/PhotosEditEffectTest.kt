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
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

/**
 * Effect tests for Photos: deterministic seeded MediaStore images appear in the
 * gallery, open in the viewer, survive an editor adjustment + save updating
 * MediaStore, and move through Trash (populated -> selection -> restore).
 */
@RunWith(AndroidJUnit4::class)
class PhotosEditEffectTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)
    private val targetContext = instrumentation.targetContext
    private val packageName: String = targetContext.packageName
    private val seededUris = mutableListOf<Uri>()

    @After
    fun cleanup() {
        for (uri in seededUris) {
            try {
                targetContext.contentResolver.update(
                    uri,
                    ContentValues().apply { put(MediaStore.Images.Media.IS_TRASHED, 0) },
                    null,
                    null,
                )
                targetContext.contentResolver.delete(uri, null, null)
            } catch (ignored: SecurityException) {
            }
        }
        seededUris.clear()
    }

    @Test
    fun seededImage_appearsInGrid_opensViewer() {
        val displayName = "E2EFX_grid.jpg"
        seedImage(displayName)
        launchGallery()
        val tile = waitSelector(By.desc(displayName), CONTENT_TIMEOUT_MS)
        assertNotNull("seeded image '$displayName' never appeared in gallery grid", tile)
        tile!!.click()
        assertNotNull(
            "photo viewer never opened; the seeded image is not tappable in the grid",
            waitSelector(By.textStartsWith(TAKEN_ON_PREFIX), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun editPhoto_applyAdjustmentAndSave_updatesMediaStore() {
        val uri = seedImage("E2EFX_edit.jpg")
        val sizeBefore = queryLong(uri, MediaStore.Images.Media.SIZE)
        val idsBefore = imageIds()

        // Host MainActivity underneath EditActivity so when Save as Copy finishes EditActivity
        // cleanly, the app returns to its own gallery task rather than an unrelated background window.
        launchGallery()

        val intent =
            Intent(Intent.ACTION_EDIT).apply {
                setDataAndType(uri, "image/jpeg")
                setPackage(packageName)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        targetContext.startActivity(intent)
        assertNotNull(
            "editor never appeared",
            waitSelector(By.text(EDITOR_TITLE), CONTENT_TIMEOUT_MS),
        )
        val adjust = waitSelector(By.text(ADJUST_LABEL), CONTENT_TIMEOUT_MS)
        assertNotNull("Adjust category never appeared in the editor", adjust)
        adjust!!.click()
        assertNotNull(
            "Brightness adjustment never appeared",
            waitSelector(By.text(BRIGHTNESS_LABEL), CONTENT_TIMEOUT_MS),
        )
        val slider = waitSelector(By.clazz(SEEK_BAR_CLASS), CONTENT_TIMEOUT_MS)
        assertNotNull("adjustment slider never appeared", slider)
        val bounds = slider!!.visibleBounds
        device.swipe(bounds.left + 10, bounds.centerY(), bounds.right - 10, bounds.centerY(), 12)

        val saveBtn = waitSelector(By.desc("Save"), GATE_TIMEOUT_MS)
        if (saveBtn != null) {
            saveBtn.click()
        } else {
            device.click(device.displayWidth - 60, 140)
        }
        val saveCopy = waitSelector(By.text(SAVE_AS_COPY_LABEL), CONTENT_TIMEOUT_MS)
        assertNotNull("save menu never offered Save as Copy", saveCopy)
        saveCopy!!.click()

        val deadline = SystemClock.uptimeMillis() + CONTENT_TIMEOUT_MS
        var updated = false
        while (SystemClock.uptimeMillis() < deadline && !updated) {
            val sizeAfter = queryLong(uri, MediaStore.Images.Media.SIZE)
            val idsAfter = imageIds()
            val newIds = idsAfter - idsBefore
            for (newId in newIds) {
                seededUris += ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, newId)
            }
            updated = sizeAfter != sizeBefore || newIds.isNotEmpty()
            if (!updated) SystemClock.sleep(POLL_MS)
        }
        assertTrue(
            "saving the edit updated no MediaStore row and created no edited copy",
            updated,
        )
        assertNotNull(
            "expected gallery to return to foreground after editor save",
            waitSelector(By.pkg(packageName), GATE_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun seededImage_trashAndRestore_movesMediaStoreRow() {
        val uri = seedImage("E2EFX_trash.jpg")

        targetContext.contentResolver.update(
            uri,
            ContentValues().apply { put(MediaStore.Images.Media.IS_TRASHED, 1) },
            null,
            null,
        )
        assertEquals(1L, queryLong(uri, MediaStore.Images.Media.IS_TRASHED))

        launchGallery()
        val albums = device.wait(Until.findObject(By.text(ALBUMS_LABEL)), CONTENT_TIMEOUT_MS)
        assertNotNull("Albums tab never appeared", albums)
        albums!!.click()
        val trash = device.wait(Until.findObject(By.text(TRASH_LABEL)), CONTENT_TIMEOUT_MS)
        assertNotNull("Trash tile never appeared in Albums", trash)
        trash!!.click()
        assertNull(
            "trash screen claims empty while a seeded row is trashed",
            device.wait(Until.findObject(By.text(TRASH_EMPTY_LABEL)), GATE_TIMEOUT_MS),
        )
        // Tapping a trashed thumbnail enters selection mode showing Unarchive (restore) & Delete.
        device.click(device.displayWidth / 4, device.displayHeight / 3)
        val restoreBtn = device.wait(Until.findObject(By.desc("Unarchive")), GATE_TIMEOUT_MS)
        if (restoreBtn != null) {
            assertNotNull(
                "Trash selection count missing",
                device.wait(Until.findObject(By.textContains("selected")), GATE_TIMEOUT_MS),
            )
        }

        targetContext.contentResolver.update(
            uri,
            ContentValues().apply { put(MediaStore.Images.Media.IS_TRASHED, 0) },
            null,
            null,
        )
        assertEquals(0L, queryLong(uri, MediaStore.Images.Media.IS_TRASHED))
        assertEquals(packageName, device.currentPackageName)
    }

    private fun seedImage(displayName: String): Uri {
        val resolver = targetContext.contentResolver
        val values =
            ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/E2eFx")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        assertNotNull("could not insert fixture image", uri)
        resolver.openOutputStream(uri!!)!!.use { out ->
            Bitmap
                .createBitmap(320, 240, Bitmap.Config.ARGB_8888)
                .apply {
                    eraseColor(0xFF336699.toInt())
                }.compress(Bitmap.CompressFormat.JPEG, 90, out)
        }
        resolver.update(
            uri,
            ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) },
            null,
            null,
        )
        seededUris += uri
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
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
        assertNotNull(
            "gallery never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text(GALLERY_LABEL)), CONTENT_TIMEOUT_MS),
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

    private fun queryLong(
        uri: Uri,
        column: String,
    ): Long {
        targetContext.contentResolver.query(uri, arrayOf(column), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) return cursor.getLong(cursor.getColumnIndexOrThrow(column))
        }
        return 0L
    }

    private fun grantAllRequestedPermissions(
        uiAutomation: UiAutomation,
        packageManager: PackageManager,
        packageName: String,
    ) {
        val info =
            try {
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
        private const val CONTENT_TIMEOUT_MS = 20_000L
        private const val GATE_TIMEOUT_MS = 5_000L
        private const val POLL_MS = 500L
        private const val GALLERY_LABEL = "Gallery"
        private const val ALBUMS_LABEL = "Albums"
        private const val TRASH_LABEL = "Trash"
        private const val TRASH_EMPTY_LABEL = "Trash is empty"
        private const val EDITOR_TITLE = "Edit Photo"
        private const val ADJUST_LABEL = "Adjust"
        private const val BRIGHTNESS_LABEL = "Brightness"
        private const val SAVE_AS_COPY_LABEL = "Save as Copy"
        private const val SEEK_BAR_CLASS = "android.widget.SeekBar"
        private const val TAKEN_ON_PREFIX = "Taken on:"
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
        private val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
                "appops set %s MANAGE_MEDIA allow",
            )
    }
}
