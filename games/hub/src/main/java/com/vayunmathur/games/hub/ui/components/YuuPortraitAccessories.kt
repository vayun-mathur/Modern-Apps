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

/** Draw-scope glasses, facial hair, and headwear helpers for [YuuPortrait]. */

internal fun DrawScope.drawYuuGlasses(
    cx: Float,
    headY: Float,
    rx: Float,
    ry: Float,
    config: YuuFaceConfig,
) {
    val style = config.glassesStyle.coerceIn(0, 6)
    if (style == 0) return
    val frame = Color(config.glassesColor)
    val lens = if (style == 3) Color(0xCC18202A) else Color(0x389AD4F8)
    val eyeSpacing = rx * (0.30f + config.eyeSpacing.coerceIn(0f, 1f) * 0.16f)
    val eyeY = headY - ry * 0.05f - (config.eyeHeight.coerceIn(0f, 1f) - 0.5f) * ry * 0.18f
    val lw = rx * 0.34f
    val lh = ry * if (style == 1) 0.32f else 0.26f
    val stroke = Stroke(width = rx * 0.055f)

    drawLine(
        color = frame,
        start = Offset(cx - eyeSpacing + lw * 0.5f, eyeY),
        end = Offset(cx + eyeSpacing - lw * 0.5f, eyeY),
        strokeWidth = rx * 0.055f,
    )
    for (side in listOf(-1f, 1f)) {
        val lx = cx + side * eyeSpacing
        when (style) {
            1 -> {
                drawCircle(color = lens, radius = lw * 0.56f, center = Offset(lx, eyeY))
                drawCircle(color = frame, radius = lw * 0.56f, center = Offset(lx, eyeY), style = stroke)
            }
            4 -> {
                drawRoundRect(
                    color = lens,
                    topLeft = Offset(lx - lw * 0.56f, eyeY - lh * 0.5f),
                    size = Size(lw * 1.12f, lh),
                    cornerRadius = CornerRadius(lw * 0.16f, lw * 0.16f),
                )
                drawLine(
                    color = frame,
                    start = Offset(lx - lw * 0.58f, eyeY - lh * 0.48f),
                    end = Offset(lx + lw * 0.58f, eyeY - lh * 0.48f),
                    strokeWidth = rx * 0.08f,
                    cap = StrokeCap.Round,
                )
            }
            else -> {
                val corner = if (style == 3) lw * 0.36f else lw * 0.16f
                drawRoundRect(
                    color = lens,
                    topLeft = Offset(lx - lw * 0.56f, eyeY - lh * 0.5f),
                    size = Size(lw * 1.12f, lh),
                    cornerRadius = CornerRadius(corner, corner),
                )
                drawRoundRect(
                    color = frame,
                    topLeft = Offset(lx - lw * 0.56f, eyeY - lh * 0.5f),
                    size = Size(lw * 1.12f, lh),
                    cornerRadius = CornerRadius(corner, corner),
                    style = stroke,
                )
            }
        }
    }
}

internal fun DrawScope.drawYuuBeard(
    cx: Float,
    headY: Float,
    rx: Float,
    ry: Float,
    config: YuuFaceConfig,
) {
    val style = config.beardStyle.coerceIn(0, 5)
    if (style == 0) return
    val beard = darken(Color(config.browColor), 0.92f)
    when (style) {
        1 ->
            drawOval(
                color = beard,
                topLeft = Offset(cx - rx * 0.36f, headY + ry * 0.28f),
                size = Size(rx * 0.72f, ry * 0.15f),
            )
        2 -> {
            drawOval(
                color = beard,
                topLeft = Offset(cx - rx * 0.30f, headY + ry * 0.28f),
                size = Size(rx * 0.60f, ry * 0.12f),
            )
            drawOval(
                color = beard,
                topLeft = Offset(cx - rx * 0.32f, headY + ry * 0.58f),
                size = Size(rx * 0.64f, ry * 0.44f),
            )
        }
        3 ->
            drawArc(
                color = beard,
                startAngle = 0f,
                sweepAngle = 180f,
                useCenter = true,
                topLeft = Offset(cx - rx * 0.98f, headY + ry * 0.08f),
                size = Size(rx * 1.96f, ry * 1.02f),
            )
        4 ->
            drawArc(
                color = beard.copy(alpha = 0.45f),
                startAngle = 10f,
                sweepAngle = 160f,
                useCenter = true,
                topLeft = Offset(cx - rx * 0.94f, headY + ry * 0.20f),
                size = Size(rx * 1.88f, ry * 0.86f),
            )
        else ->
            drawOval(
                color = beard,
                topLeft = Offset(cx - rx * 0.18f, headY + ry * 0.64f),
                size = Size(rx * 0.36f, ry * 0.30f),
            )
    }
}

