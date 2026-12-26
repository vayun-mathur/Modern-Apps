package com.vayunmathur.pdf.ui

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Comprehensive e2e: writes a generated 3-page PDF with Standard-14 fonts
 * (Times-Roman, Helvetica, Courier) and `/PageLabels` into external cache
 * (outside app-private internal storage so [LaunchIntentContract] allows the
 * `file://` URI), opens it via `ACTION_VIEW`, verifies the floating overlay
 * top bar (#1020) and `/PageLabels` pill, and scrolls through pages.
 */
@RunWith(AndroidJUnit4::class)
class ComprehensiveE2eTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(instrumentation)
    private val targetContext get() = instrumentation.targetContext
    private val packageName get() = targetContext.packageName
    private var generatedFile: File? = null

    @After
    fun cleanup() {
        generatedFile?.delete()
        generatedFile = null
    }

    @Test
    fun generatedPdf_openViaViewIntent_pageNavigationChangesIndicator() {
        val file = writeThreePageStandard14Pdf("e2e-nav-test.pdf")
        generatedFile = file
        kotlinx.coroutines.runBlocking {
            com.vayunmathur.pdf.platform.PdfStateStore
                .saveSafePage(targetContext, Uri.fromFile(file), 0)
        }
        grantAll()
        val intent =
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(Uri.fromFile(file), "application/pdf")
                setPackage(packageName)
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        targetContext.startActivity(intent)

        // Viewer opens cleanly with floating overlay controls and page-1 label pill.
        assertNull(
            "viewer showed open error for valid generated PDF",
            device.wait(Until.findObject(By.text("Couldn't open this PDF")), SHORT_TIMEOUT_MS),
        )
        assertNotNull(
            "floating overlay Search button never appeared",
            device.wait(Until.findObject(By.desc("Search")), TIMEOUT_MS),
        )
        assertNotNull(
            "initial page-1 label pill never appeared",
            device.wait(Until.findObject(By.text("i (1/3)")), TIMEOUT_MS),
        )

        // Swipe down through pages until page 2 or 3 pill is visible.
        var advancedObj =
            pollObject(SHORT_TIMEOUT_MS / 4) {
                device.findObject(By.text("ii (2/3)")) ?: device.findObject(By.text("1 (3/3)"))
            }
        repeat(6) {
            if (advancedObj != null) return@repeat
            device.swipe(
                device.displayWidth / 2,
                (device.displayHeight * 0.80).toInt(),
                device.displayWidth / 2,
                (device.displayHeight * 0.20).toInt(),
                24,
            )
            Thread.sleep(600)
            advancedObj =
                pollObject(1_500L) {
                    device.findObject(By.text("ii (2/3)")) ?: device.findObject(By.text("1 (3/3)"))
                }
        }
        assertNotNull(
            "page indicator never advanced past page 1 after scrolling",
            advancedObj ?: pollObject(SHORT_TIMEOUT_MS) {
                device.findObject(By.text("ii (2/3)")) ?: device.findObject(By.text("1 (3/3)"))
            },
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private fun pollObject(
        timeoutMs: Long,
        finder: () -> androidx.test.uiautomator.UiObject2?,
    ): androidx.test.uiautomator.UiObject2? {
        val deadline = android.os.SystemClock.uptimeMillis() + timeoutMs
        while (true) {
            runCatching { instrumentation.uiAutomation.clearCache() }
            finder()?.let { return it }
            if (android.os.SystemClock.uptimeMillis() >= deadline) return null
            android.os.SystemClock.sleep(200L)
        }
    }

    private fun writeThreePageStandard14Pdf(name: String): File {
        val dir = targetContext.externalCacheDir ?: targetContext.cacheDir
        dir.mkdirs()
        val file = File(dir, name)
        file.writeBytes(PdfTestFixtures.threePageStandard14PdfBytes())
        return file
    }

    private fun grantAll() {
        val ua = instrumentation.uiAutomation
        val pm = targetContext.packageManager
        val info =
            try {
                pm.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $packageName not installed", e)
            }
        for (p in info.requestedPermissions.orEmpty()) {
            try {
                ua.executeShellCommand("pm grant $packageName $p").close()
            } catch (ignored: Exception) {
            }
        }
        for (c in SPECIAL) {
            try {
                ua.executeShellCommand(c.format(packageName)).close()
            } catch (ignored: Exception) {
            }
        }
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val SHORT_TIMEOUT_MS = 4_000L
        val SPECIAL =
            arrayOf(
                "appops set %s SCHEDULE_EXACT_ALARM allow",
                "appops set %s USE_FULL_SCREEN_INTENT allow",
            )
    }
}
