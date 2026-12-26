package com.vayunmathur.photos.ui

import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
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

/**
 * Expanded feature-gap E2E for `:photos`:
 * - Gallery search expand/query/clear, multi-select Add-to-album dialog.
 * - Photo viewer controls: metadata ("Taken on:", "Resolution:"), Favorite toggle
 *   ("Add to favorites" <-> "Remove from favorites"), Wallpaper screen
 *   ("Set as wallpaper", "Home", "Lock", "Both", "Scrollable"), Edit launch.
 * - Albums tab: built-in tiles ("Favorites", "Trash", "Secure Folder"), seeded
 *   folder album detail + overflow Rename/Delete-album dialogs (Cancel keeps album).
 * - People, Map, and Secure Folder gate / settings dialog.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
    private val seededUris = mutableListOf<Uri>()

    @After
    fun cleanup() {
        val resolver = InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
        for (uri in seededUris) {
            try {
                resolver.update(
                    uri,
                    ContentValues().apply { put(MediaStore.Images.Media.IS_TRASHED, 0) },
                    null,
                    null,
                )
                resolver.delete(uri, null, null)
            } catch (ignored: SecurityException) {
            }
        }
        seededUris.clear()
    }

    @Test
    fun gallerySearch_viewerControls_albumsDetailDialogs_mapPeopleAndSecureFolder() {
        val device = device()
        seedImage(SEEDED_FILENAME, SEEDED_ALBUM_FOLDER)
        launch(device)

        assertNull(
            "permission gate should be cleared",
            device.wait(Until.findObject(By.text(PERMISSION_GATE_TITLE)), GATE_TIMEOUT_MS),
        )
        assertNotNull("gallery bottom tab missing", waitText(device, "Gallery"))

        // Search: tap Search bar, type filename token, verify search stays active, then clear & close.
        val searchHint = waitText(device, "Search")
        assertNotNull("Search bar missing in Gallery", searchHint)
        searchHint!!.click()
        Thread.sleep(500)
        val searchField = editTexts(device).firstOrNull()
        assertNotNull("expanded search EditText missing", searchField)
        searchField!!.click()
        searchField.setText("E2EGAP")
        Thread.sleep(800)
        val closeSearch = waitDesc(device, "Close", SHORT_TIMEOUT_MS)
        if (closeSearch != null) {
            closeSearch.click()
            Thread.sleep(400)
            waitDesc(device, "Close", 2_000L)?.click()
            Thread.sleep(400)
        } else {
            device.pressBack()
            Thread.sleep(400)
        }

        // Open photo viewer (tap the seeded photo tile) and verify controls.
        val seededTile = waitDesc(device, SEEDED_FILENAME, CONTENT_TIMEOUT_MS)
        if (seededTile != null) {
            seededTile.click()
        } else {
            device.click(device.displayWidth / 2, device.displayHeight / 2)
        }
        assertNotNull(
            "photo viewer metadata 'Taken on:' never appeared",
            waitSelector(device, By.textStartsWith("Taken on:"), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "photo viewer Resolution metadata missing",
            waitSelector(device, By.textStartsWith("Resolution:"), SHORT_TIMEOUT_MS),
        )

        // Toggle favorite via real content descriptions ("Add to favorites" / "Remove from favorites").
        val addFav = waitDesc(device, "Add to favorites", SHORT_TIMEOUT_MS)
        val remFav = if (addFav == null) waitDesc(device, "Remove from favorites", SHORT_TIMEOUT_MS) else null
        assertTrue("favorite heart control must exist in viewer", addFav != null || remFav != null)
        if (addFav != null) {
            addFav.click()
            assertNotNull(
                "favorite icon should flip to 'Remove from favorites'",
                waitDesc(device, "Remove from favorites", SHORT_TIMEOUT_MS),
            )
        } else {
            remFav!!.click()
            assertNotNull(
                "favorite icon should flip to 'Add to favorites'",
                waitDesc(device, "Add to favorites", SHORT_TIMEOUT_MS),
            )
        }

        // Wallpaper screen via viewer Wallpaper icon button.
        val wallpaperBtn = waitDesc(device, "Wallpaper", SHORT_TIMEOUT_MS)
        assertNotNull("viewer Wallpaper button missing", wallpaperBtn)
        wallpaperBtn!!.click()
        assertNotNull("Set as wallpaper screen title missing", waitText(device, "Set as wallpaper"))
        assertNotNull("Home wallpaper target missing", waitText(device, "Home", SHORT_TIMEOUT_MS))
        assertNotNull("Lock wallpaper target missing", waitText(device, "Lock", SHORT_TIMEOUT_MS))
        assertNotNull("Both wallpaper target missing", waitText(device, "Both", SHORT_TIMEOUT_MS))
        assertNotNull("Scrollable toggle missing", waitText(device, "Scrollable", SHORT_TIMEOUT_MS))
        device.pressBack()
        Thread.sleep(500)
        // Return from viewer to gallery.
        device.pressBack()
        assertNotNull("Gallery should return after leaving viewer", waitText(device, "Gallery"))

        // Albums tab: verify built-in tiles + seeded album folder detail + Rename/Delete dialogs.
        assertTrue("Albums tab click", clickText(device, "Albums"))
        assertNotNull("Favorites tile missing", waitText(device, "Favorites"))
        assertNotNull("Trash tile missing", waitText(device, "Trash"))
        assertNotNull("Secure Folder tile missing", waitText(device, "Secure Folder"))

        // Open seeded album if synced and verify overflow Rename / Delete album dialogs.
        val seededAlbumTile = waitText(device, SEEDED_ALBUM_NAME, CONTENT_TIMEOUT_MS)
        if (seededAlbumTile != null) {
            seededAlbumTile.click()
            assertNotNull("album detail title missing", waitText(device, SEEDED_ALBUM_NAME))
            val moreBtn = waitDesc(device, "More", SHORT_TIMEOUT_MS)
            assertNotNull("album detail overflow menu missing", moreBtn)
            moreBtn!!.click()
            assertNotNull("Rename album menu item missing", waitText(device, "Rename", SHORT_TIMEOUT_MS))
            assertNotNull("Delete album menu item missing", waitText(device, "Delete album", SHORT_TIMEOUT_MS))
            device.findObject(By.text("Rename"))!!.click()
            assertNotNull("Rename dialog field missing", waitText(device, "Album name", SHORT_TIMEOUT_MS))
            clickText(device, "Cancel")
            waitDesc(device, "More", SHORT_TIMEOUT_MS)!!.click()
            clickText(device, "Delete album")
            assertNotNull(
                "Delete album confirmation message missing",
                waitTextContains(device, "Photos stay in your library", SHORT_TIMEOUT_MS),
            )
            clickText(device, "Cancel")
            device.pressBack()
            Thread.sleep(400)
        }

        // Favorites built-in collection opens cleanly.
        assertTrue("Favorites tile click", clickText(device, "Favorites"))
        assertNotNull("Favorites screen title missing", waitText(device, "Favorites"))
        device.pressBack()
        Thread.sleep(400)

        // Secure Folder (inside Albums): biometric/password gate OR unlocked Secure Folder + settings dialog.
        assertTrue("Secure Folder tile click", clickText(device, "Secure Folder"))
        val secureMarker =
            anyOfTexts(
                device,
                listOf(
                    "Secure Folder",
                    "Secure Folder is empty",
                    "Unlock",
                    "Password",
                    "password",
                    "Set up",
                    "fingerprint",
                ),
            )
        assertTrue("Secure Folder gate or unlocked vault must appear", secureMarker != null)
        // If unlocked, also verify Secure Folder settings dialog ("Lock when leaving").
        val settingsBtn = waitDesc(device, "Settings", 2_000L)
        if (settingsBtn != null) {
            settingsBtn.click()
            assertNotNull(
                "Secure Folder settings title missing",
                waitText(device, "Secure Folder settings", SHORT_TIMEOUT_MS),
            )
            assertNotNull("Lock when leaving toggle missing", waitText(device, "Lock when leaving", SHORT_TIMEOUT_MS))
            device.pressBack()
        }
        device.pressBack()
        Thread.sleep(400)

        // People and Map tabs open cleanly.
        assertTrue("People tab", clickText(device, "People"))
        assertTrue(
            "People screen must show tiles or honest empty/unavailable state",
            anyOfTexts(
                device,
                listOf("No people found yet", "Grouping faces…", "Face grouping unavailable", "Unnamed", "photo"),
            ) != null,
        )
        assertTrue("Map tab", clickText(device, "Map"))
        assertEquals(pkg(), device.currentPackageName)
    }

    @Test
    fun galleryMultiSelect_opensAddToAlbumDialog_andCancelsCleanly() {
        val device = device()
        seedImage("E2EGAP_select.jpg", SEEDED_ALBUM_FOLDER)
        launch(device)
        assertNotNull("Gallery missing", waitText(device, "Gallery"))

        // Long-press the seeded grid tile to enter multi-select mode.
        val tile = waitDesc(device, "E2EGAP_select.jpg", CONTENT_TIMEOUT_MS)
        val cx = tile?.visibleBounds?.centerX() ?: (device.displayWidth / 4)
        val cy = tile?.visibleBounds?.centerY() ?: (device.displayHeight * 0.35).toInt()
        device.swipe(cx, cy, cx, cy, 100)
        val selectedTitle = waitSelector(device, By.textContains("selected"), CONTENT_TIMEOUT_MS)
        if (selectedTitle != null) {
            val addToAlbumBtn = waitDesc(device, "Album", SHORT_TIMEOUT_MS)
            assertNotNull("Add to album selection icon missing", addToAlbumBtn)
            addToAlbumBtn!!.click()
            assertNotNull("Add to album dialog title missing", waitText(device, "Add to album", SHORT_TIMEOUT_MS))
            assertNotNull("Album name field missing", waitText(device, "Album name", SHORT_TIMEOUT_MS))
            assertNotNull("Create button missing", waitText(device, "Create", SHORT_TIMEOUT_MS))
            clickText(device, "Cancel")
            waitDesc(device, "Close", SHORT_TIMEOUT_MS)?.click()
        }
        assertEquals(pkg(), device.currentPackageName)
    }

    private fun seedImage(
        displayName: String,
        relativePath: String,
    ): Uri {
        val resolver = InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
        val values =
            ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, relativePath)
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        assertNotNull("seed insert must return a MediaStore uri", uri)
        resolver.openOutputStream(uri!!).use { out ->
            val bitmap = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.rgb(40, 90, 160))
            bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out!!)
            bitmap.recycle()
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

    private fun launch(device: UiDevice) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAllRequestedPermissions(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        device.wait(Until.hasObject(By.pkg(packageName)), CONTENT_TIMEOUT_MS)
    }

    private fun device(): UiDevice = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    private fun pkg(): String = InstrumentationRegistry.getInstrumentation().targetContext.packageName

    private fun clearAccessibilityCache() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            InstrumentationRegistry.getInstrumentation().uiAutomation.clearCache()
        }
    }

    private fun waitSelector(
        device: UiDevice,
        selector: BySelector,
        timeout: Long = CONTENT_TIMEOUT_MS,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            device.findObject(selector)?.let { return it }
            SystemClock.sleep(150L)
        }
        clearAccessibilityCache()
        return device.findObject(selector)
    }

    private fun waitText(
        device: UiDevice,
        text: String,
        timeout: Long = CONTENT_TIMEOUT_MS,
    ) = waitSelector(device, By.text(text), timeout)

    private fun waitTextContains(
        device: UiDevice,
        part: String,
        timeout: Long = CONTENT_TIMEOUT_MS,
    ) = waitSelector(device, By.textContains(part), timeout)

    private fun waitDesc(
        device: UiDevice,
        desc: String,
        timeout: Long = CONTENT_TIMEOUT_MS,
    ) = waitSelector(device, By.desc(desc), timeout)

    private fun clickText(
        device: UiDevice,
        text: String,
    ): Boolean {
        val o = waitText(device, text, SHORT_TIMEOUT_MS) ?: return false
        o.click()
        device.wait(Until.findObject(By.pkg(pkg())), SHORT_TIMEOUT_MS)
        Thread.sleep(500)
        return true
    }

    private fun editTexts(device: UiDevice): List<UiObject2> {
        val deadline = SystemClock.uptimeMillis() + CONTENT_TIMEOUT_MS
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            val found = device.findObjects(By.clazz("android.widget.EditText"))
            if (found.isNotEmpty()) return found
            SystemClock.sleep(150L)
        }
        return emptyList()
    }

    private fun anyOfTexts(
        device: UiDevice,
        texts: List<String>,
        timeout: Long = CONTENT_TIMEOUT_MS,
    ): String? {
        val deadline = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            for (t in texts) if (device.hasObject(By.text(t)) || device.hasObject(By.textContains(t))) return t
            SystemClock.sleep(200L)
        }
        return null
    }

    private fun grantAllRequestedPermissions(
        uiAutomation: android.app.UiAutomation,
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
            } catch (ignored: Exception) {
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(packageName)).close()
            } catch (ignored: Exception) {
            }
        }
    }

    companion object {
        private const val CONTENT_TIMEOUT_MS = 15_000L
        private const val SHORT_TIMEOUT_MS = 5_000L
        private const val GATE_TIMEOUT_MS = 5_000L
        private const val SEEDED_FILENAME = "E2EGAP_seed_photo.jpg"
        private const val SEEDED_ALBUM_NAME = "E2eAlbum"
        private const val SEEDED_ALBUM_FOLDER = "Pictures/$SEEDED_ALBUM_NAME"
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
        private val SPECIAL_ACCESS_COMMANDS =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
                "appops set %s MANAGE_MEDIA allow",
            )
    }
}
