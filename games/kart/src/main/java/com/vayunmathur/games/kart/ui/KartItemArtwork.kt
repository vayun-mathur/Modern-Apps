package com.vayunmathur.games.kart.ui

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import com.vayunmathur.games.kart.data.KartItem
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val C_SHADOW = Color(0x55060A14)
private val C_WHITE = Color(0xFFF6F7F4)
private val C_CREAM = Color(0xFFF6DFB0)
private val C_EYE = Color(0xFF151822)
private val C_RED_HI = Color(0xFFFF5252)
private val C_RED_LO = Color(0xFFB71C1C)
private val C_GREEN_HI = Color(0xFF4CE062)
private val C_GREEN_LO = Color(0xFF0E7C26)
private val C_BLUE_HI = Color(0xFF3E8CFF)
private val C_BLUE_LO = Color(0xFF1038A8)
private val C_GOLD_HI = Color(0xFFFFE760)
private val C_GOLD_LO = Color(0xFFE08800)
private val C_BANANA_HI = Color(0xFFFFEA54)
private val C_BANANA_LO = Color(0xFFD89A00)
private val C_BOMB_HI = Color(0xFF3A4458)
private val C_BOMB_LO = Color(0xFF0E131D)
private val C_SPARK = Color(0xFFFFAA18)
private val C_HORN_HI = Color(0xFFFF5E42)
private val C_HORN_LO = Color(0xFFB81D18)
private val C_GHOST_HI = Color(0xFFEFF4FF)
private val C_GHOST_LO = Color(0xFFA8B8DC)

/** Draw a glossy shaded 3D-style icon for [item] centered at [center] with radius [r]. */
internal fun DrawScope.drawKartItemArtwork(
    item: KartItem,
    center: Offset,
    r: Float,
    alpha: Float = 1f,
) {
    when (item) {
        KartItem.NONE -> Unit
        KartItem.MUSHROOM -> drawMushroom(center, r, C_RED_HI, C_RED_LO, alpha)
        KartItem.TRIPLE_MUSHROOM -> drawTriple(center, r) { c, sr -> drawMushroom(c, sr, C_RED_HI, C_RED_LO, alpha) }
        KartItem.GOLDEN_MUSHROOM -> drawMushroom(center, r, C_GOLD_HI, C_GOLD_LO, alpha)
        KartItem.GREEN_SHELL -> drawShell(center, r, C_GREEN_HI, C_GREEN_LO, false, alpha)
        KartItem.TRIPLE_GREEN ->
            drawTriple(
                center,
                r,
            ) { c, sr -> drawShell(c, sr, C_GREEN_HI, C_GREEN_LO, false, alpha) }
        KartItem.RED_SHELL -> drawShell(center, r, C_RED_HI, C_RED_LO, false, alpha)
        KartItem.TRIPLE_RED -> drawTriple(center, r) { c, sr -> drawShell(c, sr, C_RED_HI, C_RED_LO, false, alpha) }
        KartItem.BLUE_SHELL -> drawShell(center, r, C_BLUE_HI, C_BLUE_LO, true, alpha)
        KartItem.BANANA -> drawBanana(center, r, alpha)
        KartItem.TRIPLE_BANANA -> drawTriple(center, r) { c, sr -> drawBanana(c, sr, alpha) }
        KartItem.BOMB -> drawBomb(center, r, alpha)
        KartItem.STAR -> drawStar(center, r, alpha)
        KartItem.SONIC_HORN -> drawSonicHorn(center, r, alpha)
        KartItem.LIGHTNING -> drawLightning(center, r, alpha)
        KartItem.BULLET -> drawBullet(center, r, alpha)
        KartItem.COIN_PACK -> drawCoinPack(center, r, alpha)
        KartItem.PHANTOM -> drawPhantom(center, r, alpha)
    }
}

private fun DrawScope.ovalAt(
    color: Color,
    c: Offset,
    r: Float,
    dx: Float,
    dy: Float,
    w: Float,
    h: Float,
) {
    drawOval(color, Offset(c.x + r * dx, c.y + r * dy), Size(r * w, r * h))
}

