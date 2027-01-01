package com.vayunmathur.library.ink

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Pure-JVM tests for stroke geometry, pressure modulation, bounding boxes, and hit-testing. */
class InkEngineGeometryTest {
    @Test fun pressurePenModulatesWidthMonotonicallyWithPressureAndVelocity() {
        val pen = InkBrush(InkBrushFamily.PRESSURE_PEN, 0xFF000000.toInt(), size = 10f)
        val light = StrokeGeometryBuilder.computeHalfWidth(pen, pressure = 0.1f, speedPxPerMs = 0f)
        val medium = StrokeGeometryBuilder.computeHalfWidth(pen, pressure = 0.5f, speedPxPerMs = 0f)
        val heavy = StrokeGeometryBuilder.computeHalfWidth(pen, pressure = 1.0f, speedPxPerMs = 0f)
        assertTrue(light < medium, "expected light ($light) < medium ($medium)")
        assertTrue(medium < heavy, "expected medium ($medium) < heavy ($heavy)")

        val slow = StrokeGeometryBuilder.computeHalfWidth(pen, pressure = 0.8f, speedPxPerMs = 0.1f)
        val fast = StrokeGeometryBuilder.computeHalfWidth(pen, pressure = 0.8f, speedPxPerMs = 5.0f)
        assertTrue(fast < slow, "fast strokes should thin slightly: fast=$fast slow=$slow")

        // Negative sentinel (-1f) and NaN fall back cleanly to finite mid-range widths.
        val unknown = StrokeGeometryBuilder.computeHalfWidth(pen, pressure = -1f, speedPxPerMs = 0f)
        val nan = StrokeGeometryBuilder.computeHalfWidth(pen, pressure = Float.NaN, speedPxPerMs = Float.NaN)
        assertTrue(unknown.isFinite() && unknown > 0f)
        assertEquals(unknown, nan)
    }

    @Test fun markerHighlighterAndDashedLineMaintainConstantHalfWidth() {
        for (family in listOf(InkBrushFamily.MARKER, InkBrushFamily.HIGHLIGHTER, InkBrushFamily.DASHED_LINE)) {
            val brush = InkBrush(family, 0xFF000000.toInt(), size = 14f)
            assertEquals(7f, StrokeGeometryBuilder.computeHalfWidth(brush, pressure = 0.05f, speedPxPerMs = 0f))
            assertEquals(7f, StrokeGeometryBuilder.computeHalfWidth(brush, pressure = 1.0f, speedPxPerMs = 8f))
        }
    }

    @Test fun pressurePenGeneratesSmoothVariableWidthRibbonPolygon() {
        val brush = InkBrush(InkBrushFamily.PRESSURE_PEN, 0xFF000000.toInt(), size = 12f)
        val stroke =
            InkStroke(
                brush = brush,
                inputs =
                    listOf(
                        InkStrokeInput(0f, 0f, 0L, pressure = 0.1f),
                        InkStrokeInput(40f, 20f, 16L, pressure = 0.6f),
                        InkStrokeInput(80f, 0f, 32L, pressure = 1.0f),
                        InkStrokeInput(120f, 20f, 48L, pressure = 0.2f),
                    ),
            )
        val geom = stroke.geometry
        assertFalse(geom.isDot)
        assertTrue(geom.centerlinePoints.size > stroke.inputs.size * 2, "Catmull-Rom should subdivide segments")
        assertTrue(geom.ribbonOutlinePoints.size >= 36, "ribbon outline should include endcaps + edges")
        assertTrue(geom.ribbonOutlinePoints.all { it.isFinite() })
        assertTrue(geom.halfWidths.max() > geom.halfWidths.min() * 1.4f, "ribbon width should vary with pressure")
    }

