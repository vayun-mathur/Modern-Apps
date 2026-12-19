package com.vayunmathur.weather.ui

import androidx.compose.ui.graphics.Color
import com.vayunmathur.weather.R
import com.vayunmathur.weather.domain.WearConditionKind
import com.vayunmathur.weather.domain.wearConditionKind

/**
 * Watch weather surface, accent, sky, and gauge colors matching the Pixel
 * Weather Wear OS palette.
 */
internal object WearWeatherPalette {
    val Accent = Color(0xFFAECBFA)
    val OnAccent = Color(0xFF1A2233)
    val CardSurface = Color(0xFF1F2229)
    val HighlightSurface = Color(0xFF283142)
    val TextPrimary = Color(0xFFFFFFFF)
    val TextSecondary = Color(0xFFBDC1C6)
    val TextMuted = Color(0xFF9AA0A6)

    val HighTemp = Color(0xFFFFB3AE)
    val LowTemp = Color(0xFFA1C9FF)
    val PrecipitationBlue = Color(0xFFA1C9FF)

    val SunIcon = Color(0xFFFFE07C)
    val MoonIcon = Color(0xFFB8D4FF)
    val CloudIcon = Color(0xFFE8EAED)
    val RainIcon = Color(0xFFA1C9FF)
    val SnowIcon = Color(0xFFE1F5FE)
    val ThunderIcon = Color(0xFFFFD54F)

    val SolarSunrise = Color(0xFFFFE07C)
    val SolarSunset = Color(0xFFEF9800)
    val SolarDayArc = Color(0xFF7FCFFF)
    val SolarNightArc = Color(0xFF404755)

    val RingTrack = Color(0xFF3A3E47)

    val AqiRingColors =
        listOf(
            Color(0xFF00E400),
            Color(0xFFFFFF00),
            Color(0xFFFF7E00),
            Color(0xFFFF0000),
            Color(0xFF8F3F97),
            Color(0xFF7E0023),
        )

    val UvRingStops =
        listOf(
            0.0f to Color(0xFF80DA88),
            0.273f to Color(0xFFFCBD00),
            0.545f to Color(0xFFFF8D41),
            0.727f to Color(0xFFF55E57),
            0.909f to Color(0xFFAD72FF),
            1.0f to Color(0xFFAD72FF),
        )

    fun pollenRingColor(level: Int): Color =
        when (level) {
            1 -> Color(0xFF93E5C3)
            2 -> Color(0xFFFEE170)
            3 -> Color(0xFFFFB683)
            4 -> Color(0xFFFF8983)
            else -> TextSecondary
        }

    fun skyBaseColor(
        code: Int,
        isDay: Boolean,
    ): Color =
        when (wearConditionKind(code)) {
            WearConditionKind.Clear -> if (isDay) Color(0xFF37769F) else Color(0xFF1B3077)
            WearConditionKind.MostlyClear -> if (isDay) Color(0xFF3D709F) else Color(0xFF1A3166)
            WearConditionKind.PartlyCloudy -> if (isDay) Color(0xFF416FA7) else Color(0xFF1A2672)
            WearConditionKind.Cloudy -> if (isDay) Color(0xFF2F435D) else Color(0xFF193053)
            WearConditionKind.Fog -> Color(0xFF243B76)
            WearConditionKind.Drizzle -> Color(0xFF1E3477)
            WearConditionKind.Rain -> Color(0xFF1E3477)
            WearConditionKind.Snow -> Color(0xFF33435D)
            WearConditionKind.Thunderstorm -> Color(0xFF1B345B)
        }

    fun skyGlowColor(
        code: Int,
        isDay: Boolean,
    ): Color =
        when (wearConditionKind(code)) {
            WearConditionKind.Clear, WearConditionKind.MostlyClear ->
                if (isDay) Color(0xFF64B5E5) else Color(0xFF324FA8)
            WearConditionKind.PartlyCloudy ->
                if (isDay) Color(0xFF5D92CC) else Color(0xFF2E4299)
            WearConditionKind.Thunderstorm -> Color(0xFF394E7A)
            WearConditionKind.Snow -> Color(0xFF586E8C)
            else -> Color(0xFF3B5A8A)
        }
}

internal fun wearConditionStringRes(code: Int): Int =
    when (wearConditionKind(code)) {
        WearConditionKind.Clear -> R.string.clear
        WearConditionKind.MostlyClear -> R.string.condition_mostly_clear
        WearConditionKind.PartlyCloudy -> R.string.condition_partly_cloudy
        WearConditionKind.Cloudy -> R.string.condition_cloudy
        WearConditionKind.Fog -> R.string.condition_fog
        WearConditionKind.Drizzle -> R.string.condition_drizzle
        WearConditionKind.Rain -> R.string.condition_rain
        WearConditionKind.Snow -> R.string.condition_snow
        WearConditionKind.Thunderstorm -> R.string.condition_thunderstorm
    }
