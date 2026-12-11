package com.vayunmathur.watch.wear.service

import android.graphics.Color
import android.graphics.Paint
import com.vayunmathur.watch.wear.domain.WatchFaceGeometry
import kotlin.math.cos
import kotlin.math.sin

/**
 * Original redraws for the wellness and artistic watch-face families
 * (Bedtime through Curry), delegated from [WatchFaceExtraRenderer].
 *
 * Arts & Culture and Stephen Curry are visual-only redraws with no
 * external feed, branding, or likeness.
 */
internal object WatchFaceArtRenderer {
    private val SPECTRUM_COLORS =
        intArrayOf(
            0xFFF28B82.toInt(),
            0xFFF9AB78.toInt(),
            WatchFaceExtraRenderer.COLOR_WARM_GOLD,
            WatchFaceExtraRenderer.COLOR_MINT,
            0xFFAECBFA.toInt(),
            0xFFD7AEFB.toInt(),
        )
    private val BLOB_COLORS =
        intArrayOf(
            0xFFD7AEFB.toInt(),
            0xFF78D9EC.toInt(),
            0xFFF9AB78.toInt(),
        )

    fun draw(
        ctx: WatchFaceDrawContext,
        style: WatchFaceStyle,
    ): Boolean = drawWellnessStyles(ctx, style) || drawArtStyles(ctx, style)

    private fun drawWellnessStyles(
        ctx: WatchFaceDrawContext,
        style: WatchFaceStyle,
    ): Boolean {
        when (style) {
            WatchFaceStyle.BEDTIME -> drawBedtime(ctx)
            WatchFaceStyle.DOWNTIME -> drawDowntime(ctx)
            WatchFaceStyle.SCHOOL -> {
                schoolRing(ctx)
                WatchFaceExtraRenderer.hands(ctx, accent = Color.WHITE)
            }
            WatchFaceStyle.TRACK -> {
                trackOval(ctx)
                WatchFaceExtraRenderer.hands(ctx)
            }
            WatchFaceStyle.TIME_IN_TIME -> drawTimeInTime(ctx)
            else -> return false
        }
        return true
    }

    private fun drawArtStyles(
        ctx: WatchFaceDrawContext,
        style: WatchFaceStyle,
    ): Boolean {
        when (style) {
            WatchFaceStyle.ABSTRACT -> {
                if (!ctx.r.isAmbient) blobs(ctx)
                WatchFaceExtraRenderer.hands(ctx, accent = Color.WHITE)
            }
            WatchFaceStyle.ARTS_CULTURE -> {
                gallery(ctx)
                WatchFaceExtraRenderer.hands(ctx, accent = Color.WHITE)
            }
            WatchFaceStyle.COLORFORM -> {
                rainbow(ctx)
                WatchFaceExtraRenderer.hands(ctx, accent = Color.WHITE)
            }
            WatchFaceStyle.SHAPES -> {
                shapes(ctx)
                WatchFaceExtraRenderer.hands(ctx)
            }
            WatchFaceStyle.INK -> {
                if (!ctx.r.isAmbient) ink(ctx)
                WatchFaceExtraRenderer.hands(ctx, accent = Color.WHITE)
            }
            WatchFaceStyle.WEAVE -> {
                weave(ctx)
                WatchFaceExtraRenderer.hands(ctx, accent = Color.WHITE)
            }
            WatchFaceStyle.CURRY -> drawCurry(ctx)
            else -> return false
        }
        return true
    }

    private fun drawBedtime(ctx: WatchFaceDrawContext) {
        val moonOffset = 0.45f
        val moonRadius = 0.14f
        moon(ctx, ctx.cx, ctx.cy - ctx.radius * moonOffset, ctx.radius * moonRadius)
        WatchFaceExtraRenderer.ticks(ctx, Color.DKGRAY)
        WatchFaceExtraRenderer.hands(ctx, accent = WatchFaceExtraRenderer.COLOR_BEDTIME_SLATE)
    }

