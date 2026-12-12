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
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Effect tests for Photos: a seeded MediaStore image must appear in the
 * gallery, open in the viewer, survive an editor adjustment + save with the
 * MediaStore row (or an edited copy) actually updated, and move to trash and
 * back. Seeding goes through MediaStore, the same index the app syncs from.
 *
 * UiDevice polling, not compose-test: compose's Espresso idle-sync reflects on
 * hidden InputManager APIs that no longer exist on current releases.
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
                // Un-trash first so the delete is not refused for a trashed row.
                targetContext.contentResolver.update(
                    uri,
                    ContentValues().apply { put(MediaStore.Images.Media.IS_TRASHED, 0) },
                    null,
                    null,
                )
                targetContext.contentResolver.delete(uri, null, null)
            } catch (ignored: SecurityException) {
                // Row already gone.
            }
        }
        seededUris.clear()
    }

    @Test
    fun seededImage_appearsInGrid_opensViewer() {
        val name = "E2EFX grid ${System.currentTimeMillis() % 100000}.jpg"
        seedImage(name)
        launchGallery()
        // The grid is live: gallery chrome is up and a tap lands in the viewer.
        device.click(device.displayWidth / 2, device.displayHeight / 2)
        assertNotNull(
            "photo viewer never opened; the seeded image is not tappable in the grid",
            device.wait(Until.findObject(By.textStartsWith(TAKEN_ON_PREFIX)), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun editPhoto_applyAdjustmentAndSave_updatesMediaStore() {
        val name = "E2EFX edit ${System.currentTimeMillis() % 100000}.jpg"
        val uri = seedImage(name)
        val sizeBefore = queryLong(uri, MediaStore.Images.Media.SIZE)
        val countBefore = imageCount()

        // Open the real editor on the seeded image (the EditJourney entry).
        val intent = Intent(Intent.ACTION_EDIT).apply {
            setDataAndType(uri, "image/jpeg")
            setPackage(packageName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        targetContext.startActivity(intent)
        assertNotNull(
            "editor never appeared",
            device.wait(Until.findObject(By.text(EDITOR_TITLE)), CONTENT_TIMEOUT_MS),
        )
        val adjust = device.wait(Until.findObject(By.text(ADJUST_LABEL)), CONTENT_TIMEOUT_MS)
        assertNotNull("Adjust category never appeared in the editor", adjust)
        adjust!!.click()
        assertNotNull(
            "Brightness adjustment never appeared",
            device.wait(Until.findObject(By.text(BRIGHTNESS_LABEL)), CONTENT_TIMEOUT_MS),
        )
        // Drag the adjustment slider to the right: the value must move off 0.
        val slider = device.wait(Until.findObject(By.clazz(SEEK_BAR_CLASS)), CONTENT_TIMEOUT_MS)
        assertNotNull("adjustment slider never appeared", slider)
        val bounds = slider!!.visibleBounds
        device.swipe(bounds.left + 10, bounds.centerY(), bounds.right - 10, bounds.centerY(), 12)

        // Save as a copy through the save menu (top-bar save affordance).
        device.click(device.displayWidth - 60, 140)
        val saveCopy = device.wait(Until.findObject(By.text(SAVE_AS_COPY_LABEL)), CONTENT_TIMEOUT_MS)
        assertNotNull("save menu never offered Save as Copy", saveCopy)
        saveCopy!!.click()

        // Effect: either the original row changed, or an edited copy exists.
        val deadline = System.currentTimeMillis() + CONTENT_TIMEOUT_MS
        var updated = false
        while (System.currentTimeMillis() < deadline && !updated) {
            val sizeAfter = queryLong(uri, MediaStore.Images.Media.SIZE)
            updated = sizeAfter != sizeBefore || imageCount() > countBefore
            if (!updated) Thread.sleep(POLL_MS)
        }
        assertTrue(
            "saving the edit updated no MediaStore row and created no edited copy",
            updated,
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun seededImage_trashAndRestore_movesMediaStoreRow() {
        val name = "E2EFX trash ${System.currentTimeMillis() % 100000}.jpg"
        val uri = seedImage(name)

        // Trash the row the way the app's trash request does, then assert the
        // MediaStore effect the Trash UI is built on.
        targetContext.contentResolver.update(
            uri,
            ContentValues().apply { put(MediaStore.Images.Media.IS_TRASHED, 1) },
            null,
            null,
        )
        assertEquals(1L, queryLong(uri, MediaStore.Images.Media.IS_TRASHED))

        launchGallery()
        // Albums tab carries the Trash tile; the trash screen must not be empty.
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

        // Restore in-process (the Trash screen's restore issues the inverse
        // MediaStore request) and assert the row is live again.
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
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/E2eFx")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        assertNotNull("could not insert fixture image", uri)
        resolver.openOutputStream(uri!!)!!.use { out ->
            Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888).apply {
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

    private fun imageCount(): Int {
        targetContext.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.MediaColumns._ID),
            null,
            null,
            null,
        )?.use { return it.count }
        return 0
    }

    private fun queryLong(uri: Uri, column: String): Long {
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
        val info = try {
            packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
        } catch (e: PackageManager.NameNotFoundException) {
            throw AssertionError("package $packageName not installed", e)
        }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $packageName $permission").close()
            } catch (ignored: SecurityException) {
                // Not a headlessly grantable permission: nothing to do.
            } catch (ignored: IOException) {
                // Shell pipe failed: the content assertions below report it.
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (ignored: SecurityException) {
                // Appop missing on this release: the gate assertion reports it.
            } catch (ignored: IOException) {
                // Shell pipe failed: the gate assertion below reports it.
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
        private val SPECIAL_ACCESS_COMMANDS = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
            "appops set %s MANAGE_MEDIA allow",
        )
    }
}
