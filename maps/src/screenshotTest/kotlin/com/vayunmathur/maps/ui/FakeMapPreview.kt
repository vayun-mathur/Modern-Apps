package com.vayunmathur.maps.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke

/**
 * SCREENSHOT-ONLY fake basemap scene.
 *
 * Lives in `src/screenshotTest`, so it never ships in the APK. The real map
 * is a Vulkan surface over the `.mamaps` archive, which Layoutlib cannot
 * render, so listing captures previously showed the real search / route /
 * navigation chrome over a flat empty surface. A still street-map scene
 * behind that real chrome is representative, so this draws one: fixed city
 * blocks, roads, a river, a park and a route line, all from fractions of
 * the canvas size — no tiles, no randomness, no time, byte-stable renders.
 * It is a synthetic illustration, not a claim that the real renderer ran.
 */
@Composable
internal fun FakeMapPreview(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height

        // Land / block base.
        drawRect(Color(0xFFEDE8DD))
        // Park, lower left.
        drawRect(Color(0xFFC8E2B8), topLeft = Offset(w * 0.04f, h * 0.58f), size = Size(w * 0.30f, h * 0.34f))
        // River, diagonal band across the top right.
        val river = Path().apply {
            moveTo(w * 0.52f, 0f)
            lineTo(w, 0f)
            lineTo(w, h * 0.30f)
            lineTo(w * 0.78f, h * 0.38f)
            lineTo(w * 0.60f, h * 0.16f)
            close()
        }
        drawPath(river, Color(0xFFA9CCE8))

        // Minor streets: fixed grid.
        val minor = Color(0xFFFFFFFF)
        for (i in 1..6) {
            val x = w * i / 7f
            drawLine(minor, Offset(x, 0f), Offset(x + w * 0.04f, h), strokeWidth = w * 0.012f)
        }
        for (i in 1..8) {
            val y = h * i / 9f
            drawLine(minor, Offset(0f, y), Offset(w, y - h * 0.03f), strokeWidth = w * 0.012f)
        }
        // Major roads with casing.
        val roads = listOf(
            Offset(0f, h * 0.42f) to Offset(w, h * 0.34f),
            Offset(w * 0.30f, 0f) to Offset(w * 0.38f, h),
            Offset(0f, h * 0.72f) to Offset(w, h * 0.82f),
        )
        roads.forEach { (a, b) ->
            drawLine(Color(0xFFD8CFBC), a, b, strokeWidth = w * 0.045f)
            drawLine(Color(0xFFFFF6D8), a, b, strokeWidth = w * 0.034f)
        }

        // Route line the chrome is giving directions for.
        val route = Path().apply {
            moveTo(w * 0.16f, h * 0.92f)
            lineTo(w * 0.34f, h * 0.62f)
            lineTo(w * 0.36f, h * 0.40f)
            lineTo(w * 0.62f, h * 0.36f)
            lineTo(w * 0.80f, h * 0.22f)
        }
        drawPath(route, Color(0xFF2F6FDE), style = Stroke(width = w * 0.016f, cap = StrokeCap.Round))
        // Start dot + destination pin.
        drawCircle(Color(0xFF2F6FDE), radius = w * 0.014f, center = Offset(w * 0.16f, h * 0.92f))
        drawCircle(Color.White, radius = w * 0.008f, center = Offset(w * 0.16f, h * 0.92f))
        drawCircle(Color(0xFFE53935), radius = w * 0.020f, center = Offset(w * 0.80f, h * 0.22f))
        drawCircle(Color.White, radius = w * 0.009f, center = Offset(w * 0.80f, h * 0.22f))
    }
}
