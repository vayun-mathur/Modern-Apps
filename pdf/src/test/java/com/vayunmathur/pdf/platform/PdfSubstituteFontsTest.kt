package com.vayunmathur.pdf.platform

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.pdf.ui.drawSafePage
import com.vayunmathur.pdf.ui.pdfTypeface
import com.vayunmathur.pdf.ui.resolvePdfTypeface
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PdfSubstituteFontsTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        PdfSubstituteFonts.resetForTests()
    }

    @After
    fun tearDown() {
        PdfSubstituteFonts.resetForTests()
    }

    @Test
    fun allTwelveBundledAssetsExistAndHaveValidFontHeaders() {
        val assets = context.assets
        assertEquals(12, PdfSubstituteFonts.ASSET_PATHS.size)
        for (path in PdfSubstituteFonts.ASSET_PATHS) {
            val header = ByteArray(4)
            val read = assets.open(path).use { it.read(header) }
            assertEquals(4, read, "Asset $path is shorter than 4 bytes")
            val isTrueType = header[0] == 0x00.toByte() &&
                header[1] == 0x01.toByte() &&
                header[2] == 0x00.toByte() &&
                header[3] == 0x00.toByte()
            val isOpenType = header[0] == 'O'.code.toByte() &&
                header[1] == 'T'.code.toByte() &&
                header[2] == 'T'.code.toByte() &&
                header[3] == 'O'.code.toByte()
            assertTrue(
                isTrueType || isOpenType,
                "Asset $path does not start with TTF (00010000) or OTF (OTTO) header",
            )
        }
        val licenseText = assets.open("fonts/LICENSE.txt").bufferedReader().use { it.readText() }
        assertTrue(licenseText.contains("SIL OPEN FONT LICENSE"), "Expected OFL license in assets/fonts/LICENSE.txt")
    }

    @Test
    fun resolvesEveryFamilyAndStyleFromBundledAssetsWithoutFauxStyling() {
        PdfSubstituteFonts.init(context)
        for (family in 0..2) {
            for (bold in listOf(false, true)) {
                for (italic in listOf(false, true)) {
                    val resolved = resolvePdfTypeface(family, bold, italic)
                    assertNotNull(resolved.typeface, "Null typeface for ($family, $bold, $italic)")
                    assertTrue(resolved.isBundled, "Expected bundled typeface for ($family, $bold, $italic)")
                    assertEquals(bold, resolved.hasRealBold, "hasRealBold mismatch for ($family, $bold, $italic)")
                    assertEquals(italic, resolved.hasRealItalic, "hasRealItalic mismatch for ($family, $bold, $italic)")
                    assertFalse(
                        resolved.needsFakeBold(bold),
                        "Bundled face must not apply faux-bold for ($family, $bold, $italic)",
                    )
                    assertFalse(
                        resolved.needsFakeItalic(italic),
                        "Bundled face must not apply faux-italic skew for ($family, $bold, $italic)",
                    )
                    assertSame(
                        resolved.typeface,
                        pdfTypeface(family, bold, italic),
                        "Repeated lookup must return the exact cached Typeface instance",
                    )
                }
            }
        }
    }

    @Test
    fun unknownFamilyNormalizesToSansAssetAndResolvesCleanly() {
        PdfSubstituteFonts.init(context)
        val sansRegular = resolvePdfTypeface(PdfSubstituteFonts.FAMILY_SANS, bold = false, italic = false)
        val unknown = resolvePdfTypeface(99, bold = false, italic = false)
        assertSame(sansRegular.typeface, unknown.typeface)
        assertEquals(
            "fonts/LiberationSans-BoldItalic.ttf",
            PdfSubstituteFonts.assetPathFor(99, bold = true, italic = true),
        )
    }

    @Test
    fun uninitializedStateFallsBackCleanlyToSystemTypeface() {
        for (family in 0..2) {
            for (bold in listOf(false, true)) {
                for (italic in listOf(false, true)) {
                    val resolved = resolvePdfTypeface(family, bold, italic)
                    assertNotNull(resolved.typeface)
                    assertFalse(resolved.isBundled)
                }
            }
        }
    }

    @Test
    fun drawSafePageAppliesNoFauxBoldOrSkewForBundledBoldItalicText() {
        PdfSubstituteFonts.init(context)
        val bitmap = Bitmap.createBitmap(200, 100, Bitmap.Config.ARGB_8888)
        val observed = mutableListOf<Triple<Boolean, Float, android.graphics.Typeface?>>()
        val spy = object : Canvas(bitmap) {
            override fun drawText(text: String, x: Float, y: Float, paint: Paint) {
                observed.add(Triple(paint.isFakeBoldText, paint.textSkewX, paint.typeface))
                super.drawText(text, x, y, paint)
            }
        }
        val samples = listOf(
            PdfPrimitive.Text(Offset(10f, 70f), 16f, 0xFF000000.toInt(), "Bold", fontFamily = 1, isBold = true),
            PdfPrimitive.Text(Offset(10f, 45f), 16f, 0xFF000000.toInt(), "Italic", fontFamily = 0, isItalic = true),
            PdfPrimitive.Text(
                Offset(10f, 20f),
                16f,
                0xFF000000.toInt(),
                "Both",
                fontFamily = 2,
                isBold = true,
                isItalic = true,
            ),
        )
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, ComposeCanvas(spy), Size(200f, 100f)) {
            drawSafePage(SafePdfPage(200f, 100f, samples))
        }
        assertEquals(3, observed.size)
        for ((idx, entry) in observed.withIndex()) {
            val (fakeBold, skew, tf) = entry
            val prim = samples[idx]
            assertFalse(fakeBold, "Bundled Bold TTF must not enable Paint.isFakeBoldText")
            assertEquals(0f, skew, "Bundled Italic TTF must not apply Paint.textSkewX")
            assertSame(resolvePdfTypeface(prim.fontFamily, prim.isBold, prim.isItalic).typeface, tf)
        }
    }
}