private fun radial(
    hi: Color,
    lo: Color,
    c: Offset,
    r: Float,
    alpha: Float,
): Brush =
    Brush.radialGradient(
        listOf(hi.copy(alpha = alpha), lo.copy(alpha = alpha)),
        center = Offset(c.x - r * 0.25f, c.y - r * 0.36f),
        radius = r * 1.25f,
    )

private fun DrawScope.drawTriple(
    c: Offset,
    r: Float,
    one: (Offset, Float) -> Unit,
) {
    val sub = r * 0.62f
    one(Offset(c.x - r * 0.36f, c.y - r * 0.14f), sub)
    one(Offset(c.x + r * 0.36f, c.y - r * 0.14f), sub)
    one(Offset(c.x, c.y + r * 0.22f), r * 0.70f)
}

private fun DrawScope.drawMushroom(
    c: Offset,
    r: Float,
    hi: Color,
    lo: Color,
    alpha: Float,
) {
    ovalAt(C_SHADOW.copy(alpha = 0.32f * alpha), c, r, -0.62f, 0.62f, 1.24f, 0.28f)
    val stem = Brush.verticalGradient(listOf(C_CREAM.copy(alpha = alpha), Color(0xFFDAB77E).copy(alpha = alpha)))
    drawRoundRect(stem, Offset(c.x - r * 0.42f, c.y + r * 0.02f), Size(r * 0.84f, r * 0.76f), CornerRadius(r * 0.26f))
    for (sx in listOf(-0.15f, 0.15f)) {
        ovalAt(C_EYE.copy(alpha = alpha), c, r, sx - 0.07f, 0.20f, 0.14f, 0.32f)
        drawCircle(Color.White.copy(alpha = 0.9f * alpha), r * 0.04f, Offset(c.x + r * (sx - 0.02f), c.y + r * 0.27f))
    }
    drawOval(radial(hi, lo, c, r, alpha), Offset(c.x - r * 0.94f, c.y - r * 0.88f), Size(r * 1.88f, r * 1.22f))
    drawCircle(C_WHITE.copy(alpha = alpha), r * 0.28f, Offset(c.x, c.y - r * 0.42f))
    ovalAt(C_WHITE.copy(alpha = alpha), c, r, -0.84f, -0.36f, 0.34f, 0.38f)
    ovalAt(C_WHITE.copy(alpha = alpha), c, r, 0.50f, -0.36f, 0.34f, 0.38f)
    ovalAt(Color.White.copy(alpha = 0.35f * alpha), c, r, -0.56f, -0.78f, 0.72f, 0.24f)
}

private fun DrawScope.drawShell(
    c: Offset,
    r: Float,
    hi: Color,
    lo: Color,
    spiked: Boolean,
    alpha: Float,
) {
    ovalAt(C_SHADOW.copy(alpha = 0.32f * alpha), c, r, -0.72f, 0.54f, 1.44f, 0.30f)
    if (spiked) {
        for (sx in listOf(-1f, 1f)) {
            val w =
                Path().apply {
                    moveTo(c.x + sx * r * 0.62f, c.y - r * 0.05f)
                    lineTo(c.x + sx * r * 1.08f, c.y - r * 0.46f)
                    lineTo(c.x + sx * r * 0.96f, c.y + r * 0.14f)
                    close()
                }
            drawPath(w, C_WHITE.copy(alpha = alpha))
        }
    }
    ovalAt(C_CREAM.copy(alpha = alpha), c, r, -0.78f, 0.05f, 1.56f, 0.62f)
    ovalAt(C_WHITE.copy(alpha = alpha), c, r, -0.90f, -0.08f, 1.80f, 0.66f)
    drawOval(radial(hi, lo, c, r, alpha), Offset(c.x - r * 0.84f, c.y - r * 0.78f), Size(r * 1.68f, r * 1.18f))
    if (spiked) {
        for ((dx, dy) in listOf(0f to -0.94f, -0.52f to -0.44f, 0.52f to -0.44f)) {
            val sp =
                Path().apply {
                    moveTo(c.x + r * dx, c.y + r * dy)
                    lineTo(c.x + r * (dx - 0.16f), c.y + r * (dy + 0.34f))
                    lineTo(c.x + r * (dx + 0.16f), c.y + r * (dy + 0.34f))
                    close()
                }
            drawPath(sp, C_WHITE.copy(alpha = alpha))
        }
    } else {
        val hex =
            Path().apply {
                for (k in 0..5) {
                    val a = (k * 60.0 - 90.0) * PI / 180.0
                    val px = c.x + (cos(a) * r * 0.42).toFloat()
                    val py = c.y - r * 0.24f + (sin(a) * r * 0.30).toFloat()
                    if (k == 0) moveTo(px, py) else lineTo(px, py)
                }
                close()
            }
        drawPath(hex, C_WHITE.copy(alpha = 0.85f * alpha), style = Stroke(width = r * 0.08f))
    }
    ovalAt(Color.White.copy(alpha = 0.35f * alpha), c, r, -0.50f, -0.66f, 0.64f, 0.22f)
}