    private fun drawDowntime(ctx: WatchFaceDrawContext) {
        val dotRingScale = 0.82f
        val dotRadiusScale = 0.03f
        val dotPaint = ctx.r.paint(Color.GRAY, Paint.Style.FILL)
        for (h in WatchFaceExtraRenderer.CARDINAL_POSITIONS) {
            val angleDeg = h * WatchFaceExtraRenderer.DEGREES_PER_HOUR - WatchFaceExtraRenderer.DIAL_OFFSET_DEG
            val a = Math.toRadians(angleDeg.toDouble())
            ctx.canvas.drawCircle(
                ctx.cx + (cos(a) * ctx.radius * dotRingScale).toFloat(),
                ctx.cy + (sin(a) * ctx.radius * dotRingScale).toFloat(),
                ctx.radius * dotRadiusScale,
                dotPaint,
            )
        }
        WatchFaceExtraRenderer.hands(ctx, accent = Color.LTGRAY)
    }

    private fun drawTimeInTime(ctx: WatchFaceDrawContext) {
        val handRadiusScale = 0.92f
        val subdialOffset = 0.38f
        val subdialRadius = 0.26f
        WatchFaceExtraRenderer.ticks(ctx, Color.WHITE)
        WatchFaceExtraRenderer.hands(ctx, rad = ctx.radius * handRadiusScale)
        WatchFaceExtraRenderer.subdial(
            ctx,
            ctx.cx,
            ctx.cy + ctx.radius * subdialOffset,
            ctx.radius * subdialRadius,
            WatchFaceGeometry.minuteAngleDegrees(ctx.time),
            ctx.accent,
        )
    }

    private fun drawCurry(ctx: WatchFaceDrawContext) {
        val ringScale = 0.90f
        val ringWidth = 0.07f
        WatchFaceExtraRenderer.arc(
            ctx,
            ctx.radius * ringScale,
            WatchFaceGeometry.dayFraction(ctx.time),
            ctx.accent,
            ctx.radius * ringWidth,
        )
        WatchFaceExtraRenderer.ticks(ctx, Color.WHITE)
        WatchFaceExtraRenderer.hands(ctx, thick = true)
    }

    private fun moon(
        ctx: WatchFaceDrawContext,
        x: Float,
        y: Float,
        rad: Float,
    ) {
        val crescentStart = 60f
        val crescentSweep = 240f
        val cutoutOffsetX = rad * 0.4f
        val cutoutOffsetY = rad * 0.2f
        val cutoutRadius = rad * 0.85f
        if (ctx.r.isAmbient && ctx.r.hasBurnInProtection) {
            ctx.r.reusableRectF.set(x - rad, y - rad, x + rad, y + rad)
            ctx.canvas.drawArc(
                ctx.r.reusableRectF,
                crescentStart,
                crescentSweep,
                false,
                ctx.r.paint(WatchFaceExtraRenderer.COLOR_WARM_GOLD, Paint.Style.STROKE, strokeWidth = 2f),
            )
        } else {
            ctx.canvas.drawCircle(
                x,
                y,
                rad,
                ctx.r.paint(WatchFaceExtraRenderer.COLOR_WARM_GOLD, Paint.Style.FILL),
            )
            ctx.canvas.drawCircle(
                x + cutoutOffsetX,
                y - cutoutOffsetY,
                cutoutRadius,
                ctx.r.paint(Color.BLACK, Paint.Style.FILL),
            )
        }
    }

    private fun schoolRing(ctx: WatchFaceDrawContext) {
        val ringRadius = ctx.radius * 0.88f
        val segmentStep = 60f
        val segmentSweep = 52f
        val strokeWidth = ctx.radius * 0.06f
        ctx.r.reusableRectF.set(ctx.cx - ringRadius, ctx.cy - ringRadius, ctx.cx + ringRadius, ctx.cy + ringRadius)
        for (i in SPECTRUM_COLORS.indices) {
            ctx.canvas.drawArc(
                ctx.r.reusableRectF,
                WatchFaceExtraRenderer.ARC_START_DEG + i * segmentStep,
                segmentSweep,
                false,
                ctx.r.paint(
                    SPECTRUM_COLORS[i],
                    Paint.Style.STROKE,
                    strokeWidth = strokeWidth,
                    strokeCap = Paint.Cap.ROUND,
                ),
            )
        }
    }

