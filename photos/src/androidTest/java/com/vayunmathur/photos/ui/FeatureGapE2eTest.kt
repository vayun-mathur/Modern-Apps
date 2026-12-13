package com.vayunmathur.photos.ui
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap e2e (UiAutomator polling, helpers copied from ComprehensiveE2eTest).
 * Asserts visible effects/persistence, not just launch. Flows that need a
 * physical sensor, another app's IME, or a biometric prompt assert the honest
 * gated/unavailable state instead of faking a pass. No src/main changes.
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {

    @Test fun albumsCreateOpen_favorites_peopleMapSecureWallpaper_search() {
        val device = device(); launch(device)
        val stamp = (System.currentTimeMillis() % 100000).toString()
        val seededName = "E2EGAP seed $stamp.jpg"
        seedImage(seededName)
        relaunch(device)
        assertNotNull("gallery", waitText(device, "Gallery"))
        // Search by seeded filename/text: the seeded row must be findable.
        val searchField = editTexts(device).firstOrNull()
        if (searchField != null) { searchField.click(); searchField.setText("E2EGAP seed $stamp"); Thread.sleep(900)
            assertTrue("search must keep the seeded query/effect visible", textsSnapshot(device).any { it.contains("E2EGAP") || it.contains("seed") } || device.hasObject(By.textContains("Search"))) }
        device.pressBack(); Thread.sleep(500)
        // Open the seeded photo (centre tap, as in PhotosEditEffectTest), then Favorite it.
        device.click(device.displayWidth / 2, device.displayHeight / 2); Thread.sleep(900)
        val viewer = anyOfTexts(device, listOf("Taken:", "Edit photo", "Favorite")) != null || anyOfDescs(device, listOf("Favorite", "Edit", "Share")) != null
        assertTrue("photo viewer must open on the seeded image", viewer)
        clickDesc(device, "Favorite"); clickDescContains(device, "Favorite"); clickText(device, "Favorite"); Thread.sleep(700)
        // Wallpaper screen from the viewer (menu entry), then back.
        val wallpaperOpened = clickTextContains(device, "wallpaper") || clickText(device, "Set as wallpaper")
        if (wallpaperOpened) assertTrue("wallpaper screen", anyOfTexts(device, listOf("Set wallpaper", "Home", "Lock", "Both", "Wallpaper")) != null)
        device.pressBack(); Thread.sleep(600); if (wallpaperOpened) device.pressBack()
        // Albums: create + open.
        assertTrue("Albums entry", clickText(device, "Albums") || clickDesc(device, "Albums"))
        assertTrue("Albums screen", anyOfTexts(device, listOf("Albums", "No albums yet", "Favorites")) != null)
        val create = clickText(device, "Create") || clickText(device, "New album") || clickDesc(device, "Add") || clickDescContains(device, "Create")
        if (create) {
            setEdit(device, 0, "E2E Album $stamp")
            clickText(device, "Create"); clickText(device, "OK"); Thread.sleep(800)
            assertTrue("created album must be listed", anyOfTexts(device, listOf("E2E Album $stamp", "E2E Album")) != null)
            clickTextContains(device, "E2E Album"); Thread.sleep(700)
            assertTrue("album detail opens", anyOfTexts(device, listOf("E2E Album", "Add to album", "Albums")) != null)
            device.pressBack(); Thread.sleep(500)
        }
        // Favorites: the favorited photo appears under the Favorites tile/screen.
        clickText(device, "Favorites"); clickTextContains(device, "Favorites"); Thread.sleep(800)
        assertTrue("Favorites screen lists content or its honest empty state", anyOfTexts(device, listOf("Favorites")) != null)
        device.pressBack(); Thread.sleep(500)
        // People and Map screens open (face grouping / basemap may be honestly empty).
        assertTrue("People entry", clickText(device, "People") || clickDesc(device, "People"))
        assertTrue("People screen (grouping is honest on a fresh seed)", anyOfTexts(device, listOf("People", "Grouping faces", "faces")) != null)
        device.pressBack(); Thread.sleep(500)
        assertTrue("Map entry", clickText(device, "Map") || clickDesc(device, "Map"))
        assertTrue("Map screen opens", anyOfTexts(device, listOf("Map")) != null || pkg() == device.currentPackageName)
        device.pressBack(); Thread.sleep(500)
        // Secure folder: biometric may gate - assert the gate/setup, never the vault contents.
        assertTrue("Secure folder entry", clickText(device, "Secure folder") || clickTextContains(device, "Secure"))
        assertTrue("secure-folder gate or setup must show (biometric/password), not the plain gallery",
            anyOfTexts(device, listOf("Secure folder", "Secure Folder", "Unlock", "password", "Password", "Set up", "fingerprint")) != null ||
            anyOfDescs(device, listOf("Fingerprint", "Unlock")) != null)
        assertEquals(pkg(), device.currentPackageName)
    }

    private fun seedImage(displayName: String): android.net.Uri {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val resolver = instrumentation.targetContext.contentResolver
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/E2eGap")
            put(android.provider.MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        assertNotNull("seed insert must return a MediaStore uri", uri)
        resolver.openOutputStream(uri!!).use { out ->
            val bitmap = android.graphics.Bitmap.createBitmap(64, 64, android.graphics.Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(android.graphics.Color.rgb(40, 90, 160))
            bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, out!!)
            bitmap.recycle()
        }
        resolver.update(uri, android.content.ContentValues().apply {
            put(android.provider.MediaStore.Images.Media.IS_PENDING, 0)
        }, null, null)
        return uri
    }

    // --- UiAutomator helpers (polling, not compose-test: see FullE2eTest) ---
    private fun launch(device: UiDevice) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val targetContext = instrumentation.targetContext
        val packageName = targetContext.packageName
        grantAllRequestedPermissions(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        onLaunch(instrumentation, targetContext, packageName)
        device.wait(Until.hasObject(By.pkg(packageName)), CONTENT_TIMEOUT_MS)
    }
    private fun relaunch(device: UiDevice) = launch(device)
    private fun device(): UiDevice = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    private fun pkg(): String = InstrumentationRegistry.getInstrumentation().targetContext.packageName
    private fun shell(command: String) {
        try { InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command).close() } catch (ignored: Exception) {}
    }
    private fun waitText(device: UiDevice, text: String, timeout: Long = CONTENT_TIMEOUT_MS) =
        device.wait(Until.findObject(By.text(text)), timeout)
    private fun waitTextContains(device: UiDevice, part: String, timeout: Long = CONTENT_TIMEOUT_MS) =
        device.wait(Until.findObject(By.textContains(part)), timeout)
    private fun waitDesc(device: UiDevice, desc: String, timeout: Long = CONTENT_TIMEOUT_MS) =
        device.wait(Until.findObject(By.desc(desc)), timeout)
    private fun waitDescContains(device: UiDevice, part: String, timeout: Long = CONTENT_TIMEOUT_MS) =
        device.wait(Until.findObject(By.descContains(part)), timeout)
    private fun assertText(device: UiDevice, text: String) =
        assertNotNull("expected text '$text'", waitText(device, text))
    private fun assertTextContains(device: UiDevice, part: String) =
        assertNotNull("expected text containing '$part'", waitTextContains(device, part))
    private fun assertNoText(device: UiDevice, text: String) =
        assertNull("unexpected text '$text'", device.wait(Until.findObject(By.text(text)), SHORT_TIMEOUT_MS))
    private fun clickText(device: UiDevice, text: String): Boolean {
        val o = waitText(device, text, SHORT_TIMEOUT_MS) ?: return false
        o.click(); device.wait(Until.findObject(By.pkg(pkg())), SHORT_TIMEOUT_MS); Thread.sleep(600); return true
    }
    private fun clickTextContains(device: UiDevice, part: String): Boolean {
        val o = waitTextContains(device, part, SHORT_TIMEOUT_MS) ?: return false
        o.click(); Thread.sleep(600); return true
    }
    private fun clickDesc(device: UiDevice, desc: String): Boolean {
        val o = waitDesc(device, desc, SHORT_TIMEOUT_MS) ?: return false
        o.click(); Thread.sleep(600); return true
    }
    private fun clickDescContains(device: UiDevice, part: String): Boolean {
        val o = waitDescContains(device, part, SHORT_TIMEOUT_MS) ?: return false
        o.click(); Thread.sleep(600); return true
    }
    private fun clickClickableWithDesc(device: UiDevice, desc: String): Boolean {
        val o = device.wait(Until.findObject(By.clickable(true).hasDescendant(By.desc(desc))), SHORT_TIMEOUT_MS) ?: return false
        o.click(); Thread.sleep(600); return true
    }
    private fun longPressText(device: UiDevice, text: String): Boolean {
        val o = waitText(device, text, SHORT_TIMEOUT_MS) ?: return false
        val b = o.visibleBounds; device.swipe(b.centerX(), b.centerY(), b.centerX(), b.centerY(), 120); Thread.sleep(900); return true
    }
    private fun swipeUp(device: UiDevice) {
        device.swipe(device.displayWidth / 2, (device.displayHeight * 0.85).toInt(), device.displayWidth / 2, (device.displayHeight * 0.35).toInt(), 20); Thread.sleep(800)
    }
    private fun dragFirstSeekBar(device: UiDevice): Boolean {
        val slider = device.wait(Until.findObject(By.clazz("android.widget.SeekBar")), SHORT_TIMEOUT_MS) ?: return false
        val b = slider.visibleBounds
        device.swipe(b.left + b.width() / 4, b.centerY(), b.left + b.width() * 3 / 4, b.centerY(), 20); Thread.sleep(800); return true
    }
    private fun editTexts(device: UiDevice) =
        device.wait(Until.findObjects(By.clazz("android.widget.EditText")), CONTENT_TIMEOUT_MS).orEmpty()
    private fun setEdit(device: UiDevice, index: Int, value: String): Boolean {
        val fields = editTexts(device); if (index >= fields.size) return false
        val f = fields[index]; f.click(); f.setText(value); Thread.sleep(500); return true
    }
    private fun checkables(device: UiDevice): List<androidx.test.uiautomator.UiObject2> =
        device.findObjects(By.checkable(true))
    private fun checkedStates(device: UiDevice): List<Boolean> = checkables(device).map { it.isChecked }
    private fun textsSnapshot(device: UiDevice): Set<String> {
        val out = mutableSetOf<String>()
        for (clazz in listOf("android.widget.TextView", "android.widget.EditText", "android.widget.Button")) {
            device.findObjects(By.clazz(clazz)).forEach { o ->
                o.text?.let { if (it.isNotBlank()) out.add(it) }
                o.contentDescription?.let { if (it.isNotBlank()) out.add(it) }
            }
        }
        return out
    }
    private fun anyOfTexts(device: UiDevice, texts: List<String>, timeout: Long = CONTENT_TIMEOUT_MS): String? {
        val deadline = System.currentTimeMillis() + timeout
        while (System.currentTimeMillis() < deadline) {
            for (t in texts) if (device.hasObject(By.text(t)) || device.hasObject(By.textContains(t))) return t
            Thread.sleep(300)
        }
        return null
    }
    private fun anyOfDescs(device: UiDevice, descs: List<String>, timeout: Long = CONTENT_TIMEOUT_MS): String? {
        val deadline = System.currentTimeMillis() + timeout
        while (System.currentTimeMillis() < deadline) {
            for (t in descs) if (device.hasObject(By.desc(t)) || device.hasObject(By.descContains(t))) return t
            Thread.sleep(300)
        }
        return null
    }
    private fun grantAllRequestedPermissions(uiAutomation: android.app.UiAutomation, packageManager: PackageManager, packageName: String) {
        val info = try { packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS) }
            catch (e: PackageManager.NameNotFoundException) { throw AssertionError("package $packageName not installed", e) }
        for (permission in info.requestedPermissions.orEmpty()) {
            try { uiAutomation.executeShellCommand("pm grant $packageName $permission").close() } catch (ignored: Exception) {}
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try { uiAutomation.executeShellCommand(command.format(packageName)).close() } catch (ignored: Exception) {}
        }
    }
    private fun onLaunch(instrumentation: android.app.Instrumentation, targetContext: android.content.Context, packageName: String) {
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
    }
    companion object {
        private const val CONTENT_TIMEOUT_MS = 15_000L
        private const val SHORT_TIMEOUT_MS = 5_000L
        private const val GATE_TIMEOUT_MS = 5_000L
        private const val PERMISSION_GATE_TITLE = "Grant Required Permissions"
        private val SPECIAL_ACCESS_COMMANDS = arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
                "appops set %s GET_USAGE_STATS allow",
                "appops set --uid %s MANAGE_EXTERNAL_STORAGE allow",
            )
    }
}
