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
private val FINISH_GOLD = Color(0xFFFFD54F)
private val GATE_CYAN = Color(0xFF26E5F5)

/**
 * Compact 2D circuit, sequential Point-to-Point, split-branch & Battle Arena minimap
 * rendered via Compose [Canvas], with horizontal Mirror 150cc flip.
 */
@Composable
fun KartMinimap(
    track: KartTrack,
    modifier: Modifier = Modifier,
    kartPositions: Map<String, Pair<Float, Float>> = emptyMap(),
    order: List<String> = emptyList(),
    localPlayerId: String? = null,
    mirrored: Boolean = false,
) {
    val geom = remember(track.id, mirrored) { KartMinimapMath.geometry(track, mirrored = mirrored) }
    val desc = stringResource(R.string.minimap_desc, track.name)
    val trackAccent = Color(track.accentArgb)
    val splitAccent = trackAccent.copy(alpha = 0.78f)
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
            val outline = geom.primary
            if (outline.size < 3) return@Canvas
            val w = size.width
            val h = size.height

            // Render every branching split path so players can read upcoming forks at a glance!
            for (branchPts in geom.splits) {
                if (branchPts.size < 2) continue
                val bPath = buildPolylinePath(branchPts, w, h, closed = false)
                drawPath(
                    path = bPath,
                    color = roadBg,
                    style = Stroke(width = 6.5f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
                drawPath(
                    path = bPath,
                    color = splitAccent,
                    style = Stroke(width = 3f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }

            // Primary spline (closed for looping circuits, open Start→Finish for Point-to-Point!).
            val path = buildPolylinePath(outline, w, h, closed = geom.isClosed)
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
            if (!track.isArena) {
                val (sx, sz) = outline.first()
                drawCircle(color = Color.White, radius = 4.5f, center = Offset(sx * w, sz * h))
                if (track.isPointToPoint) {
                    val gate1 = outline[outline.size / 3]
                    val gate2 = outline[(outline.size * 2) / 3]
                    drawCircle(color = GATE_CYAN, radius = 3.2f, center = Offset(gate1.first * w, gate1.second * h))
                    drawCircle(color = GATE_CYAN, radius = 3.2f, center = Offset(gate2.first * w, gate2.second * h))
                    val (fx, fz) = outline.last()
                    drawCircle(color = FINISH_GOLD, radius = 5.2f, center = Offset(fx * w, fz * h))
                    drawCircle(color = Color.Black, radius = 2.4f, center = Offset(fx * w, fz * h))
                }
            }
            val seats = if (order.isNotEmpty()) order else kartPositions.keys.toList()
            seats.forEachIndexed { idx, id ->
                if (id == localPlayerId) return@forEachIndexed
                val pos = kartPositions[id] ?: return@forEachIndexed
                val marker = KART_MARKER_COLORS[(idx + 1) % KART_MARKER_COLORS.size]
                drawCircle(color = marker, radius = 5f, center = Offset(pos.first * w, pos.second * h))
            }
            val localPos = localPlayerId?.let { kartPositions[it] }
            if (localPos != null) {
                val center = Offset(localPos.first * w, localPos.second * h)
                drawCircle(color = Color.White, radius = 7.5f, center = center)
                drawCircle(color = KART_MARKER_COLORS[0], radius = 5f, center = center)
            }
        }
    }
}

private fun buildPolylinePath(
    pts: List<Pair<Float, Float>>,
    w: Float,
    h: Float,
    closed: Boolean,
): Path =
    Path().apply {
        val (sx, sz) = pts.first()
        moveTo(sx * w, sz * h)
        for (i in 1 until pts.size) {
            val (px, pz) = pts[i]
            lineTo(px * w, pz * h)
        }
        if (closed) close()
    }
