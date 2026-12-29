package com.vayunmathur.games.kart.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.kart.R
import com.vayunmathur.games.kart.data.KartItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin

private val ROLL_POOL =
    listOf(
        KartItem.BUMPER_DISC,
        KartItem.SLIME_POD,
        KartItem.SOLAR_PRISM,
        KartItem.SEEKER_DRONE,
        KartItem.SPARK_MINE,
        KartItem.SKY_STRIKER,
        KartItem.TRIPLE_TURBO,
        KartItem.TURBO_CELL,
    )

private val COLOR_FROST = Color(0xBA101624)
private val COLOR_RIM_OUTER = Color(0xFFB4C6DF)
private val COLOR_RIM_INNER = Color(0xFFF6FAFF)
private val COLOR_FLASH_GOLD = Color(0xFFFFDE54)
private val COLOR_SHIMMER_CYAN = Color(0xFF2AE2FF)
private val COLOR_SHIMMER_VIOLET = Color(0xFFE056FF)

private const val HIGH_SPEED_SECS = 0.80f
private const val DECEL_END_SECS = 1.48f
private const val LOCK_END_SECS = 1.82f
private const val FAST_RATE = 11.5f
private const val FAST_SLOTS = FAST_RATE * HIGH_SPEED_SECS
private const val DECEL_SLOTS = 4.8f
private const val NANOS_PER_SEC = 1_000_000_000f

/**
 * Authentic MK8D-style paired circular Double Item Roller with continuous vertical slot scrolling,
 * directional vertical motion blur while fast-spinning, cubic ease-out deceleration, elastic
 * overshoot lock-in bounce (`1.0 -> 1.24 -> 0.95 -> 1.0`), and radial white-gold rim burst flash.
 */
@Composable
fun KartItemRoulette(
    primary: KartItem,
    charges: Int,
    secondary: KartItem,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val ringSize = if (compact) 34.dp else 46.dp
    val secSize = if (compact) 22.dp else 28.dp

    var prevPrimary by remember { mutableStateOf(primary) }
    var rolling by remember { mutableStateOf(false) }
    var scrollPos by remember { mutableFloatStateOf(0f) }
    var blurFactor by remember { mutableFloatStateOf(0f) }
    var lockScale by remember { mutableFloatStateOf(1f) }
    var flashAlpha by remember { mutableFloatStateOf(0f) }
    var shimmerAngle by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(primary) {
        val pickedUp = primary != KartItem.NONE && primary != prevPrimary
        prevPrimary = primary
        if (!pickedUp) {
            rolling = false
            blurFactor = 0f
            lockScale = 1f
            flashAlpha = 0f
            return@LaunchedEffect
        }
        rolling = true
        val startNs = withFrameNanos { it }
        while (true) {
            val elapsed = (withFrameNanos { it } - startNs) / NANOS_PER_SEC
            shimmerAngle = (elapsed * 420f) % 360f
            when {
                elapsed < HIGH_SPEED_SECS -> {
                    scrollPos = elapsed * FAST_RATE
                    blurFactor = 1f
                    lockScale = 1f
                    flashAlpha = 0f
                }
                elapsed < DECEL_END_SECS -> {
                    val u = ((elapsed - HIGH_SPEED_SECS) / (DECEL_END_SECS - HIGH_SPEED_SECS)).coerceIn(0f, 1f)
                    val eased = 1f - (1f - u).pow(3f)
                    scrollPos = FAST_SLOTS + DECEL_SLOTS * eased
                    blurFactor = (1f - u).pow(1.6f)
                    lockScale = 1f
                    flashAlpha = 0f
                }
                elapsed < LOCK_END_SECS -> {
                    rolling = false
                    blurFactor = 0f
                    val u = ((elapsed - DECEL_END_SECS) / (LOCK_END_SECS - DECEL_END_SECS)).coerceIn(0f, 1f)
                    lockScale = elasticLockScale(u)
                    flashAlpha = if (u < 0.78f) sin((u / 0.78f) * PI).toFloat() else 0f
                }
                else -> {
                    rolling = false
                    blurFactor = 0f
                    lockScale = 1f
                    flashAlpha = 0f
                    break
                }
            }
        }
    }

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            val base = stringResource(itemStringRes(primary))
            val label = if (charges > 1) "$base ×$charges" else base
            Text(
                label,
                style = if (compact) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium,
                color =
                    if (primary == KartItem.NONE) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onTertiaryContainer
                    },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (secondary != KartItem.NONE) {
                Text(
                    stringResource(R.string.hud_next_item, stringResource(itemStringRes(secondary))),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.Top,
        ) {
            RouletteCircleRing(
                diameter = secSize,
                item = secondary,
                rolling = rolling && secondary != KartItem.NONE,
                scrollPos = scrollPos + 0.35f,
                blurFactor = blurFactor,
                scale = if (secondary != KartItem.NONE) lockScale else 1f,
                flashAlpha = if (secondary != KartItem.NONE) flashAlpha * 0.8f else 0f,
                shimmerAngle = shimmerAngle,
            )
            RouletteCircleRing(
                diameter = ringSize,
                item = primary,
                rolling = rolling,
                scrollPos = scrollPos,
                blurFactor = blurFactor,
                scale = lockScale,
                flashAlpha = flashAlpha,
                shimmerAngle = shimmerAngle,
            )
        }
    }
}

