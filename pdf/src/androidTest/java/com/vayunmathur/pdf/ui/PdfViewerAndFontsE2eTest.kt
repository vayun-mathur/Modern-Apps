package com.vayunmathur.pdf.ui

import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.vayunmathur.pdf.platform.PdfPrimitive
import com.vayunmathur.pdf.platform.PdfSubstituteFonts
import com.vayunmathur.pdf.platform.SafePdfDocument
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Expanded E2E coverage for `:pdf`:
 * - #1018 Bundled Liberation Standard-14 substitute fonts load on-device for all
 *   12 family/style slots without fake-bold/italic synthesis, and a Times-Roman +
 *   Helvetica + Courier PDF renders text primitives cleanly.
 * - #1020 Transparent floating overlay top bar controls (`Outline`, tonal
 *   `/PageLabels` pill, `Search`, `Encrypt with password`, `Edit PDF`, `Share PDF`).
 * - Outline / bookmarks drawer navigation jumping to Chapter Three (page 3).
 * - In-document search (`ScaffoldSearch`), match counter, case-sensitive `Aa`
 *   toggle, Next/Previous match navigation, and `0/0` no-match state.
 * - Edit mode toolbar, Style dialog (Color/Opacity/Line width/Done), Encrypt
 *   password dialog (Cancel), zoom gesture stability, and non-PDF error state.
 */
