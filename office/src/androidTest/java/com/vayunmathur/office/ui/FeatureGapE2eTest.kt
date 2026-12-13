package com.vayunmathur.office.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.io.IOException

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

/** Feature-gap e2e: surfaces ComprehensiveE2eTest does not cover (it only
 * exercises New Doc + seeded recents).
 * - OnlineHome honest state: the Online tab shows "Online sharing is off"
 *   with its enable affordance before opt-in, or "No online documents yet."
 *   once enabled with an empty index. Either is the honest effect; a
 *   fabricated document list is not.
 * - DeleteOnline dialog: CANNOT be seeded from a test. The online index is
 *   only honoured when a real online identity exists (officeKemPub /
 *   officeDsaPub / officeDeviceId in DataStore, minted by
 *   enableOnlineSharing -> initSync through the relay), and the delete
 *   route is only reachable from a document row's icon button. Seeding fake
 *   key material would leave a broken enabled identity behind for every
 *   later test, so this test asserts the honest reachable state instead:
 *   on OnlineHome in its off/empty states there is no delete affordance.
 * - Slideshow / Go-to-Slide dialogs: opened from a real presentation made
 *   through the New Slides flow (OfficeViewModel.createNewPresentation
 *   builds one slide titled via "Slide 1 of 1" in the editor nav bar).
 *   "Play" opens the full-screen slideshow ("1 / 1" + "Close"); tapping
 *   "Slide 1 of 1" opens the Go to Slide dialog ("Slide number (1-1)").
 * - Sheet vs Slides new types: "New Sheet" lands in the spreadsheet editor
 *   (sheet tab "Sheet 1", no slide nav) and "New Slides" lands in the
 *   presentation editor ("Slide 1 of 1", no sheet tab) — the editor
 *   surfaces observably differ. */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(instrumentation)
    private val targetContext get() = instrumentation.targetContext
    private val packageName get() = targetContext.packageName

    private fun launch() {
        grantAll()
        val intent = targetContext.packageManager.getLaunchIntentForPackage(packageName)
        assertNotNull("no launcher intent for $packageName", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        targetContext.startActivity(intent)
        assertNull("permission gate showing", device.wait(Until.findObject(By.text(GATE)), GATE_MS))
    }
    private fun grantAll() {
        val ua = instrumentation.uiAutomation; val pm = targetContext.packageManager
        val info = try { pm.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS) } catch (e: PackageManager.NameNotFoundException) { throw AssertionError("package not installed", e) }
        for (p in info.requestedPermissions.orEmpty()) try { ua.executeShellCommand("pm grant $packageName $p").close() } catch (e: Exception) {}
        for (c in SPECIAL) try { ua.executeShellCommand(c.format(packageName)).close() } catch (e: Exception) {}
    }
    private fun waitText(text: String, timeout: Long = TIMEOUT_MS): UiObject2 {
        val o = device.wait(Until.findObject(By.text(text)), timeout)
        assertNotNull("never appeared: $text", o); return o!!
    }
    private fun waitTextContains(text: String, timeout: Long = TIMEOUT_MS): UiObject2 {
        val o = device.wait(Until.findObject(By.textContains(text)), timeout)
        assertNotNull("never appeared (contains): $text", o); return o!!
    }
    private fun waitDesc(text: String, timeout: Long = TIMEOUT_MS): UiObject2 {
        val o = device.wait(Until.findObject(By.desc(text)), timeout)
        assertNotNull("never appeared desc: $text", o); return o!!
    }
    private fun waitAny(vararg texts: String, timeout: Long = TIMEOUT_MS): String {
        val deadline = System.currentTimeMillis() + timeout
        while (System.currentTimeMillis() < deadline) {
            for (t in texts) device.findObject(By.text(t))?.let { return t }
            Thread.sleep(250)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }
    private fun clickText(text: String) {
        val o = waitText(text)
        val clickable = device.wait(Until.findObject(By.clickable(true).hasDescendant(By.text(text))), 3000)
        if (clickable != null) clickable.click() else { val b = o.visibleBounds; device.click(b.centerX(), b.centerY()) }
        Thread.sleep(700)
    }
    private fun clickDesc(text: String) { waitDesc(text).click(); Thread.sleep(700) }
    private fun clickTextIfPresent(text: String, waitMs: Long = 3000): Boolean {
        val o = device.wait(Until.findObject(By.text(text)), waitMs) ?: return false
        val b = o.visibleBounds; device.click(b.centerX(), b.centerY()); Thread.sleep(700); return true
    }
    private fun fillField(index: Int, value: String) {
        val fields = device.wait(Until.findObjects(By.clazz(EDIT_TEXT)), TIMEOUT_MS)
        assertNotNull("no edit fields", fields); assertTrue("missing field $index of ${fields!!.size}", fields.size > index)
        fields[index].click(); fields[index].setText(value); Thread.sleep(400)
    }
    private fun fillFieldIfPresent(index: Int, value: String): Boolean {
        val fields = device.findObjects(By.clazz(EDIT_TEXT)).orEmpty()
        if (fields.size <= index) return false
        fields[index].click(); fields[index].setText(value); Thread.sleep(400); return true
    }
    private fun swipeUp() { device.swipe(device.displayWidth/2, (device.displayHeight*0.75).toInt(), device.displayWidth/2, (device.displayHeight*0.35).toInt(), 20); Thread.sleep(400) }
    private fun scrollToText(text: String): UiObject2 {
        repeat(8) { device.findObject(By.text(text))?.let { return it }; swipeUp() }
        return waitText(text, 3000)
    }

    @Test fun onlineHome_showsHonestOffOrEmptyState() {
        launch(); waitText("Open Document")
        clickText("Online")
        val seen = waitAny("Online sharing is off", "No online documents yet.")
        if (seen == "Online sharing is off") {
            // The opt-in affordance is the only way forward from the off state.
            waitText("Enable online sharing")
        }
        assertEquals(packageName, device.currentPackageName)
    }

    @Test fun deleteOnline_noSeedableOnlineDoc_noDeleteAffordance() {
        // Cannot seed an online doc (see class doc): the delete dialog route
        // is reachable only from a real online doc row. Assert the honest
        // reachable states expose no delete affordance at all.
        launch(); waitText("Open Document")
        clickText("Online")
        waitAny("Online sharing is off", "No online documents yet.")
        assertNull(
            "delete affordance present without any online document",
            device.wait(Until.findObject(By.text("Delete document")), 3000),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test fun slideshowAndGoToSlide_fromNewSlides_openDialogs() {
        launch(); waitText("Open Document")
        clickText("New Slides")
        assertTrue("editor never replaced home", device.wait(Until.gone(By.text("Open Document")), TIMEOUT_MS))
        // Presentation editor surface: the slide nav bar.
        waitText("Slide 1 of 1")
        // Slideshow dialog (full-screen): counter + Close.
        clickText("Play")
        waitText("1 / 1")
        waitText("Close")
        clickText("Close")
        assertTrue(
            "slideshow did not dismiss",
            device.wait(Until.gone(By.text("1 / 1")), TIMEOUT_MS),
        )
        waitText("Slide 1 of 1")
        // Go to Slide dialog: title + bounded slide-number field.
        clickText("Slide 1 of 1")
        waitText("Go to Slide")
        waitTextContains("Slide number")
        clickText("Cancel")
        assertTrue(
            "go-to-slide dialog did not dismiss",
            device.wait(Until.gone(By.text("Go to Slide")), TIMEOUT_MS),
        )
        waitText("Slide 1 of 1")
        assertEquals(packageName, device.currentPackageName)
    }

    @Test fun newSheetAndNewSlides_editorSurfacesDiffer() {
        launch(); waitText("Open Document")
        clickText("New Sheet")
        assertTrue("sheet editor never replaced home", device.wait(Until.gone(By.text("Open Document")), TIMEOUT_MS))
        // Spreadsheet surface: a sheet tab, and no slide navigation.
        waitText("Sheet 1")
        assertNull(
            "presentation surface leaked into spreadsheet editor",
            device.findObject(By.text("Slide 1 of 1")),
        )
        // Relaunch clean and create the presentation type instead.
        launch(); waitText("Open Document")
        clickText("New Slides")
        assertTrue("slides editor never replaced home", device.wait(Until.gone(By.text("Open Document")), TIMEOUT_MS))
        waitText("Slide 1 of 1")
        assertNull(
            "spreadsheet surface leaked into presentation editor",
            device.findObject(By.text("Sheet 1")),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private companion object {
        const val TIMEOUT_MS = 30_000L
        const val GATE_MS = 5_000L
        const val GATE = "Grant Required Permissions"
        const val EDIT_TEXT = "android.widget.EditText"
        val SPECIAL = arrayOf("appops set %s SCHEDULE_EXACT_ALARM allow", "appops set %s USE_FULL_SCREEN_INTENT allow")

    }
}
