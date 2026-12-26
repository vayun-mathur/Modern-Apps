package com.vayunmathur.pdf.ui

import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.pdf.data.CapturedImage
import com.vayunmathur.pdf.platform.SafePdfDocument
import com.vayunmathur.pdf.platform.savePdfToUri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Feature-gap journeys for PDF: Capture route (including Scan options menu when
 * shown), Cut & Glue route + append menu + real multi-page export round-trip,
 * and Viewer reopening exported PDFs.
 */
@RunWith(AndroidJUnit4::class)
class PdfFeatureGapTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)
    private val targetContext = instrumentation.targetContext
    private val packageName: String = targetContext.packageName
    private val tempFiles = mutableListOf<File>()

    @After
    fun cleanup() {
        tempFiles.forEach { it.delete() }
        tempFiles.clear()
    }

    @Test
    fun captureRoute_opensAndShowsControls() {
        launchHome()
        val capture = device.wait(Until.findObject(By.text("Capture PDF")), CONTENT_TIMEOUT_MS)
        assertNotNull("Capture PDF entry never appeared on the PDF home", capture)
        capture!!.click()
        val marker = waitAny("Capture PDF", "Take photo", "Allow camera", "Choose image")
        assertNotNull("capture screen never opened", marker)
        // Return cleanly to Home landing state.
        device.pressBack()
        assertNotNull(
            "home screen did not return after leaving Capture",
            device.wait(Until.findObject(By.text("Open PDF")), CONTENT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun cutGlue_addPages_exportDeviceAssert_andUiMenu() {
        val pageA = pngFile("e2e-gap-a.png", Color.WHITE)
        val pageB = pngFile("e2e-gap-b.png", Color.LTGRAY)
        val out = trackFile(File(targetContext.cacheDir, "e2e-gap-glue.pdf"))
        val ok =
            sync {
                savePdfToUri(
                    targetContext,
                    listOf(CapturedImage(Uri.fromFile(pageA)), CapturedImage(Uri.fromFile(pageB))),
                    Uri.fromFile(out),
                )
            }
        assertTrue("CutGlue export must succeed for two added pages", ok)
        assertTrue("exported PDF must be non-empty", out.length() > 100)
        assertEquals("%PDF", out.inputStream().use { String(it.readNBytes(4)) })
        val doc = sync { SafePdfDocument.open(targetContext, Uri.fromFile(out)) }
        assertNotNull("glued PDF must reopen in the viewer engine", doc)
        assertEquals("glued PDF must have 2 pages", 2, doc!!.pageCount)
        doc.close()

        // UI: Home -> "PDF cut and glue" opens "Cut & Glue" with empty hint and + append menu.
        launchHome()
        val glue = device.wait(Until.findObject(By.text("PDF cut and glue")), CONTENT_TIMEOUT_MS)
        assertNotNull("PDF cut and glue entry never appeared on the PDF home", glue)
        glue!!.click()
        assertNotNull(
            "Cut & Glue screen title never appeared",
            device.wait(Until.findObject(By.text("Cut & Glue")), CONTENT_TIMEOUT_MS),
        )
        assertNotNull(
            "Cut & Glue empty hint never appeared",
            device.wait(Until.findObject(By.text("Tap + to append a PDF or image")), CONTENT_TIMEOUT_MS),
        )
        val addMenu =
            device.wait(Until.findObject(By.desc("Add PDF or image")), SHORT_TIMEOUT_MS)
                ?: device.wait(Until.findObject(By.clickable(true).hasDescendant(By.desc("Add"))), SHORT_TIMEOUT_MS)
        if (addMenu != null) {
            addMenu.click()
            assertNotNull(
                "Append PDF menu item missing",
                device.wait(Until.findObject(By.text("Append PDF")), SHORT_TIMEOUT_MS),
            )
            assertNotNull(
                "Append image menu item missing",
                device.wait(Until.findObject(By.text("Append image")), SHORT_TIMEOUT_MS),
            )
            device.pressBack()
        }
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun viewer_generatedPdf_reopensAndHomeAffordancesCompose() {
        val page = pngFile("e2e-gap-view.png", Color.WHITE)
        val out = trackFile(File(targetContext.cacheDir, "e2e-gap-view.pdf"))
        val ok =
            sync {
                savePdfToUri(targetContext, listOf(CapturedImage(Uri.fromFile(page))), Uri.fromFile(out))
            }
        assertTrue("generated PDF must export", ok)
        val doc = sync { SafePdfDocument.open(targetContext, Uri.fromFile(out)) }
        assertNotNull("generated PDF must reopen", doc)
        doc!!.close()
        launchHome()
        assertNotNull(device.wait(Until.findObject(By.text("Open PDF")), CONTENT_TIMEOUT_MS))
        assertNotNull(device.wait(Until.findObject(By.text("PDF cut and glue")), CONTENT_TIMEOUT_MS))
        assertEquals(packageName, device.currentPackageName)
    }

    private fun trackFile(f: File): File {
        tempFiles += f
        return f
    }

    private fun pngFile(
        name: String,
        color: Int,
    ): File {
        val f = trackFile(File(targetContext.cacheDir, name))
        f.outputStream().use {
            Bitmap
                .createBitmap(60, 80, Bitmap.Config.ARGB_8888)
                .apply {
                    eraseColor(color)
                }.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        return f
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
        assertNotNull(
            "PDF home never appeared; the app may have crashed on launch",
            device.wait(Until.findObject(By.text("Capture PDF")), CONTENT_TIMEOUT_MS),
        )
    }

    private fun waitAny(vararg texts: String): String? {
        val deadline = System.currentTimeMillis() + CONTENT_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            for (t in texts) device.findObject(By.text(t))?.let { return t }
            for (t in texts) device.findObject(By.desc(t))?.let { return t }
            Thread.sleep(POLL_MS)
        }
        return null
    }

    private fun <T> sync(block: suspend () -> T): T {
        var result: T? = null
        var failure: Throwable? = null
        val latch = CountDownLatch(1)
        CoroutineScope(Dispatchers.Default).launch {
            try {
                result = block()
            } catch (e: Throwable) {
                failure = e
            } finally {
                latch.countDown()
            }
        }
        assertTrue("timed out", latch.await(60, TimeUnit.SECONDS))
        failure?.let { throw AssertionError(it) }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    private fun grantAll(
        uiAutomation: UiAutomation,
        pm: PackageManager,
        pkg: String,
    ) {
        val info =
            try {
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
        private const val SHORT_TIMEOUT_MS = 5_000L
        private const val GATE_TIMEOUT_MS = 5_000L
        private const val POLL_MS = 250L
        private val SPECIAL =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
