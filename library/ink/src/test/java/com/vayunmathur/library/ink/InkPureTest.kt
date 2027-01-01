package com.vayunmathur.library.ink

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.view.MotionEvent
import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import kotlinx.serialization.SerializationException
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * End-to-end JVM/Robolectric tests for the pure-Kotlin ink engine: serialization,
 * [InkCanvasRenderer] drawing across every brush family, [FinishedStrokesView] incremental
 * bitmap caching and text rendering, [InProgressStrokeView] touch/stylus/eraser flows,
 * and [InkCanvasView] composition.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
class InkPureTest {
    @get:org.junit.Rule val composeRule = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun sampleStroke(
        family: InkBrushFamily = InkBrushFamily.PRESSURE_PEN,
        color: Int = Color.BLACK,
        size: Float = 8f,
        offsetY: Float = 20f,
    ): InkStroke =
        InkStroke(
            brush = InkBrush(family = family, colorIntArgb = color, size = size),
            inputs =
                listOf(
                    InkStrokeInput(10f, offsetY, 0L, pressure = 0.25f),
                    InkStrokeInput(50f, offsetY + 12f, 16L, pressure = 0.85f),
                    InkStrokeInput(90f, offsetY - 4f, 32L, pressure = 0.55f),
                ),
        )

    private fun countNonWhitePixels(bitmap: Bitmap): Int {
        var count = 0
        for (x in 0 until bitmap.width) {
            for (y in 0 until bitmap.height) {
                if (bitmap.getPixel(x, y) != Color.WHITE) count++
            }
        }
        return count
    }

    @Test fun serializedStrokeJsonEdges() {
        val empty = SerializedStroke("marker", 1f, 0, 0.1f, emptyList())
        assertEquals(empty, empty.toBytes().toSerializedStroke())

        // Optional point fields may be omitted by older payloads.
        val legacy =
            """{"brushFamily":"pressurePen","brushSize":3.0,"brushColor":-1,"brushEpsilon":0.2,"points":[{"x":1.0,"y":2.0,"timeMillis":5}]}"""
        val parsed = legacy.encodeToByteArray().toSerializedStroke()
        assertEquals(1, parsed.points.size)
        assertEquals(1f, parsed.points.single().pressure)
        assertEquals(-1, parsed.brushColor)

        assertFailsWith<SerializationException> {
            "not json".encodeToByteArray().toSerializedStroke()
        }
        assertFailsWith<SerializationException> {
            """{"brushFamily":}""".encodeToByteArray().toSerializedStroke()
        }

        val stroke =
            SerializedStroke(
                "pressurePen",
                2f,
                Color.RED,
                0.3f,
                listOf(SerializedPoint(1f, 2f, 3L, 0.4f, 0.5f, 0.6f)),
            )
        val copy = stroke.copy(brushSize = 9f)
        assertEquals(9f, copy.brushSize)
        assertEquals(stroke.points, copy.points)
        assertEquals(stroke.hashCode(), stroke.copy().hashCode())
    }

