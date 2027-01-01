package com.vayunmathur.library.ink

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Pure-JVM serialization round-trip and legacy-format compatibility tests. */
class InkSerializationJvmTest {
    @Test fun bytesRoundTripPreservesEveryField() {
        val original =
            SerializedStroke(
                brushFamily = "highlighter",
                brushSize = 4.5f,
                brushColor = 0xFF336699.toInt(),
                brushEpsilon = 0.25f,
                points =
                    listOf(
                        SerializedPoint(1f, 2f, 0L, pressure = 0.5f, tiltRadians = 0.1f, orientationRadians = 0.2f),
                        SerializedPoint(11f, 22f, 16L),
                    ),
            )
        assertEquals(original, original.toBytes().toSerializedStroke())
    }

    @Test fun allBrushFamiliesRoundTripAndUnknownFallsBackToPressurePen() {
        assertEquals("pressurePen", InkBrushFamily.PRESSURE_PEN.toName())
        assertEquals("highlighter", InkBrushFamily.HIGHLIGHTER.toName())
        assertEquals("marker", InkBrushFamily.MARKER.toName())
        assertEquals("dashedLine", InkBrushFamily.DASHED_LINE.toName())

        for (family in InkBrushFamily.entries) {
            assertEquals(family, family.toName().toBrushFamily())
        }
        assertEquals(InkBrushFamily.PRESSURE_PEN, "airbrush".toBrushFamily())
        assertEquals(InkBrushFamily.PRESSURE_PEN, "pen".toBrushFamily())
        assertEquals(InkBrushFamily.PRESSURE_PEN, "".toBrushFamily())
    }

    @Test fun strokeSerializeDeserializeAndBytesRoundTripAllFields() {
        for (family in InkBrushFamily.entries) {
            val stroke =
                InkStroke(
                    brush = InkBrush(family = family, colorIntArgb = 0xCC123456.toInt(), size = 7.5f, epsilon = 0.2f),
                    inputs =
                        listOf(
                            InkStrokeInput(
                                1f,
                                2f,
                                0L,
                                pressure = 0.35f,
                                tiltRadians = 0.15f,
                                orientationRadians = 0.9f,
                            ),
                            InkStrokeInput(
                                15f,
                                25f,
                                16L,
                                pressure = 0.85f,
                                tiltRadians = 0.25f,
                                orientationRadians = 1.1f,
                            ),
                        ),
                )
            val restored =
                stroke
                    .serialize()
                    .toBytes()
                    .toSerializedStroke()
                    .deserialize()
            assertEquals(stroke, restored)
        }
    }

    @Test fun legacySavedJsonLoadsCleanly() {
        // Exact JSON schema produced by legacy saved strokes, including omitted defaults.
        val legacyJson =
            """{"brushFamily":"pressurePen","brushSize":6.0,"brushColor":-13154481,"brushEpsilon":0.1,""" +
                """"points":[{"x":12.5,"y":34.0,"timeMillis":0},{"x":42.5,"y":64.0,"timeMillis":16,"pressure":0.75}]}"""
        val serialized = legacyJson.encodeToByteArray().toSerializedStroke()
        val stroke = serialized.deserialize()

        assertEquals(InkBrushFamily.PRESSURE_PEN, stroke.brush.family)
        assertEquals(6.0f, stroke.brush.size)
        assertEquals(-13154481, stroke.brush.colorIntArgb)
        assertEquals(0.1f, stroke.brush.epsilon)
        assertEquals(2, stroke.inputs.size)
        assertEquals(1f, stroke.inputs[0].pressure)
        assertEquals(0f, stroke.inputs[0].tiltRadians)
        assertEquals(0f, stroke.inputs[0].orientationRadians)
        assertEquals(0.75f, stroke.inputs[1].pressure)
    }

    @Test fun translateShiftsCoordinatesPreservingBrushAndTelemetry() {
        val original =
            InkStroke(
                brush = InkBrush(InkBrushFamily.MARKER, 0xFF112233.toInt(), 5f, 0.15f),
                inputs =
                    listOf(
                        InkStrokeInput(1f, 2f, 0L, pressure = 0.4f, tiltRadians = 0.2f, orientationRadians = 0.3f),
                        InkStrokeInput(11f, 22f, 16L, pressure = 0.9f, tiltRadians = 0.5f, orientationRadians = 0.6f),
                    ),
            )
        val moved = original.translate(10f, -5f)
        assertEquals(original.brush, moved.brush)
        assertEquals(2, moved.inputs.size)
        assertEquals(11f, moved.inputs[0].x)
        assertEquals(-3f, moved.inputs[0].y)
        assertEquals(0.4f, moved.inputs[0].pressure)
        assertEquals(0.2f, moved.inputs[0].tiltRadians)
        assertEquals(0.3f, moved.inputs[0].orientationRadians)
        assertEquals(21f, moved.inputs[1].x)
        assertEquals(17f, moved.inputs[1].y)
        assertEquals(16L, moved.inputs[1].elapsedTimeMillis)
    }

    @Test fun malformedBrushOrCoordinatesThrowIllegalArgumentException() {
        assertFailsWith<IllegalArgumentException> {
            SerializedStroke("pressurePen", 0f, 0, 0.1f, emptyList()).deserialize()
        }
        assertFailsWith<IllegalArgumentException> {
            SerializedStroke("pressurePen", -3f, 0, 0.1f, emptyList()).deserialize()
        }
        assertFailsWith<IllegalArgumentException> {
            SerializedStroke("pressurePen", Float.NaN, 0, 0.1f, emptyList()).deserialize()
        }
        assertFailsWith<IllegalArgumentException> {
            SerializedStroke("pressurePen", 4f, 0, 0f, emptyList()).deserialize()
        }
        assertFailsWith<IllegalArgumentException> {
            SerializedStroke(
                "pressurePen",
                4f,
                0,
                0.1f,
                listOf(SerializedPoint(Float.NaN, 0f, 0L)),
            ).deserialize()
        }
    }

    @Test fun unknownKeysFromNewerPayloadsAreIgnored() {
        val payload =
            """{"brushFamily":"marker","brushSize":2.0,"brushColor":123,"brushEpsilon":0.5,"points":[],"future":true}"""
        val parsed = payload.encodeToByteArray().toSerializedStroke()
        assertEquals("marker", parsed.brushFamily)
        assertEquals(2f, parsed.brushSize)
        assertTrue(parsed.points.isEmpty())
    }

    @Test fun pointDefaults() {
        val p = SerializedPoint(x = 3f, y = 4f, timeMillis = 9L)
        assertEquals(1f, p.pressure)
        assertEquals(0f, p.tiltRadians)
        assertEquals(0f, p.orientationRadians)
        assertEquals(p, p.copy())
    }

    @Test fun textElementDefaults() {
        val elem = CanvasTextElement(text = "hi", x = 1f, y = 2f, rotation = 0f, color = 7, fontSize = 12f)
        assertEquals("sans-serif", elem.fontFamily)
        assertEquals(false, elem.bold)
        assertEquals(false, elem.italic)
        assertEquals(0, elem.align)
    }
}
