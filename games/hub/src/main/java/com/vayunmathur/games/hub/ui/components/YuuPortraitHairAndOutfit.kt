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

/** Draw-scope hair & outfit helpers for [YuuPortrait]. */

internal fun DrawScope.drawYuuBackHair(
    cx: Float,
    headY: Float,
    rx: Float,
    ry: Float,
    config: YuuFaceConfig,
) {
    val style = config.hairStyle.mod(12)
    if (style == 7) return
    val hair = darken(Color(config.hairColor), 0.88f)
    when (style) {
        3 ->
            drawRoundRect(
                color = hair,
                topLeft = Offset(cx - rx * 1.18f, headY - ry * 0.6f),
                size = Size(rx * 2.36f, ry * 1.75f),
                cornerRadius = CornerRadius(rx * 0.6f, rx * 0.6f),
            )
        4 ->
            drawRoundRect(
                color = hair,
                topLeft = Offset(cx - rx * 1.24f, headY - ry * 0.65f),
                size = Size(rx * 2.48f, ry * 2.35f),
                cornerRadius = CornerRadius(rx * 0.55f, rx * 0.55f),
            )
        5 -> {
            val offsets =
                listOf(
                    Offset(-0.78f, -0.58f),
                    Offset(0.78f, -0.58f),
                    Offset(-0.92f, 0.05f),
                    Offset(0.92f, 0.05f),
                    Offset(0f, -0.82f),
                )
            for (o in offsets) {
                drawCircle(color = hair, radius = rx * 0.64f, center = Offset(cx + o.x * rx, headY + o.y * ry))
            }
        }
        8 ->
            drawOval(
                color = hair,
                topLeft = Offset(cx + rx * 0.45f, headY - ry * 0.35f),
                size = Size(rx * 0.85f, ry * 1.65f),
            )
        9 -> for (s in listOf(-1f, 1f)) {
            drawCircle(color = hair, radius = rx * 0.46f, center = Offset(cx + s * rx * 1.12f, headY - ry * 0.35f))
        }
    }
}

internal fun DrawScope.drawYuuFrontHair(
    cx: Float,
    headY: Float,
    rx: Float,
    ry: Float,
    parallax: Float,
    config: YuuFaceConfig,
) {
    val style = config.hairStyle.mod(12)
    if (style == 7) return
    val hair = Color(config.hairColor)
    val accent = Color(config.accentColor)
    val hx = cx + parallax * 0.35f

    if (style != 5 && style != 11) {
        drawArc(
            color = hair,
            startAngle = 185f,
            sweepAngle = 170f,
            useCenter = true,
            topLeft = Offset(hx - rx * 1.08f, headY - ry * 1.18f),
            size = Size(rx * 2.16f, ry * 1.38f),
        )
    }
    when (style) {
        1 -> {
            val spikes =
                Path().apply {
                    moveTo(hx - rx * 0.95f, headY - ry * 0.55f)
                    lineTo(hx - rx * 0.62f, headY - ry * 1.38f)
                    lineTo(hx - rx * 0.25f, headY - ry * 0.85f)
                    lineTo(hx, headY - ry * 1.48f)
                    lineTo(hx + rx * 0.28f, headY - ry * 0.85f)
                    lineTo(hx + rx * 0.65f, headY - ry * 1.35f)
                    lineTo(hx + rx * 0.95f, headY - ry * 0.55f)
                    close()
                }
            drawPath(spikes, color = hair)
        }
        2 ->
            drawOval(
                color = hair,
                topLeft = Offset(hx - rx * 1.0f, headY - ry * 1.12f),
                size = Size(rx * 1.55f, ry * 0.66f),
            )
        5 -> for (dx in listOf(-0.62f, -0.2f, 0.24f, 0.64f)) {
            drawCircle(color = hair, radius = rx * 0.44f, center = Offset(hx + dx * rx, headY - ry * 0.86f))
        }
        6 -> {
            drawCircle(color = hair, radius = rx * 0.42f, center = Offset(hx, headY - ry * 1.36f))
            drawRoundRect(
                color = accent,
                topLeft = Offset(hx - rx * 0.34f, headY - ry * 1.06f),
                size = Size(rx * 0.68f, ry * 0.14f),
                cornerRadius = CornerRadius(rx * 0.08f, rx * 0.08f),
            )
        }
        10 ->
            drawOval(
                color = hair,
                topLeft = Offset(hx - rx * 0.88f, headY - ry * 1.46f),
                size = Size(rx * 1.76f, ry * 0.86f),
            )
        11 ->
            drawRoundRect(
                color = hair,
                topLeft = Offset(hx - rx * 0.28f, headY - ry * 1.52f),
                size = Size(rx * 0.56f, ry * 0.92f),
                cornerRadius = CornerRadius(rx * 0.22f, rx * 0.22f),
            )
    }
}

internal fun DrawScope.drawYuuOutfit(
    cx: Float,
    topY: Float,
    s: Float,
    config: YuuFaceConfig,
) {
    val shirt = Color(config.shirtColor)
    val accent = Color(config.accentColor)
    val widthScale = 0.88f + config.bodyWeight.coerceIn(0f, 1f) * 0.26f
    val bodyW = s * 0.66f * widthScale
    val bodyH = s * 0.44f

    drawRoundRect(
        color = shirt,
        topLeft = Offset(cx - bodyW * 0.5f, topY),
        size = Size(bodyW, bodyH),
        cornerRadius = CornerRadius(bodyW * 0.32f, bodyW * 0.32f),
    )

    when (config.outfitStyle.mod(4)) {
        0 ->
            drawArc(
                color = accent,
                startAngle = 0f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = Offset(cx - s * 0.12f, topY - s * 0.04f),
                size = Size(s * 0.24f, s * 0.11f),
                style = Stroke(width = s * 0.028f, cap = StrokeCap.Round),
            )
        1 -> {
            drawRoundRect(
                color = accent,
                topLeft = Offset(cx - s * 0.15f, topY - s * 0.02f),
                size = Size(s * 0.30f, s * 0.075f),
                cornerRadius = CornerRadius(s * 0.04f, s * 0.04f),
            )
            for (side in listOf(-1f, 1f)) {
                drawLine(
                    color = accent,
                    start = Offset(cx + side * s * 0.06f, topY + s * 0.05f),
                    end = Offset(cx + side * s * 0.06f, topY + s * 0.21f),
                    strokeWidth = s * 0.018f,
                    cap = StrokeCap.Round,
                )
            }
        }
        2 -> {
            drawRect(color = accent, topLeft = Offset(cx - s * 0.09f, topY), size = Size(s * 0.18f, bodyH))
            val lapelShade = darken(shirt, 0.84f)
            for (side in listOf(-1f, 1f)) {
                val p =
                    Path().apply {
                        moveTo(cx + side * s * 0.09f, topY)
                        lineTo(cx + side * s * 0.19f, topY + s * 0.04f)
                        lineTo(cx + side * s * 0.11f, topY + s * 0.22f)
                        close()
                    }
                drawPath(p, color = lapelShade)
            }
        }
        else -> {
            drawRect(
                color = accent,
                topLeft = Offset(cx - bodyW * 0.5f, topY + s * 0.13f),
                size =
                    Size(
                        bodyW,
                        s * 0.065f,
                    ),
            )
            val vneck =
                Path().apply {
                    moveTo(cx - s * 0.11f, topY)
                    lineTo(cx, topY + s * 0.09f)
                    lineTo(cx + s * 0.11f, topY)
                }
            drawPath(vneck, color = accent, style = Stroke(width = s * 0.026f, cap = StrokeCap.Round))
        }
    }
}
