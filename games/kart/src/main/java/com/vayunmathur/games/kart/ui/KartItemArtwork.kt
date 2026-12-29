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
private val C_CREAM = Color(0xFFF8EAC8)
private val C_EYE = Color(0xFF151822)
private val C_RED_HI = Color(0xFFFF4B4B)
private val C_RED_LO = Color(0xFFB3141E)
private val C_EMERALD_HI = Color(0xFF42E66E)
private val C_EMERALD_LO = Color(0xFF0A7D32)
private val C_COBALT_HI = Color(0xFF3E8CFF)
private val C_COBALT_LO = Color(0xFF1038A8)
private val C_CYAN = Color(0xFF36F2FF)
private val C_GOLD_HI = Color(0xFFFFEA66)
private val C_GOLD_LO = Color(0xFFD98200)
private val C_SLIME_HI = Color(0xFFFFEE55)
private val C_SLIME_LO = Color(0xFFDF9B00)
private val C_MINE_HI = Color(0xFF434C60)
private val C_MINE_LO = Color(0xFF121722)
private val C_AMBER = Color(0xFFFFA414)
private val C_CORAL_HI = Color(0xFFFF6D5A)
private val C_CORAL_LO = Color(0xFFC82828)
private val C_SOOT_HI = Color(0xFF3B366B)
private val C_SOOT_LO = Color(0xFF161332)

