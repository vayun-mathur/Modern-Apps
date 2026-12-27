package com.vayunmathur.games.hub.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import com.vayunmathur.games.hub.data.entities.YuuFaceConfig
import kotlin.math.sin

/**
 * Stylized 2D vector portrait fallback for [YuuFaceConfig].
 *
 * Used underneath [com.vayunmathur.library.avatar.components.YuuAvatar3D] for Layoutlib
 * previews, screenshot metadata captures, variant thumbnails, and non-GPU hosts so every
 * Yuu renders expressively with all traits, accessories, and outfits visible.
 */
@Composable
fun YuuPortrait(
    config: YuuFaceConfig,
    modifier: Modifier = Modifier,
    yawRadians: Float = 0f,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val s = minOf(w, h)
        if (s <= 0f) return@Canvas

        val cx = w * 0.5f
        val headY = h * 0.45f
        val parallax = sin(yawRadians) * s * 0.045f

        drawPortraitBackdrop(cx, h, s, config)

        val headRx = s * faceWidthFactor(config.faceShape)
        val headRy = s * faceHeightFactor(config.faceShape)
        val skin = Color(config.skinTone)
        val skinShade = darken(skin, 0.86f)

        drawYuuBackHair(cx, headY, headRx, headRy, config)
        drawYuuOutfit(cx, headY + headRy * 0.92f, s, config)

        // Neck
        val neckW = s * 0.16f
        val neckH = s * 0.16f
        drawRoundRect(
            color = skinShade,
            topLeft = Offset(cx - neckW * 0.5f, headY + headRy * 0.72f),
            size = Size(neckW, neckH),
            cornerRadius = CornerRadius(neckW * 0.4f, neckW * 0.4f),
        )

        // Sculpted ears
        val earR = s * (0.048f + config.earSize.coerceIn(0f, 1f) * 0.028f)
        for (side in listOf(-1f, 1f)) {
            val ex = cx + side * (headRx * 0.96f) - parallax * 0.25f
            val ey = headY + headRy * 0.06f
            drawOval(
                color = skin,
                topLeft = Offset(ex - earR, ey - earR * 1.25f),
                size = Size(earR * 2f, earR * 2.5f),
            )
            drawOval(
                color = skinShade,
                topLeft = Offset(ex - earR * 0.45f, ey - earR * 0.6f),
                size = Size(earR * 0.9f, earR * 1.2f),
            )
        }

        // Head base + soft top highlight
        drawOval(
            color = skin,
            topLeft = Offset(cx - headRx, headY - headRy),
            size = Size(headRx * 2f, headRy * 2f),
        )
        drawOval(
            brush =
                Brush.radialGradient(
                    colors = listOf(Color.White.copy(alpha = 0.18f), Color.Transparent),
                    center = Offset(cx - headRx * 0.25f, headY - headRy * 0.35f),
                    radius = headRx * 1.2f,
                ),
            topLeft = Offset(cx - headRx, headY - headRy),
            size = Size(headRx * 2f, headRy * 2f),
        )

        val faceCx = cx + parallax
        drawOverlays(faceCx, headY, headRx, headRy, config)
        drawYuuBeard(faceCx, headY, headRx, headRy, config)
        drawEyesAndBrows(faceCx, headY, headRx, headRy, config)
        drawYuuNose(faceCx, headY, headRx, headRy, skinShade, config)
        drawYuuMouth(faceCx, headY, headRx, headRy, config)
        drawYuuFrontHair(cx, headY, headRx, headRy, parallax, config)
        drawYuuGlasses(faceCx, headY, headRx, headRy, config)
        drawYuuHat(cx, headY, headRx, headRy, parallax, config)
    }
}

private fun DrawScope.drawPortraitBackdrop(
    cx: Float,
    h: Float,
    s: Float,
    config: YuuFaceConfig,
) {
    val tint = Color(config.shirtColor)
    drawRect(
        brush =
            Brush.verticalGradient(
                colors =
                    listOf(
                        tint.copy(alpha = 0.20f),
                        tint.copy(alpha = 0.08f),
                    ),
            ),
    )
    drawCircle(
        color = Color.White.copy(alpha = 0.10f),
        radius = s * 0.44f,
        center = Offset(cx, h * 0.44f),
    )
}

private fun DrawScope.drawOverlays(
    cx: Float,
    headY: Float,
    rx: Float,
    ry: Float,
    config: YuuFaceConfig,
) {
    if (config.blushStyle > 0) {
        val alpha = 0.22f + (config.blushStyle.coerceIn(1, 3) * 0.08f)
        val blush = Color(0xFFF07B7B).copy(alpha = alpha)
        for (side in listOf(-1f, 1f)) {
            drawOval(
                color = blush,
                topLeft = Offset(cx + side * rx * 0.52f - rx * 0.16f, headY + ry * 0.16f),
                size = Size(rx * 0.32f, ry * 0.16f),
            )
        }
    }
    if (config.moleStyle > 0) {
        val side = if (config.moleStyle % 2 == 0) -1f else 1f
        drawCircle(
            color = Color(0xFF3A241A),
            radius = rx * 0.042f,
            center = Offset(cx + side * rx * 0.42f, headY + ry * 0.28f),
        )
    }
    if (config.wrinkleStyle > 0) {
        val lineColor = Color(0xFF4A3326).copy(alpha = 0.28f)
        val lines = config.wrinkleStyle.coerceIn(1, 3)
        for (i in 0 until lines) {
            val y = headY - ry * (0.48f - i * 0.07f)
            drawLine(
                color = lineColor,
                start = Offset(cx - rx * 0.32f, y),
                end = Offset(cx + rx * 0.32f, y),
                strokeWidth = rx * 0.03f,
                cap = StrokeCap.Round,
            )
        }
    }
}