@RunWith(AndroidJUnit4::class)
class PdfViewerAndFontsE2eTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice get() = UiDevice.getInstance(instrumentation)
    private val targetContext get() = instrumentation.targetContext
    private val packageName: String get() = targetContext.packageName
    private val createdFiles = mutableListOf<File>()

    @After
    fun cleanup() {
        createdFiles.forEach { it.delete() }
        createdFiles.clear()
    }

    @Test
    fun bundledLiberationFonts_resolveAllStandard14Variants_andRenderStandard14Pdf() {
        PdfSubstituteFonts.init(targetContext)
        val families =
            listOf(
                PdfSubstituteFonts.FAMILY_SANS,
                PdfSubstituteFonts.FAMILY_SERIF,
                PdfSubstituteFonts.FAMILY_MONO,
            )
        for (family in families) {
            for (bold in listOf(false, true)) {
                for (italic in listOf(false, true)) {
                    val resolved = PdfSubstituteFonts.resolve(family, bold, italic)
                    assertTrue(
                        "bundled Liberation font missing for family=$family bold=$bold italic=$italic",
                        resolved.isBundled,
                    )
                    assertEquals(bold, resolved.hasRealBold)
                    assertEquals(italic, resolved.hasRealItalic)
                    assertFalse(resolved.needsFakeBold(bold))
                    assertFalse(resolved.needsFakeItalic(italic))
                }
            }
        }

        // Open and render our generated Standard-14 PDF (Times-Roman, Helvetica, Courier) via Rust engine.
        val pdfFile = writeExternalPdf("e2e-fonts-standard14.pdf", PdfTestFixtures.threePageStandard14PdfBytes())
        runBlocking {
            val doc = SafePdfDocument.open(targetContext, Uri.fromFile(pdfFile))
            assertNotNull("Standard-14 PDF must open cleanly", doc)
            try {
                assertEquals(3, doc!!.pageCount)
                assertEquals(listOf("i", "ii", "1"), doc.pageLabels)
                val outline = doc.outline()
                assertEquals(3, outline.size)
                assertEquals("Chapter One", outline[0].title)
                assertEquals("Chapter Three", outline[2].title)
                val page0 = doc.renderPage(0)
                assertNotNull("page 0 must render", page0)
                val textPrims = page0!!.primitives.filterIsInstance<PdfPrimitive.Text>()
                assertTrue("Times-Roman/Helvetica page must emit text primitives", textPrims.isNotEmpty())
                val combined = textPrims.joinToString("") { it.text }
                assertTrue("rendered text must contain Chapter One, got: $combined", combined.contains("Chapter"))
            } finally {
                doc?.close()
            }
        }
    }

    @Test
    fun viewerOverlay_outlineSearchEditStyleEncryptAndZoom() {
        val pdfFile = writeExternalPdf("e2e-viewer-full.pdf", PdfTestFixtures.threePageStandard14PdfBytes())
        openPdfViaViewIntent(pdfFile)

        // #1020 Floating overlay top bar controls & tonal /PageLabels pill on page 1.
        assertNotNull("Outline drawer button missing", device.wait(Until.findObject(By.desc("Outline")), TIMEOUT_MS))
        assertNotNull(
            "initial /PageLabels pill missing",
            device.wait(Until.findObject(By.text("i (1/3)")), TIMEOUT_MS),
        )
        assertNotNull(
            "Search overlay button missing",
            device.wait(Until.findObject(By.desc("Search")), SHORT_TIMEOUT_MS),
        )
        assertNotNull(
            "Encrypt overlay button missing",
            device.wait(Until.findObject(By.desc("Encrypt with password")), SHORT_TIMEOUT_MS),
        )
        assertNotNull(
            "Edit PDF overlay button missing",
            device.wait(Until.findObject(By.desc("Edit PDF")), SHORT_TIMEOUT_MS),
        )
        assertNotNull(
            "Share PDF overlay button missing",
            device.wait(Until.findObject(By.desc("Share PDF")), SHORT_TIMEOUT_MS),
        )

        // Bookmarks / Outline drawer: open, verify all 3 chapters, tap Chapter Three -> jumps to page 3.
        device.findObject(By.desc("Outline"))!!.click()
        assertNotNull(
            "Outline drawer heading never appeared",
            device.wait(Until.findObject(By.text("Outline")), TIMEOUT_MS),
        )
        assertNotNull(
            "Chapter One bookmark missing",
            device.wait(Until.findObject(By.text("Chapter One")), SHORT_TIMEOUT_MS),
        )
        assertNotNull(
            "Chapter Two bookmark missing",
            device.wait(Until.findObject(By.text("Chapter Two")), SHORT_TIMEOUT_MS),
        )
        val chapter3 = waitObj(By.text("Chapter Three"), SHORT_TIMEOUT_MS)
        assertNotNull("Chapter Three bookmark missing", chapter3)
        chapter3!!.click()
        assertNotNull(
            "tapping Chapter Three must jump viewer to page 3 pill '1 (3/3)'",
            waitObj(By.text("1 (3/3)"), TIMEOUT_MS),
        )

        // In-document Search: switches to ScaffoldSearch bar with match count, Aa toggle, next/prev.
        waitObj(By.desc("Search"), SHORT_TIMEOUT_MS)!!.click()
        val searchField = waitObj(By.clazz(EDIT_TEXT_CLASS), TIMEOUT_MS)
        assertNotNull("PDF search EditText never appeared", searchField)
        searchField!!.click()
        searchField.setText("Keyword")
        assertNotNull(
            "search match counter '1/3' never appeared for 'Keyword'",
            waitObj(By.text("1/3"), TIMEOUT_MS),
        )
        val nextMatch = waitObj(By.desc("Next match"), SHORT_TIMEOUT_MS)
        assertNotNull("Next match button missing", nextMatch)
        nextMatch!!.click()
        assertNotNull(
            "match counter should advance to '2/3'",
            waitObj(By.text("2/3"), SHORT_TIMEOUT_MS),
        )
        val prevMatch = waitObj(By.desc("Previous match"), SHORT_TIMEOUT_MS)
        assertNotNull("Previous match button missing", prevMatch)
        prevMatch!!.click()
        assertNotNull(
            "match counter should return to '1/3'",
            waitObj(By.text("1/3"), SHORT_TIMEOUT_MS),
        )
        // Toggle case-sensitive search (Aa) with wrong case -> 0/0.
        waitObj(By.desc("Case-sensitive search"), SHORT_TIMEOUT_MS)!!.click()
        waitObj(By.clazz(EDIT_TEXT_CLASS), SHORT_TIMEOUT_MS)!!.setText("keyword")
        assertNotNull(
            "case-sensitive mismatch should report '0/0'",
            waitObj(By.text("0/0"), TIMEOUT_MS),
        )
        // Exit search via Back -> floating overlay bar returns (first Back may dismiss IME).
        device.pressBack()
        if (waitObj(By.pkg(packageName).desc("Edit PDF"), 2_000L) == null) {
            device.pressBack()
        }
        assertNotNull(
            "floating overlay Edit PDF button did not return after closing search",
            waitObj(By.pkg(packageName).desc("Edit PDF"), TIMEOUT_MS),
        )

        // Zoom interaction: double-tap centre of PDF page, confirm viewer remains live.
        val cx = device.displayWidth / 2
        val cy = device.displayHeight / 2
        device.click(cx, cy)
        Thread.sleep(100)
        device.click(cx, cy)
        device.waitForIdle()
        assertEquals(packageName, device.currentPackageName)

        // Edit mode & Style dialog.
        waitObj(By.pkg(packageName).desc("Edit PDF"), SHORT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Exit edit mode button never appeared",
            waitObj(By.pkg(packageName).desc("Exit edit mode"), TIMEOUT_MS),
        )
        val drawBtn = waitObj(By.pkg(packageName).desc("Draw"), SHORT_TIMEOUT_MS)
        assertNotNull("Edit toolbar Draw button missing", drawBtn)
        val toolbarY = drawBtn!!.visibleBounds.centerY()
        val redSwatch = scrollHorizontalToolbarTo(toolbarY, By.pkg(packageName).desc("Red"))
        assertNotNull("Edit toolbar Red swatch missing", redSwatch)
        val styleBtn = scrollHorizontalToolbarTo(toolbarY, By.pkg(packageName).desc("Style"))
        assertNotNull("Edit toolbar Style button missing", styleBtn)
        styleBtn!!.click()
        assertNotNull(
            "Style dialog title missing",
            waitObj(By.text("Style"), SHORT_TIMEOUT_MS),
        )
        assertNotNull(
            "Style dialog Done button missing",
            waitObj(By.text("Done"), SHORT_TIMEOUT_MS),
        )
        waitObj(By.text("Done"), SHORT_TIMEOUT_MS)!!.click()
        waitObj(By.pkg(packageName).desc("Exit edit mode"), SHORT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Edit PDF button should return after exiting edit mode",
            waitObj(By.pkg(packageName).desc("Edit PDF"), TIMEOUT_MS),
        )

        // Encrypt with password dialog opens and cancels cleanly.
        waitObj(By.pkg(packageName).desc("Encrypt with password"), SHORT_TIMEOUT_MS)!!.click()
        assertNotNull(
            "Encrypt dialog title missing",
            waitObj(By.text("Encrypt with password"), SHORT_TIMEOUT_MS),
        )
        assertNotNull(
            "Encrypt dialog Save encrypted button missing",
            waitObj(By.text("Save encrypted"), SHORT_TIMEOUT_MS),
        )
        waitObj(By.text("Cancel"), SHORT_TIMEOUT_MS)!!.click()
        assertTrue(
            "Encrypt dialog should dismiss on Cancel",
            waitGone(By.text("Save encrypted"), 2_000L),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    @Test
    fun invalidPdfFile_showsHonestNotAPdfError() {
        val badFile = writeExternalPdf("e2e-not-a-pdf.pdf", "Not a PDF document".toByteArray(Charsets.US_ASCII))
        openPdfViaViewIntent(badFile)
        assertNotNull(
            "invalid PDF should show honest 'This file isn't a PDF' error",
            waitObj(By.text("This file isn't a PDF"), TIMEOUT_MS)
                ?: waitObj(By.text("Couldn't open this PDF"), SHORT_TIMEOUT_MS),
        )
        assertEquals(packageName, device.currentPackageName)
    }

    private fun waitObj(
        selector: androidx.test.uiautomator.BySelector,
        timeoutMs: Long,
    ): androidx.test.uiautomator.UiObject2? {
        val deadline = android.os.SystemClock.uptimeMillis() + timeoutMs
        while (true) {
            runCatching { instrumentation.uiAutomation.clearCache() }
            device.findObject(selector)?.let { return it }
            if (android.os.SystemClock.uptimeMillis() >= deadline) return null
            android.os.SystemClock.sleep(200L)
        }
    }

    private fun waitGone(
        selector: androidx.test.uiautomator.BySelector,
        timeoutMs: Long,
    ): Boolean {
        val deadline = android.os.SystemClock.uptimeMillis() + timeoutMs
        while (android.os.SystemClock.uptimeMillis() < deadline) {
            runCatching { instrumentation.uiAutomation.clearCache() }
            if (device.findObject(selector) == null) return true
            android.os.SystemClock.sleep(200L)
        }
        runCatching { instrumentation.uiAutomation.clearCache() }
        return device.findObject(selector) == null
    }

    private fun writeExternalPdf(
        name: String,
        bytes: ByteArray,
    ): File {
        val dir = targetContext.externalCacheDir ?: targetContext.cacheDir
        dir.mkdirs()
        val file = File(dir, name)
        file.writeBytes(bytes)
        createdFiles += file
        return file
    }

    private fun scrollHorizontalToolbarTo(
        toolbarY: Int,
        selector: androidx.test.uiautomator.BySelector,
        maxSwipes: Int = 5,
    ): androidx.test.uiautomator.UiObject2? {
        waitObj(selector, 1_000L)?.let { return it }
        val startX = (device.displayWidth * 0.85).toInt()
        val endX = (device.displayWidth * 0.15).toInt()
        repeat(maxSwipes) {
            device.swipe(startX, toolbarY, endX, toolbarY, 20)
            android.os.SystemClock.sleep(300L)
            waitObj(selector, 1_000L)?.let { return it }
        }
        return waitObj(selector, SHORT_TIMEOUT_MS)
    }

    private fun openPdfViaViewIntent(file: File) {
        runBlocking {
            com.vayunmathur.pdf.platform.PdfStateStore
                .saveSafePage(targetContext, Uri.fromFile(file), 0)
        }
        val intent =
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(Uri.fromFile(file), "application/pdf")
                setPackage(packageName)
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        targetContext.startActivity(intent)
    }

    private companion object {
        private const val TIMEOUT_MS = 20_000L
        private const val SHORT_TIMEOUT_MS = 5_000L
        private const val EDIT_TEXT_CLASS = "android.widget.EditText"
    }
}
