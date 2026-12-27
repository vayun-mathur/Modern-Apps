package com.vayunmathur.games.kart.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.vayunmathur.games.kart.R
import com.vayunmathur.games.kart.data.KartTrack
import com.vayunmathur.games.kart.domain.KartMinimapMath
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing

private val KART_MARKER_COLORS =
    listOf(
        Color(0xFFE53935),
        Color(0xFF2979FF),
        Color(0xFF43A047),
        Color(0xFFFFCA28),
        Color(0xFFAB47BC),
        Color(0xFFFF7043),
        Color(0xFF26C6DA),
        Color(0xFFECEFF1),
    )

/**
 * Compact 2D circuit minimap rendered via Compose [Canvas].
 *
 * Used both as a track silhouette preview in the Lobby and as a live race radar showing
 * every kart's real-time position around the closed loop.
 */
@Composable
fun KartMinimap(
    track: KartTrack,
    modifier: Modifier = Modifier,
    kartPositions: Map<String, Pair<Float, Float>> = emptyMap(),
    order: List<String> = emptyList(),
    localPlayerId: String? = null,
) {
    val outline = remember(track.id) { KartMinimapMath.outline(track) }
    val desc = stringResource(R.string.minimap_desc, track.name)
    val trackAccent = Color(track.accentArgb)
    val roadBg = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.22f)
    val containerBg = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)

    Box(
        modifier =
            modifier
                .background(containerBg, RoundedCornerShape(Spacing.sm))
                .padding(Spacing.xs)
                .semantics { contentDescription = desc },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            if (outline.size < 3) return@Canvas
            val w = size.width
            val h = size.height
            val path =
                Path().apply {
                    val (sx, sz) = outline.first()
                    moveTo(sx * w, sz * h)
                    for (i in 1 until outline.size) {
                        val (px, pz) = outline[i]
                        lineTo(px * w, pz * h)
                    }
                    close()
                }
            drawPath(
                path = path,
                color = roadBg,
                style = Stroke(width = 9f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            drawPath(
                path = path,
                color = trackAccent,
                style = Stroke(width = 4.5f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )

            // Start / finish line marker at outline[0].
            val (fx, fz) = outline.first()
            drawCircle(
                color = Color.White,
                radius = 4.5f,
                center = Offset(fx * w, fz * h),
            )

            // Draw rival karts first, then local player on top with white halo.
            val seats = if (order.isNotEmpty()) order else kartPositions.keys.toList()
            seats.forEachIndexed { idx, id ->
                if (id == localPlayerId) return@forEachIndexed
                val pos = kartPositions[id] ?: return@forEachIndexed
                val marker = KART_MARKER_COLORS[(idx + 1) % KART_MARKER_COLORS.size]
                drawCircle(
                    color = marker,
                    radius = 5.5f,
                    center = Offset(pos.first * w, pos.second * h),
                )
            }
            val localPos = localPlayerId?.let { kartPositions[it] }
            if (localPos != null) {
                val center = Offset(localPos.first * w, localPos.second * h)
                drawCircle(color = Color.White, radius = 8f, center = center)
                drawCircle(color = KART_MARKER_COLORS[0], radius = 5.5f, center = center)
            }
        }
    }
}