private fun DrawScope.drawEyesAndBrows(
    cx: Float,
    headY: Float,
    rx: Float,
    ry: Float,
    config: YuuFaceConfig,
) {
    val eyeSpacing = rx * (0.30f + config.eyeSpacing.coerceIn(0f, 1f) * 0.16f)
    val eyeY = headY - ry * 0.05f - (config.eyeHeight.coerceIn(0f, 1f) - 0.5f) * ry * 0.18f
    val eyeR = rx * (0.125f + config.eyeSize.coerceIn(0f, 1f) * 0.065f)
    val iris = Color(config.eyeColor)
    val dark = Color(0xFF1F1814)
    val archetype = config.eyeStyle.mod(6)

    for (side in listOf(-1f, 1f)) {
        val ex = cx + side * eyeSpacing
        if (archetype == 2) {
            val arc =
                Path().apply {
                    moveTo(ex - eyeR, eyeY + eyeR * 0.2f)
                    quadraticTo(ex, eyeY - eyeR * 0.7f, ex + eyeR, eyeY + eyeR * 0.2f)
                }
            drawPath(arc, color = dark, style = Stroke(width = rx * 0.065f, cap = StrokeCap.Round))
        } else {
            val hScale =
                when (archetype) {
                    0 -> 1.05f
                    3 -> 0.72f
                    4 -> 1.25f
                    5 -> 1.15f
                    else -> 0.90f
                }
            drawOval(
                color = Color.White,
                topLeft = Offset(ex - eyeR, eyeY - eyeR * hScale),
                size = Size(eyeR * 2f, eyeR * 2f * hScale),
            )
            drawCircle(color = iris, radius = eyeR * 0.66f, center = Offset(ex, eyeY + eyeR * 0.08f))
            drawCircle(color = dark, radius = eyeR * 0.36f, center = Offset(ex, eyeY + eyeR * 0.08f))
            drawCircle(
                color = Color.White,
                radius = eyeR * 0.22f,
                center =
                    Offset(
                        ex - eyeR * 0.22f,
                        eyeY - eyeR * 0.18f,
                    ),
            )
            if (archetype == 4 || archetype == 5) {
                drawCircle(
                    color = Color.White,
                    radius = eyeR * 0.12f,
                    center =
                        Offset(
                            ex + eyeR * 0.22f,
                            eyeY + eyeR * 0.24f,
                        ),
                )
            }
            if (archetype == 3) {
                drawLine(
                    color = dark,
                    start = Offset(ex - eyeR * 1.05f, eyeY - eyeR * 0.45f),
                    end =
                        Offset(
                            ex + eyeR * 1.05f,
                            eyeY - eyeR * 0.45f,
                        ),
                    strokeWidth = rx * 0.06f,
                    cap = StrokeCap.Round,
                )
            }
        }

        val browY = eyeY - eyeR * 1.45f - (config.browHeight.coerceIn(0f, 1f) - 0.5f) * ry * 0.16f
        val browTilt = (config.browRotation.coerceIn(0f, 1f) - 0.5f) * rx * 0.16f * side
        val browThick = rx * if (config.browStyle.mod(5) == 1) 0.085f else 0.055f
        val browArch = if (config.browStyle.mod(5) == 2) -rx * 0.09f else -rx * 0.03f
        val browPath =
            Path().apply {
                moveTo(ex - eyeR * 1.05f, browY + browTilt)
                quadraticTo(ex, browY + browArch, ex + eyeR * 1.05f, browY - browTilt)
            }
        drawPath(browPath, color = Color(config.browColor), style = Stroke(width = browThick, cap = StrokeCap.Round))
    }
}

private fun faceWidthFactor(shape: Int): Float =
    when (shape.mod(8)) {
        1, 4 -> 0.245f
        2, 5, 7 -> 0.285f
        else -> 0.265f
    }

private fun faceHeightFactor(shape: Int): Float =
    when (shape.mod(8)) {
        4 -> 0.31f
        2, 7 -> 0.265f
        else -> 0.285f
    }

internal fun darken(
    color: Color,
    factor: Float,
): Color =
    Color(
        red = (color.red * factor).coerceIn(0f, 1f),
        green = (color.green * factor).coerceIn(0f, 1f),
        blue = (color.blue * factor).coerceIn(0f, 1f),
        alpha = color.alpha,
    )