private fun elasticLockScale(u: Float): Float =
    when {
        u < 0.34f -> 1f + 0.24f * (u / 0.34f)
        u < 0.68f -> 1.24f - 0.29f * ((u - 0.34f) / 0.34f)
        else -> 0.95f + 0.05f * ((u - 0.68f) / 0.32f)
    }

@Composable
private fun RouletteCircleRing(
    diameter: Dp,
    item: KartItem,
    rolling: Boolean,
    scrollPos: Float,
    blurFactor: Float,
    scale: Float,
    flashAlpha: Float,
    shimmerAngle: Float,
) {
    Box(
        modifier =
            Modifier
                .size(diameter)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier = Modifier.size(diameter).clip(CircleShape),
        ) {
            val d = size.minDimension
            val r = d * 0.5f
            val center = Offset(r, r)
            val rimW = (d * 0.065f).coerceAtLeast(2f)

            // Translucent dark-frosted circular backing + top glass crescent highlight
            drawCircle(COLOR_FROST, r - rimW * 0.4f, center)
            drawOval(
                brush = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.22f), Color.Transparent)),
                topLeft = Offset(r * 0.28f, r * 0.12f),
                size = Size(d * 0.72f, d * 0.34f),
            )

            // Subtle rotating cyan/violet shimmer ring while rolling
            if (rolling) {
                val arcSize = Size(d - rimW * 2f, d - rimW * 2f)
                val arcTopLeft = Offset(rimW, rimW)
                drawArc(
                    COLOR_SHIMMER_CYAN.copy(alpha = 0.72f),
                    shimmerAngle,
                    95f,
                    false,
                    arcTopLeft,
                    arcSize,
                    style = Stroke(rimW),
                )
                drawArc(
                    COLOR_SHIMMER_VIOLET.copy(alpha = 0.72f),
                    shimmerAngle + 180f,
                    95f,
                    false,
                    arcTopLeft,
                    arcSize,
                    style = Stroke(rimW),
                )
            }

            // Continuous vertical scrolling icon strip (or crisp locked item!)
            val iconR = r * 0.56f
            if (rolling) {
                val baseIdx = floor(scrollPos.toDouble()).toInt()
                val frac = scrollPos - baseIdx
                val pitch = d * 0.88f
                for (delta in -1..1) {
                    val slotItem = ROLL_POOL[Math.floorMod(baseIdx + delta, ROLL_POOL.size)]
                    val cy = r + (delta - frac) * pitch
                    if (blurFactor > 0.15f) {
                        val spread = d * 0.10f * blurFactor
                        drawKartItemArtwork(slotItem, Offset(r, cy - spread), iconR, alpha = 0.28f)
                        drawKartItemArtwork(slotItem, Offset(r, cy + spread), iconR, alpha = 0.28f)
                        drawKartItemArtwork(slotItem, Offset(r, cy), iconR, alpha = 0.76f)
                    } else {
                        drawKartItemArtwork(slotItem, Offset(r, cy), iconR, alpha = 1f)
                    }
                }
            } else if (item != KartItem.NONE) {
                drawKartItemArtwork(item, center, iconR, alpha = 1f)
            }

            // Crisp glossy white/silver beveled outer ring + radial lock-in gold burst flash!
            drawCircle(COLOR_RIM_OUTER, r - rimW * 0.35f, center, style = Stroke(width = rimW * 1.15f))
            drawCircle(COLOR_RIM_INNER, r - rimW * 0.55f, center, style = Stroke(width = rimW * 0.75f))
            if (flashAlpha > 0.02f) {
                drawCircle(
                    COLOR_FLASH_GOLD.copy(alpha = flashAlpha * 0.90f),
                    r - rimW * 0.45f,
                    center,
                    style = Stroke(width = rimW * 1.55f),
                )
                for (k in 0 until 8) {
                    val ang = k * (PI / 4.0) + 0.25
                    val p0 = Offset(r + (cos(ang) * r * 0.68).toFloat(), r + (sin(ang) * r * 0.68).toFloat())
                    val p1 = Offset(r + (cos(ang) * r * 0.96).toFloat(), r + (sin(ang) * r * 0.96).toFloat())
                    drawLine(Color.White.copy(alpha = flashAlpha * 0.85f), p0, p1, strokeWidth = rimW * 0.6f)
                }
            }
        }
    }
}