    private fun trackOval(ctx: WatchFaceDrawContext) {
        val outerRx = ctx.radius * 0.92f
        val outerRy = ctx.radius * 0.62f
        val outerStroke = ctx.radius * 0.05f
        val innerRx = ctx.radius * 0.74f
        val innerRy = ctx.radius * 0.44f
        val innerStroke = ctx.radius * 0.02f
        ctx.r.reusableRectF.set(ctx.cx - outerRx, ctx.cy - outerRy, ctx.cx + outerRx, ctx.cy + outerRy)
        ctx.canvas.drawOval(
            ctx.r.reusableRectF,
            ctx.r.paint(Color.DKGRAY, Paint.Style.STROKE, strokeWidth = outerStroke),
        )
        ctx.r.reusableRectF.set(ctx.cx - innerRx, ctx.cy - innerRy, ctx.cx + innerRx, ctx.cy + innerRy)
        ctx.canvas.drawOval(
            ctx.r.reusableRectF,
            ctx.r.paint(ctx.accent, Paint.Style.STROKE, strokeWidth = innerStroke),
        )
    }

    private fun blobs(ctx: WatchFaceDrawContext) {
        val angleStep = 120
        val orbitRadius = ctx.radius * 0.45f
        val blobRadius = ctx.radius * 0.28f
        val blobAlpha = 120
        for (i in BLOB_COLORS.indices) {
            val a = Math.toRadians((i * angleStep + ctx.time.second * 2).toDouble())
            ctx.canvas.drawCircle(
                ctx.cx + (cos(a) * orbitRadius).toFloat(),
                ctx.cy + (sin(a) * orbitRadius).toFloat(),
                blobRadius,
                ctx.r.paint(BLOB_COLORS[i], Paint.Style.FILL, alpha = blobAlpha),
            )
        }
    }

    private fun gallery(ctx: WatchFaceDrawContext) {
        val frameHalfW = ctx.radius * 0.55f
        val frameTop = ctx.radius * 0.62f
        val frameBottom = ctx.radius * 0.05f
        val frameStroke = ctx.radius * 0.03f
        val circleY = ctx.radius * 0.33f
        val circleR = ctx.radius * 0.14f
        val overlayHalfW = ctx.radius * 0.4f
        val overlayTop = ctx.radius * 0.45f
        val overlayBottom = ctx.radius * 0.18f
        val overlayAlpha = 100
        ctx.canvas.drawRect(
            ctx.cx - frameHalfW,
            ctx.cy - frameTop,
            ctx.cx + frameHalfW,
            ctx.cy - frameBottom,
            ctx.r.paint(ctx.accent, Paint.Style.STROKE, strokeWidth = frameStroke),
        )
        ctx.canvas.drawCircle(
            ctx.cx,
            ctx.cy - circleY,
            circleR,
            ctx.r.paint(WatchFaceExtraRenderer.COLOR_WARM_GOLD, Paint.Style.FILL),
        )
        ctx.canvas.drawRect(
            ctx.cx - overlayHalfW,
            ctx.cy - overlayTop,
            ctx.cx + overlayHalfW,
            ctx.cy - overlayBottom,
            ctx.r.paint(WatchFaceExtraRenderer.COLOR_MINT, Paint.Style.FILL, alpha = overlayAlpha),
        )
    }

    private fun rainbow(ctx: WatchFaceDrawContext) {
        val baseRing = 0.92f
        val ringStep = 0.07f
        val ringWidth = ctx.radius * 0.045f
        for (i in SPECTRUM_COLORS.indices) {
            WatchFaceExtraRenderer.arc(ctx, ctx.radius * (baseRing - i * ringStep), 1f, SPECTRUM_COLORS[i], ringWidth)
        }
    }