    @Test fun emptySinglePointAndDuplicatePointEdgeCases() {
        val brush = InkBrush(InkBrushFamily.PRESSURE_PEN, 0xFF000000.toInt(), size = 10f)

        // Empty stroke: null bounding box, no vertices.
        val empty = InkStroke(brush, emptyList())
        assertTrue(empty.isEmpty())
        assertNull(empty.computeBoundingBox())
        assertEquals(0, empty.geometry.centerlinePoints.size)

        // Single-point tap: dot geometry centered on input point.
        val dot = InkStroke(brush, listOf(InkStrokeInput(25f, 40f, 0L, pressure = 0.8f)))
        assertFalse(dot.isEmpty())
        assertTrue(dot.geometry.isDot)
        val dotBox = assertNotNull(dot.computeBoundingBox())
        assertEquals(25f, (dotBox.xMin + dotBox.xMax) / 2f, 0.001f)
        assertEquals(40f, (dotBox.yMin + dotBox.yMax) / 2f, 0.001f)
        assertTrue(dotBox.width > 0f && dotBox.height > 0f)

        // Coincident duplicate points collapse cleanly into a dot without NaN.
        val dupes =
            InkStroke(
                brush,
                listOf(
                    InkStrokeInput(10f, 10f, 0L, pressure = 0.5f),
                    InkStrokeInput(10f, 10f, 8L, pressure = 0.5f),
                    InkStrokeInput(10f, 10f, 16L, pressure = 0.5f),
                ),
            )
        assertTrue(dupes.geometry.isDot)
        assertNotNull(dupes.computeBoundingBox())

        // Sharp 180-degree hairpin reversal produces finite outline points.
        val hairpin =
            InkStroke(
                brush,
                listOf(
                    InkStrokeInput(0f, 0f, 0L),
                    InkStrokeInput(50f, 0f, 16L),
                    InkStrokeInput(0f, 0f, 32L),
                ),
            )
        assertTrue(hairpin.geometry.ribbonOutlinePoints.all { it.isFinite() })
        assertNotNull(hairpin.computeBoundingBox())
    }

    @Test fun boundingBoxEnclosesPointsAndShiftsWithTranslate() {
        val brush = InkBrush(InkBrushFamily.MARKER, 0xFF112233.toInt(), size = 8f)
        val stroke =
            InkStroke(
                brush,
                listOf(InkStrokeInput(10f, 20f, 0L), InkStrokeInput(110f, 70f, 20L)),
            )
        val box = assertNotNull(stroke.computeBoundingBox())
        assertTrue(box.xMin <= 6f && box.xMax >= 114f)
        assertTrue(box.yMin <= 16f && box.yMax >= 74f)

        val shifted = stroke.translate(15f, -10f)
        val shiftedBox = assertNotNull(shifted.computeBoundingBox())
        assertEquals(box.xMin + 15f, shiftedBox.xMin, 0.01f)
        assertEquals(box.yMin - 10f, shiftedBox.yMin, 0.01f)
        assertEquals(box.xMax + 15f, shiftedBox.xMax, 0.01f)
        assertEquals(box.yMax - 10f, shiftedBox.yMax, 0.01f)
    }

    @Test fun findHitStrokeIndexRespectsSegmentDistanceAndDrawOrder() {
        val pen = InkBrush(InkBrushFamily.PRESSURE_PEN, 0xFF000000.toInt(), size = 4f)
        val horizontal = InkStroke(pen, listOf(InkStrokeInput(0f, 50f, 0L), InkStrokeInput(100f, 50f, 16L)))
        val diagonal = InkStroke(pen, listOf(InkStrokeInput(0f, 0f, 0L), InkStrokeInput(100f, 100f, 16L)))
        val empty = InkStroke(pen, emptyList())
        val dot =
            InkStroke(
                InkBrush(InkBrushFamily.MARKER, 0xFF000000.toInt(), size = 10f),
                listOf(InkStrokeInput(200f, 200f, 0L)),
            )

        val list = listOf(empty, horizontal, diagonal, dot)

        // Empty corner of diagonal's bounding box does not hit diagonal.
        assertNull(findHitStrokeIndex(list, touchX = 0f, touchY = 100f))
        // Touch on horizontal hits horizontal (not shadowed by diagonal's bounding box).
        assertEquals(1, findHitStrokeIndex(list, touchX = 10f, touchY = 50f))
        // Intersection (50, 50): topmost drawn (diagonal, index 2) wins.
        assertEquals(2, findHitStrokeIndex(list, touchX = 50f, touchY = 50f))
        // Dot stroke hit within radius + half brush size (20 + 5 = 25).
        assertEquals(3, findHitStrokeIndex(list, touchX = 224f, touchY = 200f))
        assertNull(findHitStrokeIndex(list, touchX = 226f, touchY = 200f))
    }
}