/** Draw a glossy shaded 3D-style Theme-#3 Kado-universe icon for [item] centered at [center]. */
internal fun DrawScope.drawKartItemArtwork(
    item: KartItem,
    center: Offset,
    r: Float,
    alpha: Float = 1f,
) {
    when (item) {
        KartItem.NONE -> Unit
        KartItem.TURBO_CELL -> drawTurboCell(center, r, alpha)
        KartItem.TRIPLE_TURBO -> drawTriple(center, r) { c, sr -> drawTurboCell(c, sr, alpha) }
        KartItem.OVERDRIVE_CORE -> drawOverdriveCore(center, r, alpha)
        KartItem.BUMPER_DISC -> drawBumperDisc(center, r, alpha)
        KartItem.TRIPLE_DISCS -> drawTriple(center, r) { c, sr -> drawBumperDisc(c, sr, alpha) }
        KartItem.SEEKER_DRONE -> drawSeekerDrone(center, r, alpha)
        KartItem.TRIPLE_SEEKERS -> drawTriple(center, r) { c, sr -> drawSeekerDrone(c, sr, alpha) }
        KartItem.SKY_STRIKER -> drawSkyStriker(center, r, alpha)
        KartItem.SLIME_POD -> drawSlimePod(center, r, alpha)
        KartItem.TRIPLE_SLIME -> drawTriple(center, r) { c, sr -> drawSlimePod(c, sr, alpha) }
        KartItem.SPARK_MINE -> drawSparkMine(center, r, alpha)
        KartItem.SOLAR_PRISM -> drawSolarPrism(center, r, alpha)
        KartItem.SHOCK_RING -> drawShockRing(center, r, alpha)
        KartItem.EMP_PULSE -> drawEmpPulse(center, r, alpha)
        KartItem.ROCKET_POD -> drawRocketPod(center, r, alpha)
        KartItem.KADO_TOKEN -> drawKadoToken(center, r, alpha)
        KartItem.SOOT_CLOUD -> drawSootCloud(center, r, alpha)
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

private fun DrawScope.drawTurboCell(
    c: Offset,
    r: Float,
    alpha: Float,
) {
    ovalAt(C_SHADOW.copy(alpha = 0.32f * alpha), c, r, -0.58f, 0.68f, 1.16f, 0.24f)
    val body = Brush.horizontalGradient(listOf(C_RED_HI.copy(alpha = alpha), C_RED_LO.copy(alpha = alpha)))
    drawRoundRect(body, Offset(c.x - r * 0.54f, c.y - r * 0.64f), Size(r * 1.08f, r * 1.38f), CornerRadius(r * 0.24f))
    drawRect(C_CREAM.copy(alpha = alpha), Offset(c.x - r * 0.54f, c.y - r * 0.22f), Size(r * 1.08f, r * 0.54f))
    ovalAt(C_GOLD_HI.copy(alpha = alpha), c, r, -0.48f, -0.78f, 0.96f, 0.28f)
    val tabTop = Offset(c.x - r * 0.18f, c.y - r * 0.92f)
    drawRoundRect(C_GOLD_LO.copy(alpha = alpha), tabTop, Size(r * 0.36f, r * 0.18f), CornerRadius(r * 0.08f))
    val bolt =
        Path().apply {
            moveTo(c.x + r * 0.08f, c.y - r * 0.34f)
            lineTo(c.x - r * 0.26f, c.y + r * 0.06f)
            lineTo(c.x + r * 0.02f, c.y + r * 0.06f)
            lineTo(c.x - r * 0.10f, c.y + r * 0.44f)
            lineTo(c.x + r * 0.28f, c.y - r * 0.02f)
            lineTo(c.x, c.y - r * 0.02f)
            close()
        }
    drawPath(bolt, C_GOLD_HI.copy(alpha = alpha))
    ovalAt(Color.White.copy(alpha = 0.34f * alpha), c, r, -0.42f, -0.56f, 0.24f, 0.96f)
}

private fun DrawScope.drawOverdriveCore(
    c: Offset,
    r: Float,
    alpha: Float,
) {
    drawCircle(radial(C_GOLD_HI, C_GOLD_LO, c, r, alpha), r * 0.86f, c, style = Stroke(width = r * 0.24f))
    for (k in 0..5) {
        val a = k * PI / 3.0
        val p0 = Offset(c.x + (cos(a) * r * 0.32).toFloat(), c.y + (sin(a) * r * 0.32).toFloat())
        val p1 = Offset(c.x + (cos(a + 0.35) * r * 0.78).toFloat(), c.y + (sin(a + 0.35) * r * 0.78).toFloat())
        drawLine(C_GOLD_HI.copy(alpha = alpha), p0, p1, strokeWidth = r * 0.16f)
    }
    drawCircle(radial(C_CYAN, C_COBALT_HI, c, r * 0.6f, alpha), r * 0.44f, c)
    drawCircle(Color.White.copy(alpha = 0.85f * alpha), r * 0.16f, Offset(c.x - r * 0.10f, c.y - r * 0.10f))
}

private fun DrawScope.drawBumperDisc(
    c: Offset,
    r: Float,
    alpha: Float,
) {
    ovalAt(C_SHADOW.copy(alpha = 0.32f * alpha), c, r, -0.78f, 0.42f, 1.56f, 0.34f)
    ovalAt(C_WHITE.copy(alpha = alpha), c, r, -0.92f, -0.36f, 1.84f, 0.98f)
    val discFill = radial(C_EMERALD_HI, C_EMERALD_LO, c, r, alpha)
    drawOval(discFill, Offset(c.x - r * 0.78f, c.y - r * 0.56f), Size(r * 1.56f, r * 0.94f))
    ovalAt(C_WHITE.copy(alpha = 0.85f * alpha), c, r, -0.38f, -0.34f, 0.76f, 0.42f)
    ovalAt(C_EMERALD_HI.copy(alpha = alpha), c, r, -0.24f, -0.26f, 0.48f, 0.26f)
    ovalAt(Color.White.copy(alpha = 0.38f * alpha), c, r, -0.52f, -0.50f, 0.54f, 0.18f)
}

private fun DrawScope.drawSeekerDrone(
    c: Offset,
    r: Float,
    alpha: Float,
) {
    ovalAt(C_SHADOW.copy(alpha = 0.30f * alpha), c, r, -0.74f, 0.44f, 1.48f, 0.30f)
    for (sx in listOf(-1f, 1f)) {
        val wing =
            Path().apply {
                moveTo(c.x + sx * r * 0.42f, c.y - r * 0.18f)
                lineTo(c.x + sx * r * 1.02f, c.y + r * 0.24f)
                lineTo(c.x + sx * r * 0.54f, c.y + r * 0.36f)
                close()
            }
        drawPath(wing, C_WHITE.copy(alpha = alpha))
    }
    val hull = radial(C_RED_HI, C_RED_LO, c, r, alpha)
    drawOval(hull, Offset(c.x - r * 0.76f, c.y - r * 0.56f), Size(r * 1.52f, r * 1.02f))
    drawCircle(C_AMBER.copy(alpha = alpha), r * 0.30f, Offset(c.x, c.y - r * 0.04f))
    drawCircle(C_GOLD_HI.copy(alpha = alpha), r * 0.16f, Offset(c.x - r * 0.04f, c.y - r * 0.08f))
}

private fun DrawScope.drawSkyStriker(
    c: Offset,
    r: Float,
    alpha: Float,
) {
    ovalAt(C_SHADOW.copy(alpha = 0.32f * alpha), c, r, -0.70f, 0.54f, 1.40f, 0.28f)
    for (sx in listOf(-1f, 1f)) {
        val fin =
            Path().apply {
                moveTo(c.x + sx * r * 0.52f, c.y - r * 0.04f)
                lineTo(c.x + sx * r * 1.08f, c.y - r * 0.48f)
                lineTo(c.x + sx * r * 0.92f, c.y + r * 0.22f)
                close()
            }
        drawPath(fin, C_WHITE.copy(alpha = alpha))
    }
    drawCircle(radial(C_COBALT_HI, C_COBALT_LO, c, r, alpha), r * 0.70f, Offset(c.x, c.y + r * 0.06f))
    val crest =
        Path().apply {
            moveTo(c.x, c.y - r * 0.94f)
            lineTo(c.x - r * 0.24f, c.y - r * 0.24f)
            lineTo(c.x + r * 0.24f, c.y - r * 0.24f)
            close()
        }
    drawPath(crest, C_CYAN.copy(alpha = alpha))
    ovalAt(Color.White.copy(alpha = 0.40f * alpha), c, r, -0.44f, -0.46f, 0.48f, 0.20f)
}

private fun DrawScope.drawSlimePod(
    c: Offset,
    r: Float,
    alpha: Float,
) {
    ovalAt(C_SHADOW.copy(alpha = 0.30f * alpha), c, r, -0.74f, 0.52f, 1.48f, 0.28f)
    val blob =
        Path().apply {
            moveTo(c.x, c.y - r * 0.86f)
            quadraticTo(c.x + r * 0.88f, c.y - r * 0.08f, c.x + r * 0.82f, c.y + r * 0.56f)
            quadraticTo(c.x, c.y + r * 0.78f, c.x - r * 0.82f, c.y + r * 0.56f)
            quadraticTo(c.x - r * 0.88f, c.y - r * 0.08f, c.x, c.y - r * 0.86f)
            close()
        }
    drawPath(blob, radial(C_SLIME_HI, C_SLIME_LO, c, r, alpha))
    for (sx in listOf(-0.20f, 0.20f)) {
        ovalAt(C_EYE.copy(alpha = alpha), c, r, sx - 0.08f, -0.02f, 0.16f, 0.30f)
        drawCircle(Color.White.copy(alpha = alpha), r * 0.05f, Offset(c.x + r * (sx - 0.02f), c.y + r * 0.06f))
    }
    ovalAt(Color.White.copy(alpha = 0.42f * alpha), c, r, -0.36f, -0.58f, 0.34f, 0.22f)
}

private fun DrawScope.drawSparkMine(
    c: Offset,
    r: Float,
    alpha: Float,
) {
    drawCircle(radial(C_MINE_HI, C_MINE_LO, c, r, alpha), r * 0.68f, Offset(c.x, c.y + r * 0.10f))
    drawRect(C_AMBER.copy(alpha = alpha), Offset(c.x - r * 0.66f, c.y + r * 0.02f), Size(r * 1.32f, r * 0.20f))
    val capPos = Offset(c.x - r * 0.26f, c.y - r * 0.68f)
    drawRoundRect(C_GOLD_LO.copy(alpha = alpha), capPos, Size(r * 0.52f, r * 0.22f), CornerRadius(r * 0.08f))
    val fuseEnd = Offset(c.x + r * 0.38f, c.y - r * 0.86f)
    drawLine(C_CREAM.copy(alpha = alpha), Offset(c.x, c.y - r * 0.64f), fuseEnd, strokeWidth = r * 0.10f)
    drawCircle(C_AMBER.copy(alpha = alpha), r * 0.22f, fuseEnd)
    drawCircle(Color.White.copy(alpha = alpha), r * 0.11f, fuseEnd)
}

private fun DrawScope.drawSolarPrism(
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
    drawPath(path, C_WHITE.copy(alpha = 0.72f * alpha), style = Stroke(width = r * 0.07f))
    drawCircle(C_CYAN.copy(alpha = 0.65f * alpha), r * 0.22f, c)
}

private fun DrawScope.drawShockRing(
    c: Offset,
    r: Float,
    alpha: Float,
) {
    drawCircle(C_CORAL_HI.copy(alpha = 0.34f * alpha), r * 0.94f, c, style = Stroke(width = r * 0.09f))
    drawCircle(radial(C_CORAL_HI, C_CORAL_LO, c, r, alpha), r * 0.70f, c, style = Stroke(width = r * 0.26f))
    drawCircle(C_WHITE.copy(alpha = alpha), r * 0.44f, c, style = Stroke(width = r * 0.10f))
    drawCircle(C_GOLD_HI.copy(alpha = alpha), r * 0.24f, c)
}

private fun DrawScope.drawEmpPulse(
    c: Offset,
    r: Float,
    alpha: Float,
) {
    val basePos = Offset(c.x - r * 0.42f, c.y + r * 0.36f)
    drawRoundRect(C_GOLD_LO.copy(alpha = alpha), basePos, Size(r * 0.84f, r * 0.42f), CornerRadius(r * 0.14f))
    drawRect(C_GOLD_HI.copy(alpha = alpha), Offset(c.x - r * 0.14f, c.y - r * 0.36f), Size(r * 0.28f, r * 0.78f))
    for (dy in listOf(-0.22f, 0.0f, 0.22f)) {
        val y = c.y + r * dy
        drawLine(C_CYAN.copy(alpha = alpha), Offset(c.x - r * 0.42f, y), Offset(c.x + r * 0.42f, y), r * 0.10f)
    }
    drawCircle(radial(C_CYAN, C_COBALT_HI, c, r * 0.5f, alpha), r * 0.32f, Offset(c.x, c.y - r * 0.52f))
}

private fun DrawScope.drawRocketPod(
    c: Offset,
    r: Float,
    alpha: Float,
) {
    ovalAt(C_AMBER.copy(alpha = alpha), c, r, -0.96f, -0.26f, 0.42f, 0.52f)
    ovalAt(C_RED_HI.copy(alpha = alpha), c, r, -0.78f, -0.44f, 1.66f, 0.88f)
    drawCircle(C_CYAN.copy(alpha = alpha), r * 0.22f, Offset(c.x + r * 0.26f, c.y - r * 0.02f))
    drawCircle(C_WHITE.copy(alpha = alpha), r * 0.09f, Offset(c.x + r * 0.22f, c.y - r * 0.08f))
}

private fun DrawScope.drawKadoToken(
    c: Offset,
    r: Float,
    alpha: Float,
) {
    drawCircle(radial(C_GOLD_HI, C_GOLD_LO, c, r, alpha), r * 0.80f, c)
    drawCircle(Color.White.copy(alpha = 0.62f * alpha), r * 0.62f, c, style = Stroke(width = r * 0.08f))
    val sw = r * 0.14f
    val col = C_WHITE.copy(alpha = alpha)
    val lx = c.x - r * 0.20f
    drawLine(col, Offset(lx, c.y - r * 0.36f), Offset(lx, c.y + r * 0.36f), strokeWidth = sw)
    drawLine(col, Offset(c.x - r * 0.16f, c.y), Offset(c.x + r * 0.24f, c.y - r * 0.34f), strokeWidth = sw)
    drawLine(col, Offset(c.x - r * 0.16f, c.y), Offset(c.x + r * 0.24f, c.y + r * 0.34f), strokeWidth = sw)
}

private fun DrawScope.drawSootCloud(
    c: Offset,
    r: Float,
    alpha: Float,
) {
    val puff = radial(C_SOOT_HI, C_SOOT_LO, c, r, alpha)
    drawCircle(puff, r * 0.56f, Offset(c.x, c.y + r * 0.06f))
    drawCircle(puff, r * 0.44f, Offset(c.x - r * 0.42f, c.y + r * 0.14f))
    drawCircle(puff, r * 0.44f, Offset(c.x + r * 0.42f, c.y + r * 0.14f))
    drawCircle(puff, r * 0.40f, Offset(c.x, c.y - r * 0.30f))
    for (sx in listOf(-0.22f, 0.22f)) {
        drawCircle(C_WHITE.copy(alpha = alpha), r * 0.16f, Offset(c.x + r * sx, c.y + r * 0.02f))
        drawCircle(C_EYE.copy(alpha = alpha), r * 0.08f, Offset(c.x + r * sx, c.y + r * 0.02f))
    }
}
