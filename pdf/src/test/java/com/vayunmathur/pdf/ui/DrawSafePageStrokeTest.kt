package com.vayunmathur.pdf.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.vayunmathur.pdf.platform.PdfPrimitive
import com.vayunmathur.pdf.platform.SafePdfPage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Which stroke parameters take the page->canvas scale, pinned against real Skia output.
 *
 * The ground truth is what `draw.rs::emit_stroke` EMITS, not the wire doc: it multiplies the
 * line width, every dash interval and the dash phase by the CTM scale, leaving all three in the
 * same page space as the point coordinates, and passes `gs.miter_limit` through untouched. The
 * miter limit is a ratio of miter length to line width (PDF 32000-1 8.4.3.5) and is therefore
 * unitless — scaling it would silently change which corners get bevelled as the user zooms.
 *
 * The failure these guard is invisible at 1:1 and only appears under magnification, which is
 * exactly where nobody looks: an unscaled dash interval leaves the period at its page-space
 * pixel count, so a zoomed-in dashed rule reads as a solid one.
 *
 * These need real graphics — the stub android.jar answers every `Paint` getter with a default,
 * so a paint assertion there would pass whatever the code did. The structural save-stack tests
 * live in [DrawSafePageTest].
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DrawSafePageStrokeTest {

    private val pageWidth = 100f
    private val pageHeight = 20f

    /** Page->canvas factor every test here renders at, chosen large enough to be unmistakable. */
    private val scale = 4f

    private val canvasWidth = pageWidth * scale
    private val canvasHeight = pageHeight * scale

    /** Captures the framework [android.graphics.Paint] each stroked path is drawn with. */
    private class PaintSpy(bitmap: android.graphics.Bitmap) : android.graphics.Canvas(bitmap) {
        val strokePaints = mutableListOf<android.graphics.Paint>()

        override fun drawPath(path: android.graphics.Path, paint: android.graphics.Paint) {
            if (paint.style != android.graphics.Paint.Style.FILL) {
                strokePaints.add(android.graphics.Paint(paint))
            }
            super.drawPath(path, paint)
        }
    }

    private class Rendered(val bitmap: android.graphics.Bitmap, val strokePaints: List<android.graphics.Paint>)

    private fun render(vararg prims: PdfPrimitive): Rendered {
        val bitmap = android.graphics.Bitmap.createBitmap(
            canvasWidth.toInt(), canvasHeight.toInt(), android.graphics.Bitmap.Config.ARGB_8888,
        )
        val spy = PaintSpy(bitmap)
        spy.drawColor(android.graphics.Color.WHITE)
        val page = SafePdfPage(pageWidth, pageHeight, prims.toList())
        CanvasDrawScope().draw(
            Density(1f), LayoutDirection.Ltr, Canvas(spy), Size(canvasWidth, canvasHeight),
        ) {
            drawSafePage(page)
        }
        return Rendered(bitmap, spy.strokePaints)
    }

    /** A horizontal rule across the full page width, at page y = 10 (canvas y = 40). */
    private fun rule(
        width: Float = 2f,
        dash: FloatArray = FloatArray(0),
        dashPhase: Float = 0f,
        miter: Float = 7f,
    ) = PdfPrimitive.StrokePath(
        color = 0xFF000000.toInt(),
        width = width,
        dash = dash,
        dashPhase = dashPhase,
        points = listOf(Offset(0f, 10f), Offset(pageWidth, 10f)),
        cap = 0,
        join = 0,
        miter = miter,
    )

    /** Whether canvas pixel (x, [ruleRow]) carries any ink. */
    private fun inkedAt(bitmap: android.graphics.Bitmap, x: Int) =
        bitmap.getPixel(x, ruleRow) != android.graphics.Color.WHITE

    /** Canvas row through the middle of a [rule]: the Y-flip puts page y=10 at 80 - 40. */
    private val ruleRow = (canvasHeight - 10f * scale).toInt()

    /** Number of separate inked runs along [ruleRow] — one per painted dash. */
    private fun dashRuns(bitmap: android.graphics.Bitmap): Int {
        var runs = 0
        var wasInked = false
        for (x in 0 until bitmap.width) {
            val inked = inkedAt(bitmap, x)
            if (inked && !wasInked) runs++
            wasInked = inked
        }
        return runs
    }

    /**
     * The control: without it every "the dash pattern looks like X" assertion below could pass
     * on a harness that never rasterized.
     */
    @Test
    fun theHarnessRasterizesSoARunCountIsMeaningful() {
        val solid = render(rule())
        assertEquals(1, dashRuns(solid.bitmap), "a solid rule is one unbroken run")
        assertTrue(inkedAt(solid.bitmap, 0), "a solid rule starts at the left edge")
        assertTrue(inkedAt(solid.bitmap, canvasWidth.toInt() - 1), "and reaches the right edge")
    }

    /** Line width is page-space (draw.rs multiplies `gs.line_width` by the CTM scale). */
    @Test
    fun theLineWidthTakesThePageToCanvasScale() {
        val paint = render(rule(width = 2f)).strokePaints.single()
        assertEquals(
            2f * scale, paint.strokeWidth, 1e-3f,
            "a 2pt rule at ${scale}x must be ${2f * scale} canvas px",
        )
    }

    /**
     * The miter limit is the ratio miterLength/lineWidth (PDF 32000-1 8.4.3.5), so it is
     * unitless and scaling it would change which joins bevel as the page is zoomed.
     */
    @Test
    fun theMiterLimitIsUnitlessAndNotScaled() {
        val paint = render(rule(miter = 7f)).strokePaints.single()
        assertEquals(
            7f, paint.strokeMiter, 1e-3f,
            "the miter limit was scaled: it is a ratio, not a length",
        )
    }

    /**
     * Dash intervals are page-space, so the on/off PERIOD must grow with the zoom. A 5+5 page
     * pattern across a 100pt page is ten dashes at any scale; leaving the intervals in page
     * units would make it forty at 4x, and at real zoom levels the gaps close up entirely and
     * the rule reads as solid.
     */
    @Test
    fun dashIntervalsTakeThePageToCanvasScale() {
        val dashed = render(rule(dash = floatArrayOf(5f, 5f)))
        assertEquals(
            10, dashRuns(dashed.bitmap),
            "the dash period did not scale with the page: a 5+5 pattern over 100pt is ten " +
                "dashes at every zoom level",
        )
    }

    /**
     * The dash phase is a distance into the pattern (8.4.3.6), in the same units as the
     * intervals, so it scales with them. Half a period of phase must start the rule on a GAP;
     * an unscaled phase leaves it starting on ink.
     */
    @Test
    fun theDashPhaseTakesThePageToCanvasScale() {
        val phased = render(rule(dash = floatArrayOf(5f, 5f), dashPhase = 5f))
        assertTrue(
            !inkedAt(phased.bitmap, 0),
            "half a period of dash phase must open with a gap; the phase was not scaled",
        )
        assertTrue(
            inkedAt(phased.bitmap, (5f * scale + 5f).toInt()),
            "the first dash must begin one half-period in",
        )
    }

    /** A single-entry dash array is below what Skia accepts; it must not abort the page. */
    @Test
    fun aDashArrayTooShortToUseFallsBackToASolidRule() {
        val page = render(rule(dash = floatArrayOf(5f)), rule(width = 1f))
        assertEquals(2, page.strokePaints.size, "a one-entry dash array took the page down")
    }

    /** Closed stroked paths (`re S`, `h S`, `s`, `b`) call `path.close()` for a true miter join. */
    @Test
    fun closedStrokedPathProducesCornerJoinAtStartEndVertex() {
        val pts = listOf(
            Offset(20f, 5f),
            Offset(80f, 5f),
            Offset(80f, 15f),
            Offset(20f, 15f),
            Offset(20f, 5f),
        )
        val closed = render(
            PdfPrimitive.StrokePath(
                color = 0xFF000000.toInt(),
                width = 4f,
                dash = FloatArray(0),
                dashPhase = 0f,
                points = pts,
                cap = 0, // butt
                join = 0, // miter
                miter = 10f,
                closed = true,
            )
        )
        val open = render(
            PdfPrimitive.StrokePath(
                color = 0xFF000000.toInt(),
                width = 4f,
                dash = FloatArray(0),
                dashPhase = 0f,
                points = pts,
                cap = 0, // butt
                join = 0, // miter
                miter = 10f,
                closed = false,
            )
        )
        // Outer corner outside bottom-left vertex (20,5) -> canvas (80, 60).
        // Stroke half-width = 2 * 4 = 8px, so (75, 65) lies inside the miter corner
        // for a closed path and outside both butt caps for an open path.
        val cx = (20f * scale - 5f).toInt()
        val cy = (canvasHeight - 5f * scale + 5f).toInt()
        assertTrue(
            closed.bitmap.getPixel(cx, cy) != android.graphics.Color.WHITE,
            "closed stroke must fill the miter outer corner at start/end vertex",
        )
        assertEquals(
            android.graphics.Color.WHITE,
            open.bitmap.getPixel(cx, cy),
            "open stroke with butt caps leaves a notch at start/end vertex",
        )
    }

    /** Hairline (`0 w`) stays 1 device pixel thick (Skia Stroke.HairlineWidth == 0f) even at zoom. */
    @Test
    fun hairlineStrokeRemainsOneDevicePixelAtHighScale() {
        val rendered = render(
            PdfPrimitive.StrokePath(
                color = 0xFF000000.toInt(),
                width = 0f,
                dash = FloatArray(0),
                dashPhase = 0f,
                points = listOf(Offset(0f, 10f), Offset(pageWidth, 10f)),
                hairline = true,
            )
        )
        assertEquals(0f, rendered.strokePaints.single().strokeWidth, 1e-4f)
        // Count inked pixels vertically at mid-x: hairline must be <= 2px tall, not 4*scale!
        val midX = (canvasWidth / 2f).toInt()
        var inkedRows = 0
        for (y in 0 until rendered.bitmap.height) {
            if (rendered.bitmap.getPixel(midX, y) != android.graphics.Color.WHITE) inkedRows++
        }
        assertTrue(inkedRows in 1..2, "hairline must stay ~1 device px tall, got $inkedRows rows")
    }

    /** Luminosity soft mask uses PDF/Rec.601 (0.30/0.59/0.11) and non-linear /TR step LUT works. */
    @Test
    fun luminositySoftMaskUsesRec601AndNonLinearTransferLutWorks() {
        val fullRect = listOf(
            Offset(0f, 0f), Offset(pageWidth, 0f), Offset(pageWidth, pageHeight), Offset(0f, pageHeight),
        )
        // Pure red mask over white page, masking black fill:
        // Rec.601 luma(red) = 0.30 -> white*(1-0.30) + black*0.30 => gray ~ 178 (vs Rec.709 ~ 201).
        val rec601 = render(
            PdfPrimitive.SoftMaskPush(maskType = 1),
            PdfPrimitive.FillPath(0xFF000000.toInt(), false, listOf(fullRect)),
            PdfPrimitive.SoftMaskContent,
            PdfPrimitive.FillPath(0xFFFF0000.toInt(), false, listOf(fullRect)),
            PdfPrimitive.SoftMaskPop,
        )
        val px = rec601.bitmap.getPixel(50, 40)
        val r = android.graphics.Color.red(px)
        assertTrue(r in 172..185, "Rec.601 red luminosity mask should yield ~178, got $r")

        // Non-linear step LUT: mask < 128 -> 0 (transparent), mask >= 128 -> 255 (opaque).
        // Red luma ~ 77 < 128 -> completely masked out (stays white)!
        val stepLut = ByteArray(256) { if (it < 128) 0 else 255.toByte() }
        val stepped = render(
            PdfPrimitive.SoftMaskPush(maskType = 1),
            PdfPrimitive.SoftMaskTransfer(gain = 1f, bias = 0f, affine = false, lut = stepLut),
            PdfPrimitive.FillPath(0xFF000000.toInt(), false, listOf(fullRect)),
            PdfPrimitive.SoftMaskContent,
            PdfPrimitive.FillPath(0xFFFF0000.toInt(), false, listOf(fullRect)),
            PdfPrimitive.SoftMaskPop,
        )
        assertEquals(
            android.graphics.Color.WHITE,
            stepped.bitmap.getPixel(50, 40),
            "non-linear step /TR LUT must zero mask values below threshold 128",
        )
    }

    /** Non-isolated opaque Normal group blends inner Multiply against backdrop; isolated KO prevents double-darken. */
    @Test
    fun nonIsolatedGroupInheritsBackdropAndIsolatedKnockoutPreventsDoubleDarken() {
        val fullRect = listOf(
            Offset(0f, 0f), Offset(pageWidth, 0f), Offset(pageWidth, pageHeight), Offset(0f, pageHeight),
        )
        // Red backdrop + non-isolated group containing green Multiply -> black (R*0, 0*G, 0*0).
        val nonIso = render(
            PdfPrimitive.FillPath(0xFFFF0000.toInt(), false, listOf(fullRect)),
            PdfPrimitive.GroupPush(isolated = false, knockout = false, alpha = 1f, blend = com.vayunmathur.pdf.platform.BlendMode.Normal),
            PdfPrimitive.FillPath(0xFF00FF00.toInt(), false, listOf(fullRect), blend = com.vayunmathur.pdf.platform.BlendMode.Multiply),
            PdfPrimitive.GroupPop,
        )
        val nonIsoPx = nonIso.bitmap.getPixel(50, 40)
        assertEquals(0, android.graphics.Color.red(nonIsoPx), "Multiply inside non-isolated group must see red backdrop")
        assertEquals(0, android.graphics.Color.green(nonIsoPx), "Multiply inside non-isolated group must produce black")

        // Two overlapping 50%-alpha black rects inside an isolated knockout group:
        // Knockout keeps alpha = 0.50 (gray ~ 128 over white) instead of double-darkening to 0.75 (~64).
        val ko = render(
            PdfPrimitive.GroupPush(isolated = true, knockout = true, alpha = 1f, blend = com.vayunmathur.pdf.platform.BlendMode.Normal),
            PdfPrimitive.FillPath(0x80000000.toInt(), false, listOf(fullRect)),
            PdfPrimitive.FillPath(0x80000000.toInt(), false, listOf(fullRect)),
            PdfPrimitive.GroupPop,
        )
        val koR = android.graphics.Color.red(ko.bitmap.getPixel(50, 40))
        assertTrue(koR in 118..138, "isolated knockout group must not double-darken overlapping 50% fills (got $koR)")
    }

    /** True Bezier FillPath renders smooth cubic arcs and cuts out even-odd curved holes. */
    @Test
    fun bezierFillPathDrawsSmoothCurveAndEvenOddHole() {
        val ops = listOf(
            // Outer rounded-top arch: bottom y=2, cubic arch peaking around y=18.
            com.vayunmathur.pdf.platform.PathOp.Move(10f, 2f),
            com.vayunmathur.pdf.platform.PathOp.Line(90f, 2f),
            com.vayunmathur.pdf.platform.PathOp.Cubic(90f, 18f, 10f, 18f, 10f, 2f),
            com.vayunmathur.pdf.platform.PathOp.Close,
            // Inner cubic oval hole centered at (50, 8), cut out by even-odd rule.
            com.vayunmathur.pdf.platform.PathOp.Move(40f, 8f),
            com.vayunmathur.pdf.platform.PathOp.Cubic(40f, 12f, 60f, 12f, 60f, 8f),
            com.vayunmathur.pdf.platform.PathOp.Cubic(60f, 4f, 40f, 4f, 40f, 8f),
            com.vayunmathur.pdf.platform.PathOp.Close,
        )
        val rendered = render(
            PdfPrimitive.FillPath(
                color = 0xFF000000.toInt(),
                evenOdd = true,
                contours = emptyList(),
                pathOps = ops,
            )
        )
        fun pxAt(pageX: Float, pageY: Float): Int =
            rendered.bitmap.getPixel((pageX * scale).toInt(), (canvasHeight - pageY * scale).toInt())

        // Inside the outer arch but outside the hole -> inked!
        assertTrue(pxAt(25f, 6f) != android.graphics.Color.WHITE, "outer cubic arch body must be filled")
        assertTrue(pxAt(50f, 13f) != android.graphics.Color.WHITE, "cubic arch crown above hole must be filled")
        // Center of the even-odd cubic hole -> punched out to white!
        assertEquals(android.graphics.Color.WHITE, pxAt(50f, 8f), "even-odd cubic hole must stay white")
        // Outside the cubic arch corner -> white!
        assertEquals(android.graphics.Color.WHITE, pxAt(12f, 17f), "outside cubic arch must stay white")
    }

    /** True Bezier StrokePath renders smooth cubics, closed miter joins, hairlines, and dashes. */
    @Test
    fun bezierStrokePathDrawsSmoothCubicClosedMiterAndHairline() {
        // 1. Closed cubic + line path: miter corner at (20, 5) must fill outer miter corner.
        val closedOps = listOf(
            com.vayunmathur.pdf.platform.PathOp.Move(20f, 5f),
            com.vayunmathur.pdf.platform.PathOp.Line(80f, 5f),
            com.vayunmathur.pdf.platform.PathOp.Cubic(80f, 15f, 20f, 15f, 20f, 15f),
            com.vayunmathur.pdf.platform.PathOp.Line(20f, 5f),
            com.vayunmathur.pdf.platform.PathOp.Close,
        )
        val closed = render(
            PdfPrimitive.StrokePath(
                color = 0xFF000000.toInt(),
                width = 4f,
                dash = FloatArray(0),
                dashPhase = 0f,
                points = emptyList(),
                cap = 0,
                join = 0,
                miter = 10f,
                pathOps = closedOps,
            )
        )
        val cx = (20f * scale - 5f).toInt()
        val cy = (canvasHeight - 5f * scale + 5f).toInt()
        assertTrue(
            closed.bitmap.getPixel(cx, cy) != android.graphics.Color.WHITE,
            "closed Bezier StrokePath must render miter join at Move/Close corner",
        )
        // Crown of cubic at x=50, y~12.5 must be inked (smooth curve, not a chord from (80,5) to (20,15)).
        val crownX = (50f * scale).toInt()
        val crownY = (canvasHeight - 13f * scale).toInt()
        assertTrue(
            closed.bitmap.getPixel(crownX, crownY) != android.graphics.Color.WHITE,
            "cubic curve crown must be stroked smoothly",
        )

        // 2. Hairline cubic stroke stays 1 device px tall at 4x zoom.
        val hairOps = listOf(
            com.vayunmathur.pdf.platform.PathOp.Move(0f, 10f),
            com.vayunmathur.pdf.platform.PathOp.Cubic(33f, 10f, 66f, 10f, 100f, 10f),
        )
        val hair = render(
            PdfPrimitive.StrokePath(
                color = 0xFF000000.toInt(),
                width = 0f,
                dash = FloatArray(0),
                dashPhase = 0f,
                points = emptyList(),
                hairline = true,
                pathOps = hairOps,
            )
        )
        assertEquals(0f, hair.strokePaints.single().strokeWidth, 1e-4f)
        val midX = (canvasWidth / 2f).toInt()
        var inkedRows = 0
        for (y in 0 until hair.bitmap.height) {
            if (hair.bitmap.getPixel(midX, y) != android.graphics.Color.WHITE) inkedRows++
        }
        assertTrue(inkedRows in 1..2, "hairline Bezier stroke must be ~1px tall, got $inkedRows")
    }
}