private fun DrawScope.drawBanana(
    c: Offset,
    r: Float,
    alpha: Float,
) {
    val brush =
        Brush.linearGradient(
            listOf(C_BANANA_HI.copy(alpha = alpha), C_BANANA_LO.copy(alpha = alpha)),
            start = Offset(c.x - r, c.y - r),
            end = Offset(c.x + r, c.y + r),
        )
    val body =
        Path().apply {
            moveTo(c.x + r * 0.10f, c.y - r * 0.86f)
            quadraticTo(c.x - r * 0.36f, c.y - r * 0.10f, c.x - r * 0.86f, c.y + r * 0.54f)
            quadraticTo(c.x - r * 0.28f, c.y + r * 0.42f, c.x, c.y + r * 0.66f)
            quadraticTo(c.x + r * 0.28f, c.y + r * 0.42f, c.x + r * 0.86f, c.y + r * 0.54f)
            quadraticTo(c.x + r * 0.38f, c.y - r * 0.12f, c.x + r * 0.10f, c.y - r * 0.86f)
            close()
        }
    drawPath(body, brush)
    for (sx in listOf(-0.14f, 0.14f)) ovalAt(C_EYE.copy(alpha = alpha), c, r, sx - 0.06f, -0.22f, 0.12f, 0.24f)
}

private fun DrawScope.drawBomb(
    c: Offset,
    r: Float,
    alpha: Float,
) {
    val keyStroke = Stroke(width = r * 0.12f)
    drawCircle(C_GOLD_LO.copy(alpha = alpha), r * 0.22f, Offset(c.x - r * 0.72f, c.y + r * 0.05f), style = keyStroke)
    drawCircle(radial(C_BOMB_HI, C_BOMB_LO, c, r, alpha), r * 0.68f, Offset(c.x, c.y + r * 0.08f))
    for (sx in listOf(-0.20f, 0.20f)) ovalAt(Color.White.copy(alpha = alpha), c, r, sx - 0.08f, -0.12f, 0.16f, 0.30f)
    val fuseEnd = Offset(c.x + r * 0.38f, c.y - r * 0.82f)
    drawLine(C_CREAM.copy(alpha = alpha), Offset(c.x, c.y - r * 0.58f), fuseEnd, strokeWidth = r * 0.10f)
    drawCircle(C_SPARK.copy(alpha = alpha), r * 0.22f, fuseEnd)
    drawCircle(Color.White.copy(alpha = alpha), r * 0.11f, fuseEnd)
}

