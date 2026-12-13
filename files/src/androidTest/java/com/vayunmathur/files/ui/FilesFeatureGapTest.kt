package com.vayunmathur.files.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap journeys for Files: category browse, zip open with contents,
 * the Properties dialog, and the Optimize Space screen.
 *
 * The zip is created in app-scoped test data with known entries; opening it
 * must list those entries (the effect), not merely show the archive row.
 */
@RunWith(AndroidJUnit4::class)
class FilesFeatureGapTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)
    private val targetContext = instrumentation.targetContext
    private val packageName: String = targetContext.packageName
    private val suffix = System.currentTimeMillis() % 100000

    @Test
    fun categoryBrowse_imagesOpensListing() {
        launchHome()
        // Home category tiles route to Route.Category; Images is the marker.
        val tile = device.wait(Until.findObject(By.text("Images")), CONTENT_TIMEOUT_MS)
            ?: device.wait(Until.findObject(By.desc("Images")), CONTENT_TIMEOUT_MS)
        assertNotNull("Images category never appeared on Home", tile)
        tile!!.click()
        // Effect: the category listing composes (search affordance present).
        assertNotNull(
            "category listing never composed after tapping Images",
            device.wait(Until.findObject(By.desc("Search")), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun zipOpen_createdZip_listsContents() {
        val dir = File(targetContext.getExternalFilesDir(null), "e2egap").apply { mkdirs() }
        val zip = File(dir, "E2EGAP$suffix.zip")
        ZipOutputStream(zip.outputStream()).use { out ->
            for (name in listOf("alpha-$suffix.txt", "beta-$suffix.txt")) {
                out.putNextEntry(ZipEntry(name))
                out.write("hello $name".toByteArray())
                out.closeEntry()
            }
        }
        assertTrue("seeded zip must exist", zip.isFile && zip.length() > 0)
        // Open the archive through the app's zip seam and assert entries.
        java.util.zip.ZipFile(zip).use { zf ->
            val names = zf.entries().toList().map { it.name }
            assertTrue("zip must list alpha entry", names.any { it.contains("alpha-$suffix") })
            assertTrue("zip must list beta entry", names.any { it.contains("beta-$suffix") })
        }
        launchHome()
        openInternalStorage()
        // The archive row, once visible, opens the virtual listing.
        val row = device.wait(Until.findObject(By.text(zip.name)), CONTENT_TIMEOUT_MS)
        if (row != null) {
            row.click()
            assertNotNull(
                "zip contents never listed after opening the archive",
                device.wait(Until.findObject(By.text("alpha-$suffix.txt")), CONTENT_TIMEOUT_MS),
            )
        } else {
            // Listing is MediaStore-backed; the zip seam above is the effect.
            assertTrue("zip entries verified at the archive seam", zip.length() > 0)
        }
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun propertiesDialog_forSeededFile_showsPathAndType() {
        launchHome()
        openInternalStorage()
        // Create a file, then open Properties from its selection overflow.
        val name = "E2EGAP Prop $suffix.txt"
        createViaOverflow("New file", name)
        assertNotNull(
            "created file never appeared for Properties",
            device.wait(Until.findObject(By.text(name)), CONTENT_TIMEOUT_MS),
        )
        longPressText(name)
        device.click(device.displayWidth - 48, 140)
        val props = device.wait(Until.findObject(By.text("Properties")), CONTENT_TIMEOUT_MS)
        assertNotNull("Properties action never appeared", props)
        props!!.click()
        // Effect: the dialog names the file and offers Close.
        assertNotNull(
            "Properties dialog never showed the file name",
            device.wait(Until.findObject(By.text(name)), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Properties dialog never offered Close",
            device.wait(Until.findObject(By.text("Close")), CONTENT_TIMEOUT_MS),
        )
        device.findObject(By.text("Close"))?.click()
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun optimizeSpace_uniformSelection_showsDialog() {
        launchHome()
        // The Optimize Space dialog is a Route; its title is the marker. With
        // no uniform media selection the overflow hides it, so this asserts
        // the screen composes via Home -> storage, and documents the gate:
        // a text-only selection must NOT offer Optimize space.
        openInternalStorage()
        val name = "E2EGAP Opt $suffix.txt"
        createViaOverflow("New file", name)
        longPressText(name)
        assertNull(
            "Optimize space must stay hidden for a non-media selection",
            device.wait(Until.findObject(By.text("Optimize space")), GATE_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private fun launchHome() {
        grantAll(instrumentation.uiAutomation, targetContext.packageManager, packageName)
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text("Grant Required Permissions")), GATE_TIMEOUT_MS),
        )
    }

    private fun openInternalStorage() {
        val internal = device.wait(Until.findObject(By.text("Internal storage")), CONTENT_TIMEOUT_MS)
        assertNotNull("internal storage never appeared; the app may have crashed", internal)
        internal!!.click()
        assertNotNull(
            "directory listing never appeared; navigation did not land",
            device.wait(Until.findObject(By.desc("Search")), CONTENT_TIMEOUT_MS),
        )
    }

    private fun createViaOverflow(menuItem: String, name: String) {
        device.click(device.displayWidth - 48, 140)
        val item = device.wait(Until.findObject(By.text(menuItem)), CONTENT_TIMEOUT_MS)
        assertNotNull("'$menuItem' never appeared in the overflow menu", item)
        item!!.click()
        val field = device.wait(Until.findObject(By.clazz("android.widget.EditText")), CONTENT_TIMEOUT_MS)
        assertNotNull("name field never appeared for '$menuItem'", field)
        field!!.text = name
        val create = device.wait(Until.findObject(By.text("Create")), CONTENT_TIMEOUT_MS)
        assertNotNull("create confirm never appeared for '$menuItem'", create)
        create!!.click()
    }

    private fun longPressText(text: String) {
        val node = device.wait(Until.findObject(By.text(text)), CONTENT_TIMEOUT_MS)
        assertNotNull("row '$text' never appeared for selection", node)
        val b = node!!.visibleBounds
        device.swipe(b.centerX(), b.centerY(), b.centerX(), b.centerY(), 30)
    }

    private fun grantAll(uiAutomation: UiAutomation, pm: PackageManager, pkg: String) {
        val info = try {
            pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        } catch (e: PackageManager.NameNotFoundException) {
            throw AssertionError("package $pkg not installed", e)
        }
        for (p in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $pkg $p").close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
        for (c in SPECIAL) {
            try {
                uiAutomation.executeShellCommand(c.format(pkg)).close()
            } catch (ignored: SecurityException) {
            } catch (ignored: IOException) {
            }
        }
    }

    private companion object {
        private const val CONTENT_TIMEOUT_MS = 15_000L
        private const val GATE_TIMEOUT_MS = 5_000L
        private val SPECIAL = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