internal fun DrawScope.drawYuuHat(
    cx: Float,
    headY: Float,
    rx: Float,
    ry: Float,
    parallax: Float,
    config: YuuFaceConfig,
) {
    val style = config.hatStyle.coerceIn(0, 5)
    if (style == 0) return
    val hat = Color(config.hatColor)
    val accent = if (style == 3) Color(0xFFF6C63D) else Color(config.accentColor)
    val hx = cx + parallax * 0.4f

    when (style) {
        1 -> {
            drawArc(
                color = hat,
                startAngle = 180f,
                sweepAngle = 180f,
                useCenter = true,
                topLeft = Offset(hx - rx * 1.08f, headY - ry * 1.38f),
                size = Size(rx * 2.16f, ry * 1.32f),
            )
            drawRoundRect(
                color = darken(hat, 0.86f),
                topLeft = Offset(hx - rx * 1.15f, headY - ry * 0.78f),
                size = Size(rx * 2.30f, ry * 0.22f),
                cornerRadius = CornerRadius(rx * 0.14f, rx * 0.14f),
            )
            drawCircle(color = accent, radius = rx * 0.14f, center = Offset(hx, headY - ry * 0.98f))
        }
        2 -> {
            drawArc(
                color = hat,
                startAngle = 180f,
                sweepAngle = 180f,
                useCenter = true,
                topLeft = Offset(hx - rx * 1.06f, headY - ry * 1.44f),
                size = Size(rx * 2.12f, ry * 1.44f),
            )
            drawRoundRect(
                color = accent,
                topLeft = Offset(hx - rx * 1.12f, headY - ry * 0.86f),
                size = Size(rx * 2.24f, ry * 0.26f),
                cornerRadius = CornerRadius(rx * 0.14f, rx * 0.14f),
            )
            drawCircle(color = accent, radius = rx * 0.24f, center = Offset(hx, headY - ry * 1.50f))
        }
        3 -> {
            val crown =
                Path().apply {
                    moveTo(hx - rx * 0.76f, headY - ry * 0.84f)
                    lineTo(hx - rx * 0.64f, headY - ry * 1.46f)
                    lineTo(hx - rx * 0.28f, headY - ry * 1.12f)
                    lineTo(hx, headY - ry * 1.58f)
                    lineTo(hx + rx * 0.28f, headY - ry * 1.12f)
                    lineTo(hx + rx * 0.64f, headY - ry * 1.46f)
                    lineTo(hx + rx * 0.76f, headY - ry * 0.84f)
                    close()
                }
            drawPath(crown, color = accent)
            drawCircle(color = hat, radius = rx * 0.12f, center = Offset(hx, headY - ry * 1.02f))
        }
        4 -> {
            drawArc(
                color = hat,
                startAngle = 180f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = Offset(hx - rx * 1.18f, headY - ry * 1.24f),
                size = Size(rx * 2.36f, ry * 2.15f),
                style = Stroke(width = rx * 0.16f, cap = StrokeCap.Round),
            )
            for (side in listOf(-1f, 1f)) {
                drawRoundRect(
                    color = hat,
                    topLeft = Offset(hx + side * rx * 1.04f - rx * 0.18f, headY - ry * 0.24f),
                    size = Size(rx * 0.36f, ry * 0.64f),
                    cornerRadius = CornerRadius(rx * 0.16f, rx * 0.16f),
                )
                drawRoundRect(
                    color = accent,
                    topLeft = Offset(hx + side * rx * 1.12f - rx * 0.08f, headY - ry * 0.12f),
                    size = Size(rx * 0.16f, ry * 0.40f),
                    cornerRadius = CornerRadius(rx * 0.08f, rx * 0.08f),
                )
            }
        }
        else -> {
            drawRoundRect(
                color = hat,
                topLeft = Offset(hx - rx * 1.04f, headY - ry * 0.84f),
                size = Size(rx * 2.08f, ry * 0.22f),
                cornerRadius = CornerRadius(rx * 0.10f, rx * 0.10f),
            )
            drawRoundRect(
                color = accent,
                topLeft = Offset(hx - rx * 0.24f, headY - ry * 0.80f),
                size = Size(rx * 0.48f, ry * 0.14f),
                cornerRadius = CornerRadius(rx * 0.06f, rx * 0.06f),
            )
        }
    }
}