    private fun shapes(ctx: WatchFaceDrawContext) {
        val shapeMod = 3
        val ringDist = ctx.radius * 0.82f
        val markerSize = ctx.radius * 0.04f
        val triHalf = ctx.radius * 0.05f
        for (h in 0 until WatchFaceExtraRenderer.HOURS_ON_DIAL) {
            val angleDeg = h * WatchFaceExtraRenderer.DEGREES_PER_HOUR - WatchFaceExtraRenderer.DIAL_OFFSET_DEG
            val a = Math.toRadians(angleDeg.toDouble())
            val x = ctx.cx + (cos(a) * ringDist).toFloat()
            val y = ctx.cy + (sin(a) * ringDist).toFloat()
            when (h % shapeMod) {
                0 -> ctx.canvas.drawCircle(x, y, markerSize, ctx.r.paint(Color.WHITE, Paint.Style.FILL))
                1 ->
                    ctx.canvas.drawRect(
                        x - markerSize,
                        y - markerSize,
                        x + markerSize,
                        y + markerSize,
                        ctx.r.paint(WatchFaceExtraRenderer.COLOR_MINT, Paint.Style.FILL),
                    )
                else -> {
                    ctx.r.reusablePath.reset()
                    ctx.r.reusablePath.moveTo(x, y - triHalf)
                    ctx.r.reusablePath.lineTo(x - triHalf, y + markerSize)
                    ctx.r.reusablePath.lineTo(x + triHalf, y + markerSize)
                    ctx.r.reusablePath.close()
                    ctx.canvas.drawPath(
                        ctx.r.reusablePath,
                        ctx.r.paint(WatchFaceExtraRenderer.COLOR_WARM_GOLD, Paint.Style.FILL),
                    )
                }
            }
        }
    }

    private fun ink(ctx: WatchFaceDrawContext) {
        val dropCount = 5
        val angleStep = 72
        val secondStep = 3
        val baseDist = 0.25f
        val distStep = 0.08f
        val baseSize = 0.10f
        val pulseMod = 5
        val pulseStep = 0.01f
        val baseAlpha = 70
        val alphaStep = 20
        for (i in 0 until dropCount) {
            val a = Math.toRadians((i * angleStep + ctx.time.second * secondStep).toDouble())
            val d = ctx.radius * (baseDist + i * distStep)
            ctx.canvas.drawCircle(
                ctx.cx + (cos(a) * d).toFloat(),
                ctx.cy + (sin(a) * d).toFloat(),
                ctx.radius * (baseSize + (ctx.time.second % pulseMod) * pulseStep),
                ctx.r.paint(ctx.accent, Paint.Style.FILL, alpha = baseAlpha + i * alphaStep),
            )
        }
    }

    private fun weave(ctx: WatchFaceDrawContext) {
        val lineRange = -3..3
        val gridStep = ctx.radius * 0.22f
        val lineSpan = ctx.radius * 0.9f
        val verticalStroke = ctx.radius * 0.03f
        val horizontalStroke = ctx.radius * 0.02f
        val verticalAlpha = 90
        val horizontalAlpha = 70
        for (i in lineRange) {
            val vColor = if (i % 2 == 0) ctx.accent else Color.DKGRAY
            ctx.canvas.drawLine(
                ctx.cx + i * gridStep,
                ctx.cy - lineSpan,
                ctx.cx + i * gridStep,
                ctx.cy + lineSpan,
                ctx.r.paint(vColor, Paint.Style.STROKE, strokeWidth = verticalStroke, alpha = verticalAlpha),
            )
            ctx.canvas.drawLine(
                ctx.cx - lineSpan,
                ctx.cy + i * gridStep,
                ctx.cx + lineSpan,
                ctx.cy + i * gridStep,
                ctx.r.paint(Color.GRAY, Paint.Style.STROKE, strokeWidth = horizontalStroke, alpha = horizontalAlpha),
            )
        }
    }
}
