package com.vayunmathur.findfamily.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import com.vayunmathur.findfamily.domain.WearRelativeProjection
import com.vayunmathur.library.wearlink.findfamily.WearPerson
import com.vayunmathur.library.wearlink.findfamily.WearRegion
import com.vayunmathur.library.wearlink.findfamily.wearIsStale
import com.vayunmathur.library.wearlink.findfamily.wearRelativeOffsetMeters

private val CentreColor = Color(0xFF4DA3FF)
private val PersonColor = Color(0xFF7EE081)
private val StaleColor = Color(0xFF9AA3AD)
private val RingColor = Color(0xFF394149)
private val MarkerLabelColor = Color(0xFF101613)

private const val DEFAULT_MARKER_RADIUS_PX = 10f
private const val CENTRE_MARKER_RADIUS_PX = 11f
private const val HIGHLIGHTED_MARKER_RADIUS_PX = 13f
private const val MARKER_STROKE_PX = 2f
internal const val WEAR_CANVAS_MARKER_INSET_PX = HIGHLIGHTED_MARKER_RADIUS_PX + MARKER_STROKE_PX

/**
 * Relative-position renderer: no basemap is faked — people are plotted
 * as labelled markers (first initial) at their true metres east/north
 * of the region centre, with the centre (you, when located) in the
 * middle. [highlightId] draws one person larger (detail view). Markers
 * outside the region radius are clamped to the rim, never hidden.
 */
@Composable
fun WearRelativeCanvas(
    region: WearRegion,
    people: List<WearPerson>,
    nowMillis: Long,
    highlightId: Long? = null,
) {
    val textMeasurer = rememberTextMeasurer()
    Canvas(Modifier.fillMaxSize()) {
        drawRect(Color(0xFF101613))
        if (!region.hasCenter) return@Canvas
        val projection = WearRelativeProjection(
            viewportWidthPx = size.width,
            viewportHeightPx = size.height,
            radiusM = region.radiusM,
            insetPx = WEAR_CANVAS_MARKER_INSET_PX,
        )
        val centerOffset = Offset(size.width / 2f, size.height / 2f)
        // Range rings at 1/3, 2/3, and full inset radius for scale honesty.
        for (fraction in listOf(1f / 3f, 2f / 3f, 1f)) {
            drawCircle(
                RingColor,
                radius = projection.plotRadiusPx * fraction,
                center = centerOffset,
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.5f),
            )
        }
        // North tick at the top of the outer range ring.
        val topRimY = size.height / 2f - projection.plotRadiusPx
        drawLine(
            Color.White,
            Offset(size.width / 2f, topRimY),
            Offset(size.width / 2f, topRimY + 12f),
            strokeWidth = 3f,
        )
        var drewSelfAtCentre = false
        for (person in people) {
            val lat = person.latE7 ?: continue
            val lon = person.lonE7 ?: continue
            var (east, north) = wearRelativeOffsetMeters(region.centerLatE7, region.centerLonE7, lat, lon)
            if (!projection.inside(east, north)) {
                val scale = region.radiusM / kotlin.math.sqrt(east * east + north * north)
                east *= scale
                north *= scale
            }
            val (x, y) = projection.project(east, north)
            val stale = wearIsStale(person, nowMillis)
            val isCentre = person.isSelf
            if (isCentre) drewSelfAtCentre = true
            val highlighted = person.id == highlightId
            val radius = when {
                highlighted -> HIGHLIGHTED_MARKER_RADIUS_PX
                isCentre -> CENTRE_MARKER_RADIUS_PX
                else -> DEFAULT_MARKER_RADIUS_PX
            }
            drawCircle(Color.White, radius = radius + MARKER_STROKE_PX, center = Offset(x, y))
            drawCircle(
                when {
                    isCentre -> CentreColor
                    stale -> StaleColor
                    else -> PersonColor
                },
                radius = radius,
                center = Offset(x, y),
            )
            val initial = wearMarkerInitial(person.name)
            val layout = textMeasurer.measure(
                text = initial,
                style = TextStyle(
                    color = MarkerLabelColor,
                    fontSize = (radius * 1.15f).toSp(),
                    fontWeight = FontWeight.Bold,
                ),
            )
            drawText(
                textLayoutResult = layout,
                topLeft = Offset(
                    x - layout.size.width / 2f,
                    y - layout.size.height / 2f,
                ),
            )
        }
        // Centre dot when self has no separate marker at the exact centre.
        if (!drewSelfAtCentre) {
            drawCircle(Color.White, radius = 5f, center = centerOffset)
            drawCircle(CentreColor, radius = 3.5f, center = centerOffset)
        }
    }
}

/** One-letter marker label for a person (initial), "?" when blank. */
fun wearMarkerInitial(name: String): String =
    name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?"
