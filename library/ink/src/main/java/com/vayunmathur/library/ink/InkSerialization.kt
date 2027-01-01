package com.vayunmathur.library.ink

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Serializable form of an ink stroke: brush settings plus sampled points. */
@Serializable
data class SerializedStroke(
    val brushFamily: String,
    val brushSize: Float,
    val brushColor: Int,
    val brushEpsilon: Float,
    val points: List<SerializedPoint>,
)

/** Serializable sampled point of a stroke, with timing and stylus orientation. */
@Serializable
data class SerializedPoint(
    val x: Float,
    val y: Float,
    val timeMillis: Long,
    val pressure: Float = 1f,
    val tiltRadians: Float = 0f,
    val orientationRadians: Float = 0f,
)

private val brushFamilyMap: Map<String, InkBrushFamily> =
    mapOf(
        "pressurePen" to InkBrushFamily.PRESSURE_PEN,
        "highlighter" to InkBrushFamily.HIGHLIGHTER,
        "marker" to InkBrushFamily.MARKER,
        "dashedLine" to InkBrushFamily.DASHED_LINE,
    )

private val reverseBrushFamilyMap: Map<InkBrushFamily, String> =
    brushFamilyMap.entries.associate { (name, family) -> family to name }

fun InkBrushFamily.toName(): String = reverseBrushFamilyMap[this] ?: "pressurePen"

fun String.toBrushFamily(): InkBrushFamily = brushFamilyMap[this] ?: InkBrushFamily.PRESSURE_PEN

fun InkStroke.serialize(): SerializedStroke {
    val points =
        inputs.map { si ->
            SerializedPoint(
                x = si.x,
                y = si.y,
                timeMillis = si.elapsedTimeMillis,
                pressure = si.pressure,
                tiltRadians = si.tiltRadians,
                orientationRadians = si.orientationRadians,
            )
        }
    return SerializedStroke(
        brushFamily = brush.family.toName(),
        brushSize = brush.size,
        brushColor = brush.colorIntArgb,
        brushEpsilon = brush.epsilon,
        points = points,
    )
}

fun SerializedStroke.deserialize(): InkStroke {
    val brush =
        InkBrush(
            family = brushFamily.toBrushFamily(),
            colorIntArgb = brushColor,
            size = brushSize,
            epsilon = brushEpsilon,
        )
    val strokeInputs =
        points.map { p ->
            InkStrokeInput(
                x = p.x,
                y = p.y,
                elapsedTimeMillis = p.timeMillis,
                pressure = p.pressure,
                tiltRadians = p.tiltRadians,
                orientationRadians = p.orientationRadians,
            )
        }
    return InkStroke(brush, strokeInputs)
}

private val json = Json { ignoreUnknownKeys = true }

fun SerializedStroke.toBytes(): ByteArray = json.encodeToString(this).encodeToByteArray()

fun ByteArray.toSerializedStroke(): SerializedStroke = json.decodeFromString(this.decodeToString())

fun InkStroke.translate(
    dx: Float,
    dy: Float,
): InkStroke =
    InkStroke(
        brush = brush,
        inputs = inputs.map { si -> si.copy(x = si.x + dx, y = si.y + dy) },
    )
