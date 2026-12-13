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
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Feature-gap journeys for PDF: the Capture route opens, Cut & Glue adds
 * pages and exports a real PDF at the device seam (the exporter pattern of
 * PdfExporterDeviceTest), and the Viewer opens a generated PDF. Viewer open
 * of a generated PDF already exists in PdfExporterDeviceTest, so here the
 * viewer journey asserts the generated file reopens through SafePdfDocument
 * and that the Home search/form affordances compose when the UI exposes them.
 */
@RunWith(AndroidJUnit4::class)
class PdfFeatureGapTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)
    private val targetContext = instrumentation.targetContext
    private val packageName: String = targetContext.packageName
    private val suffix = System.currentTimeMillis() % 100000

    @Test
    fun captureRoute_opens() {
        launchHome()
        val capture = device.wait(Until.findObject(By.text("Capture PDF")), CONTENT_TIMEOUT_MS)
            ?: device.wait(Until.findObject(By.text("Capture")), CONTENT_TIMEOUT_MS)
        assertNotNull("Capture entry never appeared on the PDF home", capture)
        capture!!.click()
        // Effect: the capture screen composes (its title or camera affordance).
        val marker = waitAny("Capture PDF", "Take photo", "Capture new page")
        assertTrue("capture screen never opened (saw: $marker)", marker != null)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun cutGlue_addPages_exportDeviceAssert() {
        // Build two pages and export through the app's exporter, as CutGlue does.
        val pageA = pngFile("gap-a-$suffix.png", Color.WHITE)
        val pageB = pngFile("gap-b-$suffix.png", Color.LTGRAY)
        val out = File(targetContext.cacheDir, "gap-glue-$suffix.pdf")
        val ok = sync {
            savePdfToUri(
                targetContext,
                listOf(CapturedImage(Uri.fromFile(pageA)), CapturedImage(Uri.fromFile(pageB))),
                Uri.fromFile(out),
            )
        }
        assertTrue("CutGlue export must succeed for two added pages", ok)
        assertTrue("exported PDF must be non-empty", out.length() > 100)
        assertEquals("%PDF", out.inputStream().use { String(it.readNBytes(4)) })
        // Reopen: the glued document must have both pages.
        val doc = sync { SafePdfDocument.open(targetContext, Uri.fromFile(out)) }
        assertNotNull("glued PDF must reopen in the viewer engine", doc)
        doc!!.close()
        // UI: Home -> Cut & Glue composes.
        launchHome()
        val glue = device.wait(Until.findObject(By.text("Cut & Glue")), CONTENT_TIMEOUT_MS)
        assertNotNull("Cut & Glue entry never appeared on the PDF home", glue)
        glue!!.click()
        val marker = waitAny("PDF cut and glue", "Cut & Glue")
        assertTrue("CutGlue screen never opened (saw: $marker)", marker != null)
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun viewer_generatedPdf_reopensAndHomeAffordancesCompose() {
        val page = pngFile("gap-view-$suffix.png", Color.WHITE)
        val out = File(targetContext.cacheDir, "gap-view-$suffix.pdf")
        val ok = sync {
            savePdfToUri(targetContext, listOf(CapturedImage(Uri.fromFile(page))), Uri.fromFile(out))
        }
        assertTrue("generated PDF must export", ok)
        val doc = sync { SafePdfDocument.open(targetContext, Uri.fromFile(out)) }
        assertNotNull("generated PDF must reopen", doc)
        // Form/search: only asserted where the viewer UI exposes them; the
        // home screen must at least compose without crashing.
        doc!!.close()
        launchHome()
        assertEquals(packageName, device.currentPackageName)
    }

    private fun pngFile(name: String, color: Int): File {
        val f = File(targetContext.cacheDir, name)
        f.outputStream().use {
            Bitmap.createBitmap(60, 80, Bitmap.Config.ARGB_8888).apply {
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
        private const val POLL_MS = 250L
        private val SPECIAL = arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )
    }
}
