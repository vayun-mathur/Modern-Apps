package com.vayunmathur.games.hub.ui.components

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import com.vayunmathur.games.hub.data.entities.YuuFaceConfig

/** Draw-scope nose & mouth helpers for [YuuPortrait]. */

internal fun DrawScope.drawYuuNose(
    cx: Float,
    headY: Float,
    rx: Float,
    ry: Float,
    shade: Color,
    config: YuuFaceConfig,
) {
    val ny = headY + ry * 0.18f - (config.noseHeight.coerceIn(0f, 1f) - 0.5f) * ry * 0.14f
    val nr =
        rx *
            when (config.noseStyle.mod(5)) {
                2, 4 -> 0.11f
                3 -> 0.07f
                else -> 0.085f
            }
    drawOval(
        color = shade,
        topLeft = Offset(cx - nr, ny - nr * 0.65f),
        size = Size(nr * 2f, nr * 1.3f),
    )
}

internal fun DrawScope.drawYuuMouth(
    cx: Float,
    headY: Float,
    rx: Float,
    ry: Float,
    config: YuuFaceConfig,
) {
    val my = headY + ry * 0.48f - (config.mouthHeight.coerceIn(0f, 1f) - 0.5f) * ry * 0.16f
    val mw = rx * (0.26f + config.mouthSize.coerceIn(0f, 1f) * 0.24f)
    val lip = Color(config.mouthColor)
    when (config.mouthStyle.mod(5)) {
        1 -> {
            drawOval(
                color = lip,
                topLeft = Offset(cx - mw, my - mw * 0.34f),
                size = Size(mw * 2f, mw * 0.72f),
            )
            drawRoundRect(
                color = Color.White,
                topLeft = Offset(cx - mw * 0.76f, my - mw * 0.22f),
                size = Size(mw * 1.52f, mw * 0.28f),
                cornerRadius = CornerRadius(mw * 0.12f, mw * 0.12f),
            )
        }
        2 -> {
            drawLine(
                color = lip,
                start = Offset(cx - mw * 0.75f, my),
                end = Offset(cx + mw * 0.75f, my),
                strokeWidth = rx * 0.06f,
                cap = StrokeCap.Round,
            )
        }
        3 -> {
            val path =
                Path().apply {
                    moveTo(cx - mw, my - mw * 0.15f)
                    lineTo(cx + mw, my - mw * 0.15f)
                    quadraticTo(cx, my + mw * 1.15f, cx - mw, my - mw * 0.15f)
                    close()
                }
            drawPath(path, color = Color(0xFF4A1B1B))
            drawRect(
                color = Color.White,
                topLeft = Offset(cx - mw * 0.7f, my - mw * 0.14f),
                size = Size(mw * 1.4f, mw * 0.24f),
            )
            drawOval(
                color = Color(0xFFE66B6B),
                topLeft = Offset(cx - mw * 0.42f, my + mw * 0.18f),
                size = Size(mw * 0.84f, mw * 0.32f),
            )
        }
        4 -> {
            val path =
                Path().apply {
                    moveTo(cx - mw * 0.75f, my + mw * 0.1f)
                    quadraticTo(cx + mw * 0.15f, my + mw * 0.25f, cx + mw * 0.9f, my - mw * 0.24f)
                }
            drawPath(path, color = lip, style = Stroke(width = rx * 0.065f, cap = StrokeCap.Round))
        }
        else -> {
            val path =
                Path().apply {
                    moveTo(cx - mw, my - mw * 0.12f)
                    quadraticTo(cx, my + mw * 0.56f, cx + mw, my - mw * 0.12f)
                }
            drawPath(path, color = lip, style = Stroke(width = rx * 0.068f, cap = StrokeCap.Round))
        }
    }
}
