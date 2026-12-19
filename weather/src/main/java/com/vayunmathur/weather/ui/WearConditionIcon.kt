package com.vayunmathur.weather.ui

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.IconClearNight
import com.vayunmathur.library.ui.IconCloudy
import com.vayunmathur.library.ui.IconDrizzle
import com.vayunmathur.library.ui.IconFog
import com.vayunmathur.library.ui.IconPartlyCloudyDay
import com.vayunmathur.library.ui.IconPartlyCloudyNight
import com.vayunmathur.library.ui.IconRain
import com.vayunmathur.library.ui.IconSnow
import com.vayunmathur.library.ui.IconSunny
import com.vayunmathur.library.ui.IconThunder
import com.vayunmathur.weather.domain.WearConditionKind
import com.vayunmathur.weather.domain.wearConditionKind

/** Renders the condition glyph for a WMO [code] and [isDay] flag using generated icon wrappers. */
@Composable
fun WearConditionIcon(
    code: Int,
    isDay: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
) {
    val sized = modifier.size(size)
    when (wearConditionKind(code)) {
        WearConditionKind.Clear ->
            if (isDay) {
                IconSunny(modifier = sized, tint = WearWeatherPalette.SunIcon)
            } else {
                IconClearNight(modifier = sized, tint = WearWeatherPalette.MoonIcon)
            }
        WearConditionKind.MostlyClear, WearConditionKind.PartlyCloudy ->
            if (isDay) {
                IconPartlyCloudyDay(modifier = sized, tint = WearWeatherPalette.SunIcon)
            } else {
                IconPartlyCloudyNight(modifier = sized, tint = WearWeatherPalette.MoonIcon)
            }
        WearConditionKind.Cloudy -> IconCloudy(modifier = sized, tint = WearWeatherPalette.CloudIcon)
        WearConditionKind.Fog -> IconFog(modifier = sized, tint = WearWeatherPalette.CloudIcon)
        WearConditionKind.Drizzle -> IconDrizzle(modifier = sized, tint = WearWeatherPalette.RainIcon)
        WearConditionKind.Rain -> IconRain(modifier = sized, tint = WearWeatherPalette.RainIcon)
        WearConditionKind.Snow -> IconSnow(modifier = sized, tint = WearWeatherPalette.SnowIcon)
        WearConditionKind.Thunderstorm -> IconThunder(modifier = sized, tint = WearWeatherPalette.ThunderIcon)
    }
}