    @Test fun rendererDrawsAllBrushFamiliesAndDotsOntoBitmap() {
        val renderer = InkCanvasRenderer.create()
        for (family in InkBrushFamily.entries) {
            val bmp = Bitmap.createBitmap(120, 80, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
            val canvas = Canvas(bmp)
            val stroke = sampleStroke(family = family, color = Color.BLUE, size = 10f, offsetY = 30f)
            renderer.draw(canvas, stroke)
            assertTrue(countNonWhitePixels(bmp) > 20, "expected pixels drawn for $family")

            val dotBmp = Bitmap.createBitmap(60, 60, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
            val dotStroke =
                InkStroke(
                    InkBrush(family, Color.RED, 12f),
                    listOf(InkStrokeInput(30f, 30f, 0L, pressure = 0.8f)),
                )
            renderer.draw(Canvas(dotBmp), dotStroke)
            assertTrue(countNonWhitePixels(dotBmp) > 5, "expected dot pixels drawn for $family")
        }

        // Empty stroke draws nothing; transform matrix shifts output cleanly.
        val emptyBmp = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        renderer.draw(Canvas(emptyBmp), InkStroke(InkBrush(InkBrushFamily.MARKER, Color.BLACK, 6f), emptyList()))
        assertEquals(0, countNonWhitePixels(emptyBmp))

        val transformedBmp = Bitmap.createBitmap(120, 80, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        val matrix = Matrix().apply { setTranslate(10f, 10f) }
        renderer.draw(Canvas(transformedBmp), listOf(sampleStroke()), matrix)
        assertTrue(countNonWhitePixels(transformedBmp) > 20)
    }

    @Test fun highlighterAppliesTranslucencyOverExistingColor() {
        val bmp = Bitmap.createBitmap(100, 40, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLACK) }
        val stroke =
            InkStroke(
                InkBrush(InkBrushFamily.HIGHLIGHTER, Color.YELLOW, 16f),
                listOf(InkStrokeInput(10f, 20f, 0L), InkStrokeInput(90f, 20f, 20L)),
            )
        InkCanvasRenderer().draw(Canvas(bmp), stroke)
        val midPixel = bmp.getPixel(50, 20)
        // Translucent yellow over black produces dimmed yellow (not full 255 bright yellow, and not pure black).
        val r = Color.red(midPixel)
        val g = Color.green(midPixel)
        val b = Color.blue(midPixel)
        assertTrue(r in 40..200, "expected translucent red channel over black, got $r")
        assertTrue(g in 40..200, "expected translucent green channel over black, got $g")
        assertEquals(0, b)
    }

    @Test fun finishedViewDrawsStrokesBitmapCacheTextAndSelection() {
        val view = FinishedStrokesView(context)
        val elements =
            listOf(
                CanvasTextElement("plain", 10f, 20f, 0f, Color.BLACK, 14f),
                CanvasTextElement("bold centered", 30f, 40f, 45f, Color.RED, 16f, bold = true, align = 1),
                CanvasTextElement("italic right", 50f, 60f, -30f, Color.BLUE, 12f, italic = true, align = 2),
                CanvasTextElement("both left", 5f, 5f, 0f, Color.GREEN, 10f, bold = true, italic = true, align = 0),
            )
        // Enough strokes to activate the incremental bitmap cache (>= 24).
        val manyStrokes =
            (0 until 26).map { i ->
                sampleStroke(offsetY = 10f + (i % 10) * 14f)
            }
        view.textElements = elements
        view.selectedTextIndex = 1
        view.selectedStrokeIndex = 0
        view.strokes = manyStrokes
        view.setSelectionColor(Color.MAGENTA)
        view.measure(
            View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, 200, 200)

        val bitmap1 = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        view.draw(Canvas(bitmap1))
        val drawn1 = countNonWhitePixels(bitmap1)
        assertTrue(drawn1 > 100)

        // Append one stroke: exercises the O(1) incremental bitmap cache path.
        view.strokes = manyStrokes + sampleStroke(color = Color.RED, offsetY = 175f)
        val bitmap2 = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        view.draw(Canvas(bitmap2))
        assertTrue(countNonWhitePixels(bitmap2) >= drawn1)

        // Replace with empty list releases the bitmap cache cleanly.
        view.strokes = emptyList()
        view.textElements = emptyList()
        val emptyBmp = Bitmap.createBitmap(50, 50, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        view.draw(Canvas(emptyBmp))
        assertEquals(0, countNonWhitePixels(emptyBmp))
    }

    @Test fun inProgressViewHandlesStrokeLifecycleCancelEraserAndDisabled() {
        val state = InkState()
        assertTrue(state.enabled)
        assertFalse(state.eraserMode)

        val finished = FinishedStrokesView(context)
        val existing = sampleStroke(offsetY = 50f)
        finished.strokes = listOf(existing)
        val inProgress = InProgressStrokeView(context, finished, state)

        val completed = mutableListOf<InkStroke>()
        val erased = mutableListOf<InkStroke>()
        state.onStrokeFinished = { completed += it }
        state.onStrokeErased = { erased += it }

        // Disabled refuses touches.
        state.enabled = false
        val disabledDown = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, 10f, 10f, 0)
        assertFalse(inProgress.onTouchEvent(disabledDown))
        disabledDown.recycle()

        // Enabled without a brush refuses drawing touches.
        state.enabled = true
        val noBrushDown = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, 10f, 10f, 0)
        assertFalse(inProgress.onTouchEvent(noBrushDown))
        noBrushDown.recycle()

        // Draw a full stroke including a mid-stroke live draw.
        state.currentBrush = InkBrush(InkBrushFamily.PRESSURE_PEN, Color.BLACK, 6f)
        val down = MotionEvent.obtain(100L, 100L, MotionEvent.ACTION_DOWN, 10f, 10f, 0)
        val move = MotionEvent.obtain(100L, 116L, MotionEvent.ACTION_MOVE, 30f, 20f, 0)
        val up = MotionEvent.obtain(100L, 132L, MotionEvent.ACTION_UP, 60f, 25f, 0)
        assertTrue(inProgress.onTouchEvent(down))
        assertTrue(inProgress.onTouchEvent(move))
        val liveBmp = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        inProgress.draw(Canvas(liveBmp))
        assertTrue(countNonWhitePixels(liveBmp) > 0, "live in-progress stroke should render")
        assertTrue(inProgress.onTouchEvent(up))
        assertEquals(1, completed.size)
        assertEquals(3, completed.single().inputs.size)
        assertEquals(0L, completed.single().inputs[0].elapsedTimeMillis)
        assertEquals(32L, completed.single().inputs[2].elapsedTimeMillis)
        down.recycle()
        move.recycle()
        up.recycle()

        // Cancelled stroke produces no finished callback.
        val cDown = MotionEvent.obtain(200L, 200L, MotionEvent.ACTION_DOWN, 5f, 5f, 0)
        val cancel = MotionEvent.obtain(200L, 210L, MotionEvent.ACTION_CANCEL, 5f, 5f, 0)
        assertTrue(inProgress.onTouchEvent(cDown))
        assertTrue(inProgress.onTouchEvent(cancel))
        assertEquals(1, completed.size)
        cDown.recycle()
        cancel.recycle()

        // Eraser hits the existing stroke once per gesture and ignores far moves.
        state.eraserMode = true
        val eDown = MotionEvent.obtain(300L, 300L, MotionEvent.ACTION_DOWN, 50f, 60f, 0)
        val eMoveSame = MotionEvent.obtain(300L, 310L, MotionEvent.ACTION_MOVE, 52f, 60f, 0)
        val eMoveFar = MotionEvent.obtain(300L, 320L, MotionEvent.ACTION_MOVE, 500f, 500f, 0)
        val eUp = MotionEvent.obtain(300L, 330L, MotionEvent.ACTION_UP, 500f, 500f, 0)
        assertTrue(inProgress.onTouchEvent(eDown))
        assertTrue(inProgress.onTouchEvent(eMoveSame))
        assertTrue(inProgress.onTouchEvent(eMoveFar))
        assertTrue(inProgress.onTouchEvent(eUp))
        assertEquals(1, erased.size)
        assertSame(existing, erased.single())
        eDown.recycle()
        eMoveSame.recycle()
        eMoveFar.recycle()
        eUp.recycle()
    }

    @Test fun inkCanvasViewComposesAndReactsToModeUpdates() {
        val brush = InkBrush(InkBrushFamily.PRESSURE_PEN, Color.BLACK, 6f)
        var eraser by mutableStateOf(false)
        composeRule.setContent {
            InkCanvasView(
                currentBrush = brush,
                finishedStrokes = listOf(sampleStroke()),
                onStrokeFinished = {},
                onStrokeErased = {},
                eraserMode = eraser,
                enabled = !eraser,
                textElements = listOf(CanvasTextElement("label", 4f, 4f, 0f, Color.BLACK, 12f)),
                selectedStrokeIndex = 0,
                selectedTextIndex = 0,
            )
        }
        composeRule.onRoot().assertExists()
        composeRule.runOnIdle { eraser = true }
        composeRule.waitForIdle()
        composeRule.onRoot().assertExists()
    }

    @Test fun canvasTextElementDataSemantics() {
        val a = CanvasTextElement("t", 1f, 2f, 3f, 4, 5f, "serif", bold = true, italic = false, align = 2)
        assertEquals(a, a.copy())
        assertEquals("serif", a.fontFamily)
        assertTrue(a.bold)
        assertEquals(2, a.align)
        assertEquals("t", a.component1())
        assertEquals(5f, a.component6())
    }
}