private fun DrawScope.drawStar(
    c: Offset,
    r: Float,
    alpha: Float,
) {
    val path =
        Path().apply {
            for (k in 0..9) {
                val a = -PI * 0.5 + k * PI / 5.0
                val rad = if (k % 2 == 0) r * 0.94f else r * 0.44f
                val px = c.x + (cos(a) * rad).toFloat()
                val py = c.y + (sin(a) * rad).toFloat()
                if (k == 0) moveTo(px, py) else lineTo(px, py)
            }
            close()
        }
    drawPath(path, radial(C_GOLD_HI, C_GOLD_LO, c, r, alpha))
    for (sx in listOf(-0.15f, 0.15f)) ovalAt(C_EYE.copy(alpha = alpha), c, r, sx - 0.06f, -0.14f, 0.12f, 0.28f)
}

private fun DrawScope.drawSonicHorn(
    c: Offset,
    r: Float,
    alpha: Float,
) {
    drawCircle(C_HORN_HI.copy(alpha = 0.28f * alpha), r * 0.92f, c, style = Stroke(width = r * 0.10f))
    val body = Brush.verticalGradient(listOf(C_HORN_HI.copy(alpha = alpha), C_HORN_LO.copy(alpha = alpha)))
    drawRoundRect(body, Offset(c.x - r * 0.58f, c.y - r * 0.58f), Size(r * 1.16f, r * 1.16f), CornerRadius(r * 0.26f))
    drawCircle(C_GOLD_HI.copy(alpha = alpha), r * 0.34f, c)
    drawCircle(C_EYE.copy(alpha = alpha), r * 0.16f, c)
}

private fun DrawScope.drawLightning(
    c: Offset,
    r: Float,
    alpha: Float,
) {
    val bolt =
        Path().apply {
            moveTo(c.x + r * 0.18f, c.y - r * 0.88f)
            lineTo(c.x - r * 0.50f, c.y + r * 0.06f)
            lineTo(c.x - r * 0.02f, c.y + r * 0.06f)
            lineTo(c.x - r * 0.20f, c.y + r * 0.88f)
            lineTo(c.x + r * 0.52f, c.y - r * 0.10f)
            lineTo(c.x + r * 0.04f, c.y - r * 0.10f)
            close()
        }
    drawPath(bolt, Brush.verticalGradient(listOf(C_GOLD_HI.copy(alpha = alpha), C_SPARK.copy(alpha = alpha))))
}

private fun DrawScope.drawBullet(
    c: Offset,
    r: Float,
    alpha: Float,
) {
    ovalAt(C_BOMB_HI.copy(alpha = alpha), c, r, -0.86f, -0.48f, 1.72f, 0.96f)
    drawCircle(Color.White.copy(alpha = alpha), r * 0.20f, Offset(c.x + r * 0.26f, c.y - r * 0.06f))
    drawCircle(C_EYE.copy(alpha = alpha), r * 0.09f, Offset(c.x + r * 0.30f, c.y - r * 0.06f))
    ovalAt(C_SPARK.copy(alpha = alpha), c, r, -0.96f, -0.26f, 0.34f, 0.52f)
}

private fun DrawScope.drawCoinPack(
    c: Offset,
    r: Float,
    alpha: Float,
) {
    drawCircle(radial(C_GOLD_HI, C_GOLD_LO, c, r, alpha), r * 0.78f, c)
    drawCircle(Color.White.copy(alpha = 0.55f * alpha), r * 0.60f, c, style = Stroke(width = r * 0.08f))
    drawRoundRect(
        C_GOLD_HI.copy(alpha = alpha),
        Offset(c.x - r * 0.14f, c.y - r * 0.36f),
        Size(r * 0.28f, r * 0.72f),
        CornerRadius(r * 0.08f),
    )
}

private fun DrawScope.drawPhantom(
    c: Offset,
    r: Float,
    alpha: Float,
) {
    drawCircle(radial(C_GHOST_HI, C_GHOST_LO, c, r, alpha), r * 0.72f, c)
    for (sx in listOf(-0.20f, 0.20f)) {
        drawCircle(C_EYE.copy(alpha = alpha), r * 0.12f, Offset(c.x + r * sx, c.y - r * 0.08f))
    }
}
