package com.vayunmathur.weather.service.car

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.collection.LruCache
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.IconCompat
import com.vayunmathur.weather.domain.TemperatureUnit
import com.vayunmathur.weather.domain.WeatherCondition
import com.vayunmathur.weather.domain.WindUnit
import com.vayunmathur.weather.domain.weatherConditionForCode
import com.vayunmathur.weather.platform.isImperialMeasurementSystem
import com.vayunmathur.weather.platform.systemTempUnit
import java.util.Locale

/**
 * Colored condition-coded circular [CarIcon] badges and display-unit helpers
 * for Android Auto / MA Auto weather screens.
 */
internal object WeatherCarIcons {
    private const val BADGE_SIZE_PX = 128
    private const val GLYPH_INSET_FRACTION = 0.22f
    private const val RING_STROKE_PX = 4f
    private const val CACHE_ENTRIES = 32

    private val badgeCache = LruCache<String, Bitmap>(CACHE_ENTRIES)

    /** Distinct condition-coded badge background color (ARGB) for day or night. */
    fun badgeColorFor(
        condition: WeatherCondition,
        isDay: Boolean,
    ): Int =
        when (condition) {
            WeatherCondition.Clear -> if (isDay) COLOR_SUN_GOLD else COLOR_NIGHT_INDIGO
            WeatherCondition.MostlyClear -> if (isDay) COLOR_WARM_AMBER else COLOR_NIGHT_INDIGO
            WeatherCondition.PartlyCloudy -> if (isDay) COLOR_SKY_BLUE else COLOR_NIGHT_SLATE
            WeatherCondition.Cloudy, WeatherCondition.Unknown -> COLOR_CLOUD_SLATE
            WeatherCondition.Fog -> COLOR_FOG_GRAY
            WeatherCondition.Drizzle -> COLOR_DRIZZLE_BLUE
            WeatherCondition.Rain -> COLOR_RAIN_BLUE
            WeatherCondition.Snow -> COLOR_SNOW_CYAN
            WeatherCondition.Thunderstorm -> COLOR_STORM_PURPLE
        }

    /** Accent ring tint for each condition badge (storm uses electric amber). */
    private fun ringColorFor(condition: WeatherCondition): Int =
        when (condition) {
            WeatherCondition.Thunderstorm -> COLOR_STORM_ACCENT
            else -> COLOR_SUBTLE_RING
        }

    /** Renders (or fetches from cache) a circular colored weather badge bitmap. */
    fun badgeBitmap(
        context: Context,
        weatherCode: Int,
        isDay: Boolean,
    ): Bitmap {
        val condition = weatherConditionForCode(weatherCode)
        val key = "${condition.name}|$isDay"
        badgeCache[key]?.let { return it }

        val size = BADGE_SIZE_PX
        val center = size / 2f
        val bitmap = createBitmap(size, size)
        val canvas = Canvas(bitmap)

        val bgPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = badgeColorFor(condition, isDay)
                style = Paint.Style.FILL
            }
        canvas.drawCircle(center, center, center - RING_STROKE_PX / 2f, bgPaint)

        val ringPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = ringColorFor(condition)
                style = Paint.Style.STROKE
                strokeWidth = RING_STROKE_PX
            }
        canvas.drawCircle(center, center, center - RING_STROKE_PX, ringPaint)

        val drawable =
            runCatching {
                ContextCompat.getDrawable(context, condition.iconRes(isDay))?.mutate()
            }.getOrNull()
        if (drawable != null) {
            val inset = (size * GLYPH_INSET_FRACTION).toInt()
            drawable.setBounds(inset, inset, size - inset, size - inset)
            drawable.colorFilter = PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN)
            drawable.draw(canvas)
        }

        badgeCache.put(key, bitmap)
        return bitmap
    }

    /** Builds a condition-coded [CarIcon] badge for [weatherCode] and [isDay]. */
    fun conditionBadge(
        context: Context,
        weatherCode: Int,
        isDay: Boolean,
    ): CarIcon =
        runCatching {
            CarIcon.Builder(IconCompat.createWithBitmap(badgeBitmap(context, weatherCode, isDay))).build()
        }.getOrElse {
            val condition = weatherConditionForCode(weatherCode)
            val tint = CarColor.createCustom(badgeColorFor(condition, isDay), badgeColorFor(condition, isDay))
            CarIcon
                .Builder(IconCompat.createWithResource(context, condition.iconRes(isDay)))
                .setTint(tint)
                .build()
        }

    /** Resolves user/device temperature unit safely on car and JVM test environments. */
    fun displayTempUnit(): TemperatureUnit = runCatching { systemTempUnit() }.getOrDefault(TemperatureUnit.Celsius)

    /** Resolves user/device wind speed unit safely from locale preferences. */
    fun displayWindUnit(): WindUnit =
        if (isImperialMeasurementSystem(Locale.getDefault())) WindUnit.Mph else WindUnit.KmH

    private const val COLOR_SUN_GOLD = 0xFFF59E0B.toInt()
    private const val COLOR_WARM_AMBER = 0xFFFB8C00.toInt()
    private const val COLOR_SKY_BLUE = 0xFF1E88E5.toInt()
    private const val COLOR_NIGHT_INDIGO = 0xFF3949AB.toInt()
    private const val COLOR_NIGHT_SLATE = 0xFF283593.toInt()
    private const val COLOR_CLOUD_SLATE = 0xFF546E7A.toInt()
    private const val COLOR_FOG_GRAY = 0xFF607D8B.toInt()
    private const val COLOR_DRIZZLE_BLUE = 0xFF0288D1.toInt()
    private const val COLOR_RAIN_BLUE = 0xFF1565C0.toInt()
    private const val COLOR_SNOW_CYAN = 0xFF00ACC1.toInt()
    private const val COLOR_STORM_PURPLE = 0xFF5E35B1.toInt()
    private const val COLOR_STORM_ACCENT = 0xFFFFD54F.toInt()
    private const val COLOR_SUBTLE_RING = 0x33FFFFFF
}
